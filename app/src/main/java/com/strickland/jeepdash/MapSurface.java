package com.strickland.jeepdash;

import android.content.Context;
import android.graphics.PointF;
import android.view.MotionEvent;
import android.widget.FrameLayout;

import com.strickland.jeepdash.core.MapGeoJson;
import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.MapStyle;

import org.maplibre.android.camera.CameraPosition;
import org.maplibre.android.camera.CameraUpdate;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.geometry.LatLngBounds;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapLibreMapOptions;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;
import org.maplibre.android.style.layers.Layer;
import org.maplibre.android.style.layers.Property;
import org.maplibre.android.style.layers.PropertyFactory;
import org.maplibre.android.style.sources.GeoJsonSource;

/**
 * One MapLibre map in the app's own style (see core MapStyle), with the moving layers the Map tab and the gauge fill: the colored drive,
 * the way back dots, the Jeep and the download area. Everything set here is remembered and put back when the style reloads (a look
 * change). The owner calls start/stop/destroy with its screen. Main thread only.
 */
final class MapSurface extends FrameLayout {
    interface Events {
        /** A one-finger drag began (the owner stops following). */
        void onDrag();
        /** A quick tap on the map. */
        void onTap();
        /** The map and its style are ready. */
        void onReady();
    }

    private final MapView view;
    private MapLibreMap map;
    private Style style;
    private Events events;
    private MapStyle.Theme theme = MapStyle.Theme.DARK;
    private boolean highlight = true, started, destroyed, interactive = true;
    private String driveJson = MapGeoJson.EMPTY, backJson = MapGeoJson.EMPTY, meJson = MapGeoJson.EMPTY, areaJson = MapGeoJson.EMPTY;
    private CameraPosition pendingCamera;
    private float downX, downY;
    private long downAt;
    private boolean dragged, multi;

    MapSurface(Context c, boolean texture, double lat, double lon, double zoom) {
        super(c);
        MapKit.init(c);
        MapLibreMapOptions o = MapLibreMapOptions.createFromAttributes(c)
                .textureMode(texture)
                .attributionEnabled(false)       // the credit line is drawn by the owner, always on screen (OpenStreetMap, OpenFreeMap, terrain)
                .logoEnabled(false)
                .compassEnabled(false)
                .maxZoomPreference(MapLimits.VIEW_MAX_ZOOM)
                .camera(new CameraPosition.Builder().target(new LatLng(lat, lon)).zoom(zoom).build());
        view = new MapView(c, o);
        addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        view.onCreate(null);
        view.getMapAsync(m -> {
            if (destroyed) return;
            map = m;
            m.getUiSettings().setCompassEnabled(false);
            m.getUiSettings().setLogoEnabled(false);
            m.getUiSettings().setAttributionEnabled(false);
            m.getUiSettings().setTiltGesturesEnabled(false);
            m.getUiSettings().setAllGesturesEnabled(interactive);
            m.setMaxZoomPreference(MapLimits.VIEW_MAX_ZOOM);
            loadStyle();
        });
    }

    void setEvents(Events e) { events = e; }

    MapView mapView() { return view; }

    MapLibreMap map() { return map; }

    boolean ready() { return style != null; }

    /** Gauges are shown, not touched: no map gestures. */
    void setInteractive(boolean on) {
        interactive = on;
        if (map != null) map.getUiSettings().setAllGesturesEnabled(on);
    }

    /** Texture-mode gauges run slower than the Map tab so the Holo 3D view keeps its frame rate. */
    void setMaxFps(int fps) { view.setMaximumFps(fps); }

    // ---------------- lifecycle ----------------

    void start() {
        if (started || destroyed) return;
        started = true;
        view.onStart();
        view.onResume();
    }

    void stop() {
        if (!started || destroyed) return;
        started = false;
        view.onPause();
        view.onStop();
    }

    void destroy() {
        if (destroyed) return;
        stop();
        destroyed = true;
        events = null;
        view.onDestroy();
    }

    boolean running() { return started && !destroyed; }

    // ---------------- style ----------------

