package com.strickland.jeepdash.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Live values on the Ram computer (56040273AG). Its program answers page F3 of the fast mode from the live table; page F4, the
 * 5.9's live table, is a stored snapshot there. Every id below was traced in the Ram program to the variable that means the same
 * as on the 5.9, and its scale to the code that uses it (docs/ram-live.md). A value that is not listed is not asked for and stays
 * blank: engine load, injector time, fuel sender, knock sensor, the two timers and the fuel trim cell.
 */
public final class RamLive {
    private RamLive() { }

    /** The fast-mode page that holds the Ram's live values. */
    public static final int PAGE = 0xf3;

    private static final Map<String, Param> BY_ID = new LinkedHashMap<>();
    private static final java.util.Set<Integer> IDS = new java.util.HashSet<>();

    /** The fuel calculation multiplies by 1 + count/384, and the program's own PID 06/07 uses the same scale. */
    static final double TRIM = 100 / 384.0;

    /** Same meaning and same scale as the 5.9's value: only the ids differ. */
    private static void same(String id, int... ids) { put(id, null, ids); }

    private static void put(String id, Param.Formula f, int... ids) {
        BY_ID.put(id, Catalog.jeep(id).onPage(PAGE, ids, f));
        for (int i : ids) IDS.add(i);
    }

    static {
        same("rpm", 0x37, 0x38);
        same("speed", 0x79, 0x7a);
        same("map_kpa", 0x28);
        same("map_v", 0x27);
        same("baro", 0x29);
        same("spark", 0x5a);
        put("stft", (a, b) -> (byte) a * TRIM, 0x89);
        put("ltft", (a, b) -> (byte) a * TRIM, 0x8b);
        same("coolant", 0x41);
        same("iat", 0x45);
        same("throttle", 0x2c);
        same(SensorVolts.TPS, 0x2c);
        same(SensorVolts.TPS_MIN, 0x2d);
        same(SensorVolts.COOLANT, 0x40);
        same(SensorVolts.IAT, 0x44);
        same("target_idle", 0x39, 0x3a);
        same("iac", 0x63);
        same("iac_cmd", 0x62);
        same("batt_v", 0x58);
        same("charge_v", 0x57);
        same("batt_temp", 0x47);
        same("o2_front", 0x50);
        same("o2_rear", 0x52);
    }

    /** How to read this value on the Ram; the value itself when the engine computer is not asked for it; null = stays blank. */
    public static Param byId(String id) {
        Param p = Catalog.jeep(id);
        return p == null || p.tablet ? p : BY_ID.get(id);
    }

    /** True for an id of page F3 that is on the list above; nothing else of that page is ever asked. */
    static boolean listed(int id) { return IDS.contains(id); }

    static Map<String, Param> all() { return Collections.unmodifiableMap(BY_ID); }
}
