package com.strickland.jeepdash;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import com.strickland.jeepdash.core.LiveValues;

/**
 * The live feed to Jeep Tune's table editor: at most five times a second, whatever the dash is already reading (rpm and MAP
 * to place the cell, plus timing, fuel trims, knock sensor, O2, injector, throttle, load, temperatures and speed when they
 * were read in the last 1.5 s), sent as a broadcast only to the Jeep Tune package. Values that are not being read are left
 * out, never guessed. Nothing is sent to the engine computer and no new reads are made for it.
 */
final class TuneFeed {
    private TuneFeed() { }

    static final String ACTION = "com.strickland.jeepdash.action.LIVE";
    private static final String TUNE = "com.strickland.jeeptune";
    private static final long FRESH_MS = 1500, EVERY_MS = 200;
    private static final String[] EXTRA = {"spark", "stft", "ltft", "knock_v", "o2_front", "inj_ms", "throttle", "load", "iat", "coolant", "speed"};

    private static long last = Long.MIN_VALUE / 2;
    private static int installed = -1;          // -1 not checked, 0 no, 1 yes (checked again after a minute without)
    private static long checkedAt;

    static void send(Context c, LiveValues v, long now) {
        if (now - last < EVERY_MS) return;
        Long tr = v.timeOf("rpm"), tm = v.timeOf("map_kpa");
        if (tr == null || tm == null || now - tr > FRESH_MS || now - tm > FRESH_MS) return;
        Double rpm = v.get("rpm", now), map = v.get("map_kpa", now);
        if (rpm == null || map == null) return;
        if (!tuneInstalled(c, now)) return;
        last = now;
        Intent i = new Intent(ACTION).setPackage(TUNE);
        i.putExtra("rpm", rpm.floatValue());
        i.putExtra("map_kpa", map.floatValue());
        i.putExtra("t", now);
        for (String id : EXTRA) {
            Long t = v.timeOf(id);
            Double d = t == null || now - t > FRESH_MS ? null : v.get(id, now);
            if (d != null && !d.isNaN()) i.putExtra(id, d.floatValue());
        }
        try { c.sendBroadcast(i); } catch (RuntimeException ignored) { }
    }

    private static boolean tuneInstalled(Context c, long now) {
        if (installed == 1 || (installed == 0 && now - checkedAt < 60000)) return installed == 1;
        checkedAt = now;
        try {
            c.getPackageManager().getPackageInfo(TUNE, 0);
            installed = 1;
        } catch (PackageManager.NameNotFoundException e) {
            installed = 0;
        }
        return installed == 1;
    }
}
