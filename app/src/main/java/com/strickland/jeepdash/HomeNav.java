package com.strickland.jeepdash;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.CenterTabs;
import com.strickland.jeepdash.core.HomeResume;
import com.strickland.jeepdash.core.HomeTiles;
import com.strickland.jeepdash.core.Vehicle;

/**
 * Moving between Home and the screens: opens the screen a tile stands for, sends Back from a top-level screen to Home, and
 * remembers which screen the app was left on (and when) so a reopen within ten minutes carries on there (HomeResume).
 */
final class HomeNav {
    private HomeNav() { }

    static final String FROM_HOME = "from_home", EXTRA_TAB = "tab_name", EXTRA_MENU = "menu", EXTRA_ENTRY = "entry";
    private static final String LAST = "home_last", LEFT = "home_left_ms";

    /** The boot check (SplashActivity) runs once per app start, not on every tap of the Dash tile. */
    static boolean bootShown;
    private static boolean resumeChecked;

    private static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE); }

    // ---------------- remembering the last screen ----------------

    /** Called from the app's lifecycle callbacks for every activity. */
    static void install(Application app) {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) {
                String id = screenId(a);
                if (id != null) prefs(a).edit().putString(LAST, id).putLong(LEFT, System.currentTimeMillis()).apply();
            }
            @Override public void onActivityPaused(Activity a) {
                if (screenId(a) != null) prefs(a).edit().putLong(LEFT, System.currentTimeMillis()).apply();
            }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }

    /** The tile id a top-level activity counts as; null for the small screens that are only ever opened from another one. */
    static String screenId(Activity a) {
        if (a instanceof HomeActivity) return HomeResume.HOME;
        if (a instanceof DashActivity) return HomeTiles.DASH;
        if (a instanceof VisualizerActivity) return HomeTiles.VISUALIZER;
        if (a instanceof SoundActivity) return HomeTiles.SOUND;
        if (a instanceof SettingsActivity) return HomeTiles.SETTINGS;
        if (a instanceof JeepCenterActivity) return HomeTiles.CENTER;
        if (a instanceof MapActivity) return HomeTiles.MAP;
        if (a instanceof EngineTestsActivity) return HomeTiles.TESTS;
        if (a instanceof DriveReportActivity) return HomeTiles.REPORTS;
        if (a instanceof CodesActivity) return HomeTiles.CODES;
        if (a instanceof LogsActivity) return HomeTiles.LOGS;
        if (a instanceof LabActivity) return HomeTiles.LAB;
        if (a instanceof MaintenanceActivity) return a.getIntent().getIntExtra("tab", 0) == 3 ? HomeTiles.MANUAL : HomeTiles.MAINT;
        return null;
    }

    /** At app start only: the screen to carry on with, or null for Home. Asks once per process. */
    static String resumeTarget(Context c) {
        if (resumeChecked) return null;
        resumeChecked = true;
        SharedPreferences p = prefs(c);
        return HomeResume.target(p.getString(LAST, null), p.getLong(LEFT, 0), System.currentTimeMillis());
    }

    // ---------------- going places ----------------

    static void open(Activity a, String id) {
        Intent i;
        switch (id) {
            case HomeTiles.DASH:
                if (a instanceof HomeActivity && !resuming) { i = new Intent(a, FacePickerActivity.class); break; }     // the face picker; a face opens from there
                i = new Intent(a, !bootShown && Catalog.vehicle() != Vehicle.SILVERADO ? SplashActivity.class : DashActivity.class);
                if (i.getComponent().getClassName().endsWith("DashActivity")) i.putExtra("sweep", true);
                break;
            case HomeTiles.VISUALIZER: i = new Intent(a, VisualizerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); break;
            case HomeTiles.SOUND: i = new Intent(a, SoundActivity.class); break;
            case HomeTiles.TESTS: i = new Intent(a, EngineTestsActivity.class); break;
            case HomeTiles.REPORTS: i = new Intent(a, DriveReportActivity.class); break;
            case HomeTiles.CODES: i = new Intent(a, CodesActivity.class); break;
            case HomeTiles.LOGS: i = new Intent(a, LogsActivity.class); break;
            case HomeTiles.LAB: i = new Intent(a, LabActivity.class); break;
            case HomeTiles.MAINT: i = new Intent(a, MaintenanceActivity.class).putExtra("tab", 0); break;
            case HomeTiles.MANUAL: i = new Intent(a, MaintenanceActivity.class).putExtra("tab", 3); break;
            case HomeTiles.TUNE: openTune(a); return;
            case HomeTiles.SETTINGS: i = new Intent(a, SettingsActivity.class); break;
            case HomeTiles.MAP: i = new Intent(a, MapActivity.class); break;
            default: {
                CenterTabs.Tab t = HomeTiles.centerTab(id);
                if (t == null) return;
                i = new Intent(a, JeepCenterActivity.class).putExtra(EXTRA_TAB, t.name());
            }
        }
        a.startActivity(i.putExtra(FROM_HOME, true));
    }

    /** Opens Jeep Tune (its own app) in one tap; says so when it is not installed. Sends nothing to the engine computer. */
    static void openTune(Activity a) {
        Intent i = a.getPackageManager().getLaunchIntentForPackage("com.strickland.jeeptune");
        if (i == null) {
            android.widget.Toast.makeText(a, "Jeep Tune is not installed on this tablet", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** Resumes the screen HomeResume picked, on top of Home so Back lands on Home. */
    static void resume(Activity home, String id) {
        resuming = true;
        try { open(home, id); } finally { resuming = false; }
    }

    private static boolean resuming;

    /** The Dash itself (its boot check first, once), from the face picker. */
    static void openDash(Activity a) {
        open(a, HomeTiles.DASH);
    }

    /**
     * Back from a top-level screen. {@code always}: Dash and Visualizer always go Home; the others go Home only when they were
     * opened from Home (a screen opened from the Jeep Center goes back to the Jeep Center as before).
     */
    static void back(Activity a, boolean always) {
        if (Catalog.vehicle() == Vehicle.PORSCHE) { a.finish(); return; }          // the Cayenne has no Home: the gauges are the first screen, as in the build that worked on the head unit
        if (!always && !a.getIntent().getBooleanExtra(FROM_HOME, false)) { a.finish(); return; }
        a.startActivity(new Intent(a, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        a.finish();
    }
}
