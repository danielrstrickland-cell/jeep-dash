package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/**
 * Asks Android to refresh the GPS chip's assist data (satellite orbit predictions and the time) whenever the tablet is
 * online, at most every few hours, so the next lock takes seconds instead of minutes. Nothing goes to any server from the
 * app itself: Android's own location service does the download.
 */
final class GpsAssist {
    private static final String PREFS = "gps_assist", LAST = "last_ms";
    /** Orbit predictions stay good for days; every 4 hours is plenty and costs almost nothing. */
    static final long EVERY_MS = 4L * 3600_000L;

    private GpsAssist() { }

    /** Refreshes the assist data if online and it has not been done in the last {@link #EVERY_MS}. Any thread. */
    static void refresh(Context c) {
        try {
            SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            long last = p.getLong(LAST, 0);
            if (now - last >= 0 && now - last < EVERY_MS) return;
            if (!online(c)) return;
            LocationManager lm = c.getSystemService(LocationManager.class);
            if (lm == null || !lm.getAllProviders().contains(LocationManager.GPS_PROVIDER)) return;
            boolean time = lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null);
            // Android 12+ calls the orbit data PSDS; older versions XTRA. Each ignores the other's name.
            boolean psds = lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_psds_injection", null);
            boolean xtra = lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_xtra_injection", null);
            p.edit().putLong(LAST, now).apply();
            Diag.info("GPS", "assist data refresh asked (time " + time + ", orbits " + (psds || xtra) + ")");
        } catch (RuntimeException e) {
            Diag.warn("GPS", "assist data refresh failed: " + e);
        }
    }

    private static boolean online(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        if (cm == null) return false;
        Network n = cm.getActiveNetwork();
        NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
        return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    /** Calls {@link #refresh} each time the tablet gets online. Returns the callback to unregister, or null. */
    static ConnectivityManager.NetworkCallback watch(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            if (cm == null) return null;
            Context app = c.getApplicationContext();
            ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities nc) {
                    if (nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) refresh(app);
                }
            };
            cm.registerDefaultNetworkCallback(cb);
            return cb;
        } catch (RuntimeException e) {
            return null;
        }
    }

    static void unwatch(Context c, ConnectivityManager.NetworkCallback cb) {
        if (cb == null) return;
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            if (cm != null) cm.unregisterNetworkCallback(cb);
        } catch (RuntimeException ignored) {
            // already gone
        }
    }
}
