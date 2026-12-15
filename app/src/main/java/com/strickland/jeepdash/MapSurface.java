package com.strickland.jeepdash;

import android.content.Context;
import android.graphics.PointF;
import android.view.MotionEvent;
import android.widget.FrameLayout;

import com.strickland.jeepdash.core.MapGeoJson;
import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.MapPerf;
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
 *
 * Gentle on the tablet's small graphics chip (see core MapPerf): a source is sent to the map only when its text changed, the
 * arrow and the camera only when the Jeep moved enough to see, the frame rate is capped by the owner, and one line every ten
 * seconds in the diagnostics log (tag MAP) says how many frames were drawn and how long they took.
 */
final class MapSurface extends FrameLayout {
    interface Events {
        /** A one-finger drag began (the owner stops following). */
        void onDrag();
        /** A quick tap on the map. */
        void onTap();
        /** The map and its style are ready. */
        void onReady();
        /** A long press at a point (save a spot here). */
        default void onLongPress(double lat, double lon) { }
        /** A tap at a point (a pin, a spot or public land under it). */
        default void onMapTap(double lat, double lon, PointF screen) { }
    }

    private final MapView view;
    private MapLibreMap map;
    private Style style;
    private Events events;
    private MapStyle.Theme theme = MapStyle.Theme.DARK;
    private boolean wma = true, contours = true, trail = true, wet = true, water = true, corbett = true;
    private int countyMaxZoom = com.strickland.jeepdash.core.CountyAerial.VIEW_MAX_ZOOM;
    private String corbettJson = MapGeoJson.EMPTY, wmaJson = MapGeoJson.EMPTY, contourJson = MapGeoJson.EMPTY, trailJson = MapGeoJson.EMPTY, wetJson = MapGeoJson.EMPTY, waterJson = MapGeoJson.EMPTY;
    private boolean highlight = true, publicLand = true, started, destroyed, interactive = true;
    private String driveJson = MapGeoJson.EMPTY, backJson = MapGeoJson.EMPTY, meJson = MapGeoJson.EMPTY, areaJson = MapGeoJson.EMPTY,
            publicJson = MapGeoJson.EMPTY, spotsJson = MapGeoJson.EMPTY, pinJson = MapGeoJson.EMPTY, routeJson = MapGeoJson.EMPTY, commuteAltJson = MapGeoJson.EMPTY, commuteLabJson = MapGeoJson.EMPTY, offroadJson = MapGeoJson.EMPTY;
    /** What each source holds on the map now, so the same text is never sent twice. */
    private final java.util.Map<String, String> sent = new java.util.HashMap<>();
    private double meLat = Double.NaN, meLon = Double.NaN, meBrg = Double.NaN;
    private double camLat = Double.NaN, camLon = Double.NaN, camBrg = Double.NaN, camZoom = Double.NaN;
    private int fps = -1;
    private final String perfName;
    private long perfStartMs, lastTouchMs;
    private int perfFrames, perfDrawCalls;
    private double perfRenderS, perfRenderMaxS, perfEncodeS;
    private CameraPosition pendingCamera;
    private float downX, downY;
    private long downAt;
    private boolean dragged, multi;

    MapSurface(Context c, boolean texture, double lat, double lon, double zoom) { this(c, texture, lat, lon, zoom, 0); }

