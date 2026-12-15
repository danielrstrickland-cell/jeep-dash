package com.strickland.jeepdash;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;

import com.strickland.jeepdash.core.DrivePositions;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.TrailLog;

/**
 * The tablet's GPS (platform LocationManager, no Google Play Services): puts gps_mph, gps_accuracy_m and, for the drive logs
 * and the Map, the position (gps_lat, gps_lon, gps_alt_m, gps_bearing; see {@link DrivePositions}) into the live values about
 * once a second. A fix worse than {@link TrailLog#MAX_ACCURACY_M} metres gives no position. Main thread only.
 */
final class GpsFeed implements LocationListener {
    private static final double MPH_PER_MPS = 2.23694;

    private LocationManager locations;
    private LiveValues values;
    private java.util.function.Consumer<Location> sink;

    /** True when location is allowed and the tablet has a GPS. */
    static boolean usable(Context c) {
        try {
            if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return false;
            LocationManager lm = c.getSystemService(LocationManager.class);
            return lm != null && lm.getAllProviders().contains(LocationManager.GPS_PROVIDER);
        } catch (RuntimeException e) {
            return false;
        }
    }

    boolean start(Context c, LiveValues v) { return start(c, v, null); }

    /** sink gets every fix (main thread), for the way back track. */
    boolean start(Context c, LiveValues v, java.util.function.Consumer<Location> sink) {
        if (!usable(c)) return false;
        try {
            values = v;
            this.sink = sink;
            locations = c.getSystemService(LocationManager.class);
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
            return true;
        } catch (RuntimeException e) {
            locations = null;
            return false;
        }
    }

    void stop() {
        LocationManager lm = locations;
        locations = null;
        sink = null;
        if (lm == null) return;
        try {
            lm.removeUpdates(this);
        } catch (RuntimeException ignored) {
            // nothing was registered
        }
    }

    @Override
    public void onLocationChanged(Location l) {
        LiveValues v = values;
        if (v == null) return;
        long now = LinkService.now();
        if (l.hasAccuracy()) v.put("gps_accuracy_m", l.getAccuracy(), now);
        if (!l.hasAccuracy() || l.getAccuracy() <= TrailLog.MAX_ACCURACY_M) {
            if (l.hasAltitude()) v.put(DrivePositions.ALT, l.getAltitude(), now);
            // a bearing is only meaningful while moving: a standing GPS makes one up
            if (l.hasBearing() && (!l.hasSpeed() || l.getSpeed() >= 1.0f)) v.put(DrivePositions.BEARING, l.getBearing(), now);
            v.put(DrivePositions.LAT, l.getLatitude(), now);
            v.put(DrivePositions.LON, l.getLongitude(), now);       // after lat, so a pair is complete when the longitude is seen
            java.util.function.Consumer<Location> s = sink;
            if (s != null) s.accept(l);
        }
        if (!l.hasSpeed()) return;
        v.put("gps_mph", l.getSpeed() * MPH_PER_MPS, now);      // last, so a pair is complete when the speed is seen
    }

    // Before Android 11 these three have no default and are called, so they must exist.
    @Override
    public void onProviderEnabled(String provider) { }

    @Override
    public void onProviderDisabled(String provider) { }

    @Override
    @SuppressWarnings("deprecation")
    public void onStatusChanged(String provider, int status, Bundle extras) { }
}
