package com.strickland.jeepdash;

import com.strickland.jeepdash.core.QualityMode;

/**
 * On-device switches for the main 3D and glow features, for trying a fix or measuring a cost without a new build.
 * Kept in memory only (a restart goes back to the Quality mode's own settings). Null means "as the mode says".
 * The benchmark steps through them; the Graphics toggles menu sets them by hand.
 */
final class GfxDebug {
    private GfxDebug() { }

    static Float scale;
    static Boolean msaa, bloom3d, shadow, ao, glow, scanlines;
    static Boolean lite;                      // the lighter truck file
    static String forceMode;                  // the benchmark's stress phase forces Ultra

    static boolean any() {
        return scale != null || msaa != null || bloom3d != null || shadow != null || ao != null || glow != null
                || scanlines != null || lite != null || forceMode != null;
    }

    static void reset() {
        scale = null; msaa = null; bloom3d = null; shadow = null; ao = null; glow = null; scanlines = null; lite = null; forceMode = null;
    }

    /** The mode the 3D view runs: the base with these overrides. */
    static QualityMode scene(QualityMode base) {
        QualityMode q = forceMode != null ? QualityMode.of(forceMode) : base;
        return q.with(scale, msaa, bloom3d, shadow, ao, null);
    }

    /** The mode the 2D glow and scanlines follow. */
    static QualityMode layers(QualityMode base) {
        QualityMode q = forceMode != null ? QualityMode.of(forceMode) : base;
        return q.with(null, null, glow, null, null, scanlines == null ? null : scanlines ? (q.scanlineGap > 0 ? q.scanlineGap : 3f) : 0f);
    }

    static String describe() {
        if (!any()) return "";
        StringBuilder b = new StringBuilder(" [test:");
        if (forceMode != null) b.append(" forced ").append(forceMode);
        if (scale != null) b.append(" scale ").append(Math.round(scale * 100)).append('%');
        if (msaa != null) b.append(" msaa ").append(msaa ? "on" : "off");
        if (bloom3d != null) b.append(" bloom3d ").append(bloom3d ? "on" : "off");
        if (shadow != null) b.append(" shadow ").append(shadow ? "on" : "off");
        if (ao != null) b.append(" ao ").append(ao ? "on" : "off");
        if (glow != null) b.append(" glow ").append(glow ? "on" : "off");
        if (lite != null) b.append(" lite model ").append(lite ? "on" : "off");
        if (scanlines != null) b.append(" scanlines ").append(scanlines ? "on" : "off");
        return b.append(']').toString();
    }
}
