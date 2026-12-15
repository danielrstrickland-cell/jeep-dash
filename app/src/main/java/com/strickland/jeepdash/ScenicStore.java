package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;

import com.strickland.jeepdash.core.ScenicDrives;
import com.strickland.jeepdash.core.ScenicFeedback;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** What the Drives panel keeps: the hand-picked library read from the app's assets, and Dan's thumbs (core {@link ScenicFeedback}'s text) in one pref. */
final class ScenicStore {
    private ScenicStore() { }

    static final String P_FEEDBACK = "scenic_feedback", ASSET = "scenic/drives.json";
    private static List<ScenicDrives.Drive> library;

    /** The saved drives (empty with a note in the log when the asset cannot be read). Cached. */
    static synchronized List<ScenicDrives.Drive> library(Context c) {
        if (library != null) return library;
        try (InputStream in = c.getApplicationContext().getAssets().open(ASSET)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            library = ScenicDrives.parse(new String(o.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            Diag.warn("MAP", "scenic drives library not read: " + e);
            library = new java.util.ArrayList<>();
        }
        return library;
    }

    private static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE); }

    static ScenicFeedback feedback(Context c) { return ScenicFeedback.parse(prefs(c).getString(P_FEEDBACK, "")); }

    /** Thumbs up (+1) or down (-1) for a finished drive: the saved drives it used and the roads it followed. */
    static void vote(Context c, Nav.ScenicRun run, int dir) {
        ScenicFeedback f = feedback(c);
        for (String id : run.driveIds) f.voteDrive(id, dir);
        for (String r : run.roads) f.voteRoad(r, dir);
        prefs(c).edit().putString(P_FEEDBACK, f.serialize()).apply();
        Diag.info("MAP", "scenic feedback " + (dir > 0 ? "up" : "down") + " for \"" + run.name + "\": drives " + run.driveIds + ", roads " + run.roads);
    }
}
