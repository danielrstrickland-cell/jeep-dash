package com.strickland.jeepdash;

import android.app.ActivityManager;
import android.content.Context;

/** What kind of machine the visualizer is on, for its starting settings. */
final class VizDevice {
    private static Boolean lowEnd;

    private VizDevice() { }

    /**
     * A low-end device, like the Cayenne's head unit (2 GB of memory, an older graphics chip): under about 3 GB
     * of memory, or one Android itself calls low on memory.
     */
    static synchronized boolean lowEnd(Context c) {
        if (lowEnd == null) {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) am.getMemoryInfo(mi);
            lowEnd = am != null && (am.isLowRamDevice() || mi.totalMem < 3_200_000_000L);
        }
        return lowEnd;
    }
}
