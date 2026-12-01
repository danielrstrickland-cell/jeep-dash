package com.strickland.jeepdash.core;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class WatchLayoutTest {
    public static void theWatchFitsTheHeadUnitWithItsSubDialsInsideTheTach() {
        Catalog.useVehicle("porsche");
        try {
            for (float[] screen : new float[][]{{1024, 600}, {1280, 800}, {1340, 800}}) {
                Layout l = LayoutCodec.defaultFor("p_watch", screen[0], screen[1]);
                GaugeSpec tach = null;
                for (GaugeSpec g : l.gauges) {
                    T.ok(g.x >= 0 && g.y >= 0 && g.x + g.w <= screen[0] + 0.5 && g.y + g.h <= screen[1] + 0.5, g.key + " on screen");
                    T.ok(Catalog.byId(g.paramId) != null, g.paramId + " is a Cayenne reading");
                    if ("rpm".equals(g.paramId)) tach = g;
                }
                float R = Math.min(tach.w, tach.h) / 2, cx = tach.x + tach.w / 2, cy = tach.y + tach.h / 2;
                for (GaugeSpec g : l.gauges) {
                    if (!Arrays.asList("speed", "boost_c", "batt_v", "gear").contains(g.paramId)) continue;
                    double far = 0;
                    for (float[] k : new float[][]{{g.x, g.y}, {g.x + g.w, g.y}, {g.x, g.y + g.h}, {g.x + g.w, g.y + g.h}})
                        far = Math.max(far, Math.hypot(k[0] - cx, k[1] - cy));
                    T.ok(far < R * 0.9, g.paramId + " sits inside the tach's open dial (" + far + " < " + R * 0.9 + ")");
                }
            }
            Set<String> ids = HoloFace.withWatchCompanions(new HashSet<>(Arrays.asList("batt_v", "gear")));
            T.ok(ids.contains("iat") && ids.contains("speed"), "the volts dial gets intake air read, the gear window speed");
        } finally {
            Catalog.useVehicle("jeep");
        }
    }
}
