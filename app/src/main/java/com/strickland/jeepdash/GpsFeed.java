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
    private LocationListener rough;
    private long intervalMs = 1000;

    /** Fix rate: 1 s while a screen or log uses the position, slower when it only keeps the GPS warm. */
    void setInterval(long ms) {
        if (ms == intervalMs) return;
        intervalMs = ms;
        LocationManager lm = locations;
        if (lm == null) return;
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, ms, 0, this, Looper.getMainLooper());     // replaces the old request
        } catch (RuntimeException ignored) {
            // keeps the old rate
        }
    }

    /**
     * The latest Wi-Fi/cell position (network provider), only to put the Map's dot somewhere while the GPS has no fix.
     * Never goes into the live values, the drive logs or the way back line.
     */
    private static volatile Location approx;

    /** The latest network position if it is under two minutes old, else null. */
    static Location approx() {
        Location l = approx;
        if (l == null) return null;
        long age = (android.os.SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1_000_000L;
        return age >= 0 && age <= 120_000 ? l : null;
    }

    /** True when the tablet's Location switch is on (quick settings). */
    static boolean locationOn(Context c) {
        try {
            LocationManager lm = c.getSystemService(LocationManager.class);
            if (lm == null) return false;
            if (android.os.Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
            return lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch (RuntimeException e) {
            return true;        // unknown: let the "waiting for a fix" text stand
        }
    }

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
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, intervalMs, 0, this, Looper.getMainLooper());
            startRough();
            GpsAssist.refresh(c);
            return true;
        } catch (RuntimeException e) {
            locations = null;
            return false;
        }
    }

    /** Wi-Fi/cell position as a stand-in dot for the Map until the GPS locks (indoors it often never does). */
    private void startRough() {
        try {
            if (!locations.getAllProviders().contains(LocationManager.NETWORK_PROVIDER)) return;
            Location last = locations.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            if (last != null) approx = last;
            // a plain class, not a lambda: before Android 11 LocationListener has four abstract methods, and a lambda
            // leaves three of them missing (AbstractMethodError the moment the provider is reported off)
            rough = new LocationListener() {
                @Override public void onLocationChanged(Location l) { approx = l; }
                @Override public void onProviderEnabled(String provider) { }
                @Override public void onProviderDisabled(String provider) { }
                @Override @SuppressWarnings("deprecation") public void onStatusChanged(String provider, int status, Bundle extras) { }
            };
            locations.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000, 0, rough, Looper.getMainLooper());
        } catch (RuntimeException e) {
            rough = null;       // no network location on this tablet: the GPS alone
        }
    }

    void stop() {
        LocationManager lm = locations;
        LocationListener r = rough;
        locations = null;
        rough = null;
        sink = null;
        if (lm == null) return;
        try {
            lm.removeUpdates(this);
            if (r != null) lm.removeUpdates(r);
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
