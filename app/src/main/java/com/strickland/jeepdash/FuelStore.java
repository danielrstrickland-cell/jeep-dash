package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.FuelUse;
import com.strickland.jeepdash.core.Vehicle;

/**
 * The one FuelUse for the app, fed by LinkService whichever screen is in front and read by the dash and the
 * fill-up dialog. The calibration factor and the estimate since the last fill-up (with its moving times) are
 * saved in prefs "dash", with their own keys for each car (like the learned gearing), at least once a minute
 * while counting, so an app killed mid-drive loses at most a little.
 */
final class FuelStore {
    private FuelStore() { }

    private static final double SAVE_EVERY_GAL = 0.05;     // write the estimate when it has grown this much
    private static final long SAVE_EVERY_MS = 60000;       // or this long has passed

    private static FuelUse fuel;
    private static Vehicle forVehicle;
    private static SharedPreferences prefs;
    private static double savedSinceFill, savedLevel;
    private static long savedAt;

    static synchronized FuelUse get(Context c) {
        Vehicle vehicle = Catalog.vehicle();
        if (fuel == null || vehicle != forVehicle) {
            prefs = c.getApplicationContext().getSharedPreferences("dash", Context.MODE_PRIVATE);
            forVehicle = vehicle;
            fuel = new FuelUse();
            fuel.restore(prefs.getFloat(key("fuel_factor"), 1f), prefs.getFloat(key("fuel_since_fill"), 0f),
                    prefs.getBoolean(key("fuel_fill_on"), false), prefs.getLong(key("fuel_fill_moving_ms"), 0),
                    prefs.getLong(key("fuel_fill_missing_ms"), 0));
            fuel.restoreMiles(prefs.getFloat(key("fuel_fill_miles"), 0f));
            fuel.restoreLevel(prefs.getBoolean(key("fuel_level_on"), false), prefs.getFloat(key("fuel_level_gal"), 0f),
                    prefs.getFloat(key("fuel_tank_gal"), (float) FuelUse.DEFAULT_TANK_GAL),
                    prefs.getLong(key("fuel_level_moving_ms"), 0), prefs.getLong(key("fuel_level_missing_ms"), 0));
            savedLevel = fuel.levelGal() == null ? 0 : fuel.levelGal();
            savedSinceFill = fuel.sinceFill();
        }
        return fuel;
    }

    /** Saves the fill-up figures when they have grown enough, or enough time has passed, to be worth a write. */
    static synchronized void keep(long nowMs) {
        if (fuel == null || !fuel.counting()) return;
        Double lv = fuel.levelGal();
        if (Math.abs(fuel.sinceFill() - savedSinceFill) >= SAVE_EVERY_GAL || nowMs - savedAt >= SAVE_EVERY_MS
                || (lv != null && Math.abs(lv - savedLevel) >= SAVE_EVERY_GAL)) {
            savedAt = nowMs;
            save();
        }
    }

    static synchronized void save() {
        if (fuel == null) return;
        savedSinceFill = fuel.sinceFill();
        savedLevel = fuel.levelGal() == null ? 0 : fuel.levelGal();
        prefs.edit()
                .putBoolean(key("fuel_level_on"), fuel.levelOn())
                .putFloat(key("fuel_level_gal"), (float) savedLevel)
                .putFloat(key("fuel_tank_gal"), (float) fuel.tankGal())
                .putLong(key("fuel_level_moving_ms"), fuel.levelMovingMs())
                .putLong(key("fuel_level_missing_ms"), fuel.levelMissingMs())
                .putLong(key("fuel_fill_moving_ms"), fuel.fillMovingMs())
                .putLong(key("fuel_fill_missing_ms"), fuel.fillMissingMs())
                .putFloat(key("fuel_factor"), (float) fuel.factor())
                .putFloat(key("fuel_fill_miles"), (float) fuel.fillMiles())
                .putFloat(key("fuel_since_fill"), (float) fuel.sinceFill())
                .putBoolean(key("fuel_fill_on"), fuel.fillStarted())
                .apply();
    }

    private static String key(String base) { return forVehicle.key(base); }
}
