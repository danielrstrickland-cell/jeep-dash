package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;

import com.strickland.jeepdash.core.ButlerVoice;

import java.io.File;

/** What the Butler voice keeps on the tablet (files/butler) and the owner's three settings: voice, speaker, speed. */
final class ButlerStore {
    private ButlerStore() { }

    private static final String DONE = ".ok";

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "butler");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** Where the unpacked model lives: files/butler/model/vits-piper-en_GB-vctk-medium. */
    static File modelDir(Context c) { return new File(new File(dir(c), "model"), ButlerVoice.ARCHIVE_DIR); }

    static File archive(Context c) { return new File(dir(c), "voice.tar.bz2.part"); }

    /** True when the model was downloaded, checked and unpacked completely. */
    static boolean installed(Context c) {
        File m = modelDir(c);
        return new File(dir(c), "model/" + DONE).isFile() && new File(m, ButlerVoice.MODEL_FILE).isFile()
                && new File(m, ButlerVoice.TOKENS_FILE).isFile() && new File(m, ButlerVoice.ESPEAK_DIR).isDirectory();
    }

    static void markInstalled(Context c) {
        try { //noinspection ResultOfMethodCallIgnored
            new File(dir(c), "model/" + DONE).createNewFile();
        } catch (java.io.IOException e) {
            Diag.warn("MAP", "butler: could not mark the voice ready: " + e);
        }
    }

    static long bytes(Context c) { return size(new File(dir(c), "model")); }

    private static long size(File f) {
        if (f.isFile()) return f.length();
        long n = 0;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) n += size(x);
        return n;
    }

    static void delete(Context c) {
        ButlerEngine.release();
        wipe(new File(dir(c), "model"));
        wipe(new File(dir(c), "model.tmp"));
        wipe(archive(c));
    }

    static void wipe(File f) {
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) wipe(x);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE); }

    static String mode(Context c) { return ButlerVoice.modeOrStandard(prefs(c).getString(ButlerVoice.P_MODE, ButlerVoice.STANDARD)); }

    static void setMode(Context c, String m) { prefs(c).edit().putString(ButlerVoice.P_MODE, ButlerVoice.modeOrStandard(m)).apply(); }

    static int speaker(Context c) { return ButlerVoice.speakerOrDefault(prefs(c).getInt(ButlerVoice.P_SPEAKER, ButlerVoice.DEFAULT_SPEAKER)); }

    static void setSpeaker(Context c, int id) { prefs(c).edit().putInt(ButlerVoice.P_SPEAKER, ButlerVoice.speakerOrDefault(id)).apply(); }

    static double speed(Context c) { return ButlerVoice.clampSpeed(prefs(c).getFloat(ButlerVoice.P_SPEED, (float) ButlerVoice.DEFAULT_SPEED)); }

    static void setSpeed(Context c, double v) { prefs(c).edit().putFloat(ButlerVoice.P_SPEED, (float) ButlerVoice.clampSpeed(v)).apply(); }

    /** Butler picked in the settings (the model may not be on the tablet yet). */
    static boolean wanted(Context c) { return ButlerVoice.BUTLER.equals(mode(c)); }

    /** Butler picked and ready to speak: the voice and the phrasing both switch to it. */
    static boolean active(Context c) { return wanted(c) && installed(c) && !ButlerEngine.failed(); }
}