    void setTheme(MapStyle.Theme t) {
        if (t == theme && style != null) return;
        theme = t;
        loadStyle();
    }

    MapStyle.Theme theme() { return theme; }

    void setHighlight(boolean on) {
        highlight = on;
        if (style == null) return;
        for (Layer l : style.getLayers())
            if (l.getId().startsWith(MapStyle.HIGHLIGHT_PREFIX)) l.setProperties(PropertyFactory.visibility(on ? Property.VISIBLE : Property.NONE));
    }

    private void loadStyle() {
        if (map == null || destroyed) return;
        style = null;
        map.setStyle(new Style.Builder().fromJson(MapStyle.build(theme, highlight)), s -> {
            if (destroyed) return;
            style = s;
            s.addImage(MapStyle.ARROW_IMAGE, MapKit.arrow(getResources().getDisplayMetrics().density));
            push(MapStyle.SRC_DRIVE, driveJson);
            push(MapStyle.SRC_BACK, backJson);
            push(MapStyle.SRC_ME, meJson);
            push(MapStyle.SRC_AREA, areaJson);
            if (pendingCamera != null) {
                map.moveCamera(CameraUpdateFactory.newCameraPosition(pendingCamera));
                pendingCamera = null;
            }
            if (events != null) events.onReady();
        });
    }

    private void push(String source, String json) {
        if (style == null) return;
        GeoJsonSource src = style.getSourceAs(source);
        if (src != null) src.setGeoJson(json);
    }

    void setDrive(String geojson) { driveJson = geojson; push(MapStyle.SRC_DRIVE, geojson); }

    void setWayBack(String geojson) { backJson = geojson; push(MapStyle.SRC_BACK, geojson); }

    void setMe(double lat, double lon, double bearing) { meJson = MapGeoJson.me(lat, lon, bearing); push(MapStyle.SRC_ME, meJson); }

    void clearMe() { meJson = MapGeoJson.EMPTY; push(MapStyle.SRC_ME, meJson); }

    void setArea(String geojson) { areaJson = geojson; push(MapStyle.SRC_AREA, geojson); }

    // ---------------- camera ----------------

    double zoom() { return map == null ? 14 : map.getCameraPosition().zoom; }

    /** Centers on a point; bearing NaN keeps north up. animate eases over a second so the 1 Hz fixes look smooth. */
    void center(double lat, double lon, double bearing, double zoom, boolean animate) {
        CameraPosition cp = new CameraPosition.Builder().target(new LatLng(lat, lon)).zoom(zoom).bearing(Double.isNaN(bearing) ? 0 : bearing).tilt(0).build();
        if (map == null || style == null) {
            pendingCamera = cp;
            return;
        }
        CameraUpdate u = CameraUpdateFactory.newCameraPosition(cp);
        if (animate) map.easeCamera(u, 900);
        else map.moveCamera(u);
    }

    void fit(double minLat, double minLon, double maxLat, double maxLon, int paddingPx) {
        if (map == null) return;
        LatLngBounds b = new LatLngBounds.Builder().include(new LatLng(minLat, minLon)).include(new LatLng(maxLat, maxLon)).build();
        map.easeCamera(CameraUpdateFactory.newLatLngBounds(b, paddingPx), 700);
    }

    LatLng fromScreen(float x, float y) { return map == null ? null : map.getProjection().fromScreenLocation(new PointF(x, y)); }

    double metersPerPixel() {
        if (map == null) return 10;
        return map.getProjection().getMetersPerPixelAtLatitude(map.getCameraPosition().target.getLatitude());
    }

    // ---------------- touches: a one-finger drag stops following, a quick tap is reported ----------------

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                downAt = e.getEventTime();
                dragged = false;
                multi = false;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                multi = true;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!multi && !dragged && Math.hypot(e.getX() - downX, e.getY() - downY) > 14 * getResources().getDisplayMetrics().density) {
                    dragged = true;
                    if (events != null) events.onDrag();
                }
                break;
            case MotionEvent.ACTION_UP:
                if (!multi && !dragged && e.getEventTime() - downAt < 300 && events != null) events.onTap();
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(e);
    }
}
