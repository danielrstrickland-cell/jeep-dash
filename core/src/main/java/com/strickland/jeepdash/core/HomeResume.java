package com.strickland.jeepdash.core;

/**
 * Where the app opens: on Home, or back on the screen it was left on when that was less than ten minutes ago.
 * Deliberately simple: one remembered screen id and the time it was left; Back to Home records "home".
 */
public final class HomeResume {
    private HomeResume() { }

    public static final long WINDOW_MS = 10L * 60 * 1000;
    public static final String HOME = "home";

    /** The tile id to open straight away, or null for Home. Settings and unknown ids never resume. */
    public static String target(String lastScreen, long leftAtMs, long nowMs) {
        if (lastScreen == null || lastScreen.isEmpty() || HOME.equals(lastScreen)) return null;
        if (HomeTiles.byId(lastScreen) == null || HomeTiles.SETTINGS.equals(lastScreen)) return null;
        long ago = nowMs - leftAtMs;
        if (leftAtMs <= 0 || ago < 0 || ago >= WINDOW_MS) return null;
        return lastScreen;
    }
}