    /** pixelRatio 0 keeps the screen's own; the gauge passes a lower one and stretches the smaller picture (MapPerf.GAUGE_RENDER_SCALE). */
    MapSurface(Context c, boolean texture, double lat, double lon, double zoom, float pixelRatio) {
        super(c);
        MapKit.init(c);
        perfName = texture ? "gauge map" : "map tab";
        MapLibreMapOptions o = MapLibreMapOptions.createFromAttributes(c)
                .textureMode(texture)
                .attributionEnabled(false)       // the credit line is drawn by the owner, always on screen (OpenStreetMap, OpenFreeMap, terrain)
                .logoEnabled(false)
                .compassEnabled(false)
                .maxZoomPreference(MapLimits.VIEW_MAX_ZOOM)
                .camera(new CameraPosition.Builder().target(new LatLng(lat, lon)).zoom(zoom).build());
        if (pixelRatio > 0) o.pixelRatio(pixelRatio);
        view = new MapView(c, o);
        addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        view.onCreate(null);
        view.addOnDidFinishRenderingFrameListener(new MapView.OnDidFinishRenderingFrameWithStatsListener() {
            @Override public void onDidFinishRenderingFrame(boolean fully, org.maplibre.android.maps.RenderingStats st) { perf(st); }
        });
        view.getMapAsync(m -> {
            if (destroyed) return;
            map = m;
            m.getUiSettings().setCompassEnabled(false);
            m.getUiSettings().setLogoEnabled(false);
            m.getUiSettings().setAttributionEnabled(false);
            m.getUiSettings().setTiltGesturesEnabled(false);
            m.getUiSettings().setAllGesturesEnabled(interactive);
            m.setMaxZoomPreference(MapLimits.VIEW_MAX_ZOOM);
            m.addOnMapLongClickListener(ll -> {
                if (events == null || !interactive) return false;
                events.onLongPress(ll.getLatitude(), ll.getLongitude());
                return true;
            });
            m.addOnMapClickListener(ll -> {
                if (events == null || !interactive) return false;
                events.onMapTap(ll.getLatitude(), ll.getLongitude(), m.getProjection().toScreenLocation(ll));
                return false;
            });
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

    /** The most frames a second the map may draw (it draws none when nothing changes). Set only when it differs. */
    void setMaxFps(int f) {
        if (f == fps) return;
        fps = f;
        view.setMaximumFps(f);
    }

    /** True for a moment after a finger was on the map or the camera was sent somewhere. */
    boolean touchedLately() { return android.os.SystemClock.elapsedRealtime() - lastTouchMs < MapPerf.TOUCH_HOLD_MS; }

    private boolean fpsPolicy, moving;
    private final Runnable fpsDrop = this::applyFps;

    /**
     * The Map tab's frame rate looks after itself: the full rate while the Jeep moves, a finger is on the map or the camera is
     * flying somewhere, the low rate otherwise (MapPerf.tabFps). The owner only says whether the Jeep is moving.
     */
    void setMoving(boolean on) {
        fpsPolicy = true;
        if (on == moving && fps > 0) return;
        moving = on;
        applyFps();
    }

    private void applyFps() {
        if (!fpsPolicy || destroyed) return;
        setMaxFps(MapPerf.tabFps(moving, touchedLately(), false));
    }

    /** The map is about to move for a reason other than the Jeep: full rate now, back down a moment after. */
    private void wake() {
        lastTouchMs = android.os.SystemClock.elapsedRealtime();
        if (!fpsPolicy) return;
        applyFps();
        removeCallbacks(fpsDrop);
        postDelayed(fpsDrop, MapPerf.TOUCH_HOLD_MS + 100);
    }

    /** One drawn frame: counted, and summed up into a diagnostics line every MapPerf.PERF_LOG_MS (so the tablet's real numbers can be read). */
    private void perf(org.maplibre.android.maps.RenderingStats st) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (perfStartMs == 0) perfStartMs = now;
        perfFrames++;
        if (st != null) {
            perfRenderS += st.renderingTime;
            perfEncodeS += st.encodingTime;
            perfRenderMaxS = Math.max(perfRenderMaxS, st.renderingTime);
            perfDrawCalls += st.numDrawCalls;
        }
        if (now - perfStartMs < MapPerf.PERF_LOG_MS) return;
        double secs = (now - perfStartMs) / 1000.0;
        Diag.info("MAP", String.format(java.util.Locale.US, "%s %dx%d cap %d fps: %d frames in %.0f s (%.1f fps), render avg %.1f max %.1f ms, encode avg %.1f ms, %d draw calls a frame",
                perfName, view.getWidth(), view.getHeight(), fps, perfFrames, secs, perfFrames / secs, perfRenderS / perfFrames * 1000, perfRenderMaxS * 1000,
                perfEncodeS / perfFrames * 1000, perfDrawCalls / perfFrames));
        perfStartMs = now;
        perfFrames = perfDrawCalls = 0;
        perfRenderS = perfEncodeS = perfRenderMaxS = 0;
    }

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
        removeCallbacks(fpsDrop);
        view.onDestroy();
    }

    boolean running() { return started && !destroyed; }

    // ---------------- style ----------------

    void setTheme(MapStyle.Theme t) {
        if (t == theme) return;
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

    /** Public land overlay (PAD-US) on or off. */
    void setPublicLand(boolean on) {
        publicLand = on;
        if (style == null) return;
        for (Layer l : style.getLayers())
            if (l.getId().startsWith(MapStyle.PUBLIC_PREFIX)) l.setProperties(PropertyFactory.visibility(on ? Property.VISIBLE : Property.NONE));
    }

    void setPublicData(String geojson) { publicJson = geojson; push(MapStyle.SRC_PUBLIC, geojson); }

    /** FWC wildlife area overlay (the WMA info chip) on or off. */
    void setWma(boolean on) {
        wma = on;
        setPrefixVisible(MapStyle.WMA_PREFIX, on);
    }

    void setWmaData(String geojson) { wmaJson = geojson; push(MapStyle.SRC_WMA, geojson); }

    /** Contour lines (the Contours chip) on or off. */
    void setContours(boolean on) {
        contours = on;
        setPrefixVisible(MapStyle.CONTOUR_PREFIX, on);
    }

    void setContourData(String geojson) { contourJson = geojson; push(MapStyle.SRC_CONTOURS, geojson); }

    /** Florida National Scenic Trail line (its chip) on or off. */
    void setTrail(boolean on) { trail = on; setPrefixVisible(MapStyle.TRAIL_PREFIX, on); }

    void setTrailData(String geojson) { trailJson = geojson; push(MapStyle.SRC_TRAIL, geojson); }

    /** The bundled Corbett (FWC map) overlay (its chip) on or off, and its GeoJSON. */
    void setCorbett(boolean on) { corbett = on; setPrefixVisible(MapStyle.CORBETT_PREFIX, on); }

    void setCorbettData(String geojson) { corbettJson = geojson; push(MapStyle.SRC_CORBETT, geojson); }

    /** National Wetlands Inventory shapes (their chip) on or off. */
    void setWetlands(boolean on) { wet = on; setPrefixVisible(MapStyle.WET_PREFIX, on); }

    void setWetlandData(String geojson) { wetJson = geojson; push(MapStyle.SRC_WET, geojson); }

    /** USGS NHD water lines and waterbodies (their chip) on or off. */
    void setWater(boolean on) { water = on; setPrefixVisible(MapStyle.NHD_PREFIX, on); }

    void setWaterData(String geojson) { waterJson = geojson; push(MapStyle.SRC_NHD, geojson); }

    /** How deep the county photos go in the County look (the shallowest zoom any downloaded area has, 20 with none); rebuilds the style when it changes. */
    void setCountyMaxZoom(int z) {
        if (z == countyMaxZoom) return;
        countyMaxZoom = z;
        if (theme == MapStyle.Theme.COUNTY) loadStyle();
    }

    private void setPrefixVisible(String prefix, boolean on) {
        if (style == null) return;
        for (Layer l : style.getLayers())
            if (l.getId().startsWith(prefix)) l.setProperties(PropertyFactory.visibility(on ? Property.VISIBLE : Property.NONE));
    }

    void setSpots(java.util.List<com.strickland.jeepdash.core.Spot> spots) { spotsJson = MapGeoJson.spots(spots); push(MapStyle.SRC_SPOTS, spotsJson); }

    void setPin(double lat, double lon, String label) { pinJson = MapGeoJson.pin(lat, lon, label); push(MapStyle.SRC_PIN, pinJson); }

    void clearPin() { pinJson = MapGeoJson.EMPTY; push(MapStyle.SRC_PIN, pinJson); }

    /** The named properties of the first feature of these layers under a screen point (missing ones are absent), or null when nothing is there. */
    java.util.Map<String, String> featureAt(PointF screen, float padPx, String[] keys, String... layers) {
        if (map == null || style == null) return null;
        java.util.List<org.maplibre.geojson.Feature> f = map.queryRenderedFeatures(
                new android.graphics.RectF(screen.x - padPx, screen.y - padPx, screen.x + padPx, screen.y + padPx), layers);
        if (f == null || f.isEmpty()) return null;
        java.util.Map<String, String> out = new java.util.HashMap<>();
        for (String k : keys) {
            try {
                if (f.get(0).hasProperty(k)) out.put(k, f.get(0).getStringProperty(k));
            } catch (RuntimeException ignored) { }
        }
        return out;
    }

    private void loadStyle() {
        if (map == null || destroyed) return;
        style = null;
        sent.clear();
        map.setStyle(new Style.Builder().fromJson(MapStyle.build(theme, highlight, publicLand, wma, contours, true, trail, wet, water, countyMaxZoom, corbett)), s -> {
            if (destroyed) return;
            style = s;
            s.addImage(MapStyle.ARROW_IMAGE, MapKit.arrow(getResources().getDisplayMetrics().density));
            s.addImage(MapStyle.HATCH_IMAGE, MapKit.hatch(getResources().getDisplayMetrics().density));
            push(MapStyle.SRC_PUBLIC, publicJson);
            push(MapStyle.SRC_WMA, wmaJson);
            push(MapStyle.SRC_CONTOURS, contourJson);
            push(MapStyle.SRC_TRAIL, trailJson);
            push(MapStyle.SRC_CORBETT, corbettJson);
            push(MapStyle.SRC_WET, wetJson);
            push(MapStyle.SRC_NHD, waterJson);
            push(MapStyle.SRC_SPOTS, spotsJson);
            push(MapStyle.SRC_OFFROAD, offroadJson);
            push(MapStyle.SRC_PIN, pinJson);
            push(MapStyle.SRC_DRIVE, driveJson);
            push(MapStyle.SRC_ROUTE, routeJson);
            push(MapStyle.SRC_COMMUTE_ALT, commuteAltJson);
            push(MapStyle.SRC_COMMUTE_LAB, commuteLabJson);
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

    /** Sends a source's GeoJSON to the map, unless that exact text is what the map already has. */
    private void push(String source, String json) {
        if (style == null) return;
        if (json.equals(sent.get(source))) return;
        GeoJsonSource src = style.getSourceAs(source);
        if (src == null) return;
        src.setGeoJson(json);
        sent.put(source, json);
    }

    /** The route line and its end point (core MapGeoJson.route), or EMPTY for none. */
    void setRoute(String geojson) { routeJson = geojson; push(MapStyle.SRC_ROUTE, geojson); }

    /** The Commute panel's router way (dashed purple) and its short map labels. */
    void setCommuteAlt(String geojson) { commuteAltJson = geojson; push(MapStyle.SRC_COMMUTE_ALT, geojson); }

    void setCommuteLabels(String geojson) { commuteLabJson = geojson; push(MapStyle.SRC_COMMUTE_LAB, geojson); }

    /** Trail notes, alert pins, the truck pin, fuel stops and the replay marker as one source (core OffRoadMarks). */
    void setOffroad(String geojson) { offroadJson = geojson; push(MapStyle.SRC_OFFROAD, geojson); }

    void setDrive(String geojson) { driveJson = geojson; push(MapStyle.SRC_DRIVE, geojson); }

    void setWayBack(String geojson) { backJson = geojson; push(MapStyle.SRC_BACK, geojson); }

    /** The Jeep arrow: re-sent only when it moved or turned enough to see (GPS jitter at a stop draws nothing). */
    void setMe(double lat, double lon, double bearing) {
        if (meJson != MapGeoJson.EMPTY && !MapPerf.meShouldMove(meLat, meLon, meBrg, lat, lon, bearing)) return;
        meLat = lat;
        meLon = lon;
        meBrg = bearing;
        meJson = MapGeoJson.me(lat, lon, bearing);
        push(MapStyle.SRC_ME, meJson);
    }

    void clearMe() { meJson = MapGeoJson.EMPTY; meLat = meLon = meBrg = Double.NaN; push(MapStyle.SRC_ME, meJson); }

    void setArea(String geojson) { areaJson = geojson; push(MapStyle.SRC_AREA, geojson); }

    // ---------------- camera ----------------

    double zoom() { return map == null ? 14 : map.getCameraPosition().zoom; }

    /** Centers on a point; bearing NaN keeps north up. animate eases over a second so the 1 Hz fixes look smooth. */
    void center(double lat, double lon, double bearing, double zoom, boolean animate) { center(lat, lon, bearing, zoom, animate, false); }

    /**
     * The same; unless forced, nothing happens when the camera is already there to within what can be seen (MapPerf), so a parked
     * Jeep costs no frames.
     */
    void center(double lat, double lon, double bearing, double zoom, boolean animate, boolean force) {
        if (!force && map != null && style != null && !MapPerf.cameraShouldMove(camLat, camLon, camBrg, camZoom, lat, lon, bearing, zoom)) return;
        camLat = lat;
        camLon = lon;
        camBrg = bearing;
        camZoom = zoom;
        CameraPosition cp = new CameraPosition.Builder().target(new LatLng(lat, lon)).zoom(zoom).bearing(Double.isNaN(bearing) ? 0 : bearing).tilt(0).build();
        if (map == null || style == null) {
            pendingCamera = cp;
            return;
        }
        CameraUpdate u = CameraUpdateFactory.newCameraPosition(cp);
        if (animate) map.easeCamera(u, 900);
        else map.moveCamera(u);
        if (force) wake();
    }

    /** The camera was moved by something other than center(): the next center() always moves it. */
    void forgetCamera() { camLat = camLon = camBrg = camZoom = Double.NaN; }

    /** Flies to a point at a zoom (the search result or a spot). */
    void goTo(double lat, double lon, double zoom) {
        if (map == null) return;
        forgetCamera();
        wake();
        map.easeCamera(CameraUpdateFactory.newCameraPosition(new CameraPosition.Builder().target(new LatLng(lat, lon)).zoom(zoom).bearing(0).tilt(0).build()), 900);
    }

    /** The map's centre (for sorting search results when there is no GPS fix); null before the map is ready. */
    LatLng centerPoint() { return map == null ? null : map.getCameraPosition().target; }

    void fit(double minLat, double minLon, double maxLat, double maxLon, int paddingPx) {
        if (map == null) return;
        forgetCamera();
        wake();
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
        wake();
        if (interactive) forgetCamera();          // a finger may have moved the map: the next follow step must really move it back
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
