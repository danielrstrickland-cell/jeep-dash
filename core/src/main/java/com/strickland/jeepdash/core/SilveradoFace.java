package com.strickland.jeepdash.core;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The Silverado's two plain looks, from the approved mockup (mockups/silverado-dash-v2.png): "Grid", 20 big-number
 * tiles in 5 columns by 4 rows, and "List", the same readings as name and value rows in two columns. No dials and
 * no 3D. This holds what they show (default readings in order, short names, how a figure is written, which
 * readings share a tile) and where the tiles sit; the app's {@code SilveradoTheme} only draws it.
 */
public final class SilveradoFace {
    private SilveradoFace() { }

    public static final String GRID = "s_grid", LIST = "s_list";
    /** The Terminal look (green monospace on black): the same Grid and List, dressed differently, each saved on its own. */
    public static final String TERM_GRID = "s_tgrid", TERM_LIST = "s_tlist";

    public static boolean isSilveradoLook(String look) {
        return GRID.equals(look) || LIST.equals(look) || TERM_GRID.equals(look) || TERM_LIST.equals(look);
    }

    /** True for the two List looks (teal and Terminal). */
    public static boolean isList(String look) { return LIST.equals(look) || TERM_LIST.equals(look); }

    /** True for the Terminal looks. */
    public static boolean isTerminal(String look) { return TERM_GRID.equals(look) || TERM_LIST.equals(look); }

    /** The other of a pair: Grid to List and back, in the same dress (a swipe sideways). */
    public static String otherShape(String look) {
        switch (look) {
            case GRID: return LIST;
            case LIST: return GRID;
            case TERM_GRID: return TERM_LIST;
            case TERM_LIST: return TERM_GRID;
            default: return look;
        }
    }

    /**
     * True for a saved Silverado layout that shows one reading on two tiles and has no VOLTS tile (the owner's Grid had
     * TRANS TEMP twice where VOLTS belongs): the default is used instead. A layout with VOLTS that repeats a reading on
     * purpose is left alone.
     */
    public static boolean brokenSavedLayout(java.util.List<String> paramIds) {
        return new java.util.HashSet<>(paramIds).size() != paramIds.size() && !paramIds.contains("batt_v");
    }

    /** The smallest a tile or row may be made when editing (dp): rows are low. */
    public static final float MIN_SIZE = 24;

    public static final int COLS = 5, ROWS = 4, TILES = COLS * ROWS;

    /** The Grid's 20 readings, left to right and top to bottom. */
    public static final String[] GRID_IDS = {
            "speed", "rpm", "gear", "trans_temp", "coolant",
            "mpg", "oil_press", "batt_v", "fuel_level", "iat",
            "ltft_b1", "stft_b1", "spark", "knock_retard", "map",
            "load", "throttle", "maf", "target_afr", "ign_volts"};

    /** The List's rows: the left column top to bottom, then the right. */
    public static final String[] LIST_IDS = {
            "speed", "rpm", "gear", "trans_temp", "coolant", "iat", "batt_v", "fuel_level", "mpg", "oil_press",
            "ltft_b1", "stft_b1", "spark", "knock_retard", "map", "load", "throttle", "maf", "target_afr", "ign_volts"};

    /** The previous defaults (before the GM readings were confirmed): a saved layout still equal to one is replaced by the new default. */
    static final String[] OLD_GRID_IDS = {
            "speed", "rpm", "gear", "trans_temp", "coolant",
            "mpg", "mpg_avg", "batt_v", "fuel_level", "iat",
            "ltft_b1", "stft_b1", "spark", "knock_retard", "map",
            "load", "throttle", "maf", "o2_b1s1", "tcc_slip"};
    static final String[] OLD_LIST_IDS = {
            "speed", "rpm", "gear", "trans_temp", "coolant", "iat", "batt_v", "fuel_level", "mpg", "fuel_used",
            "ltft_b1", "stft_b1", "spark", "knock_retard", "map", "load", "throttle", "maf", "o2_b1s1", "tcc_slip"};

    /**
     * True when the saved Silverado layout is still exactly the previous default of its look (the same readings, in the same
     * places, as {@link #grid} / {@link #list} drew them for this screen): it is then replaced by the new default. A layout the
     * owner changed in any way (another reading, a moved or resized tile, a different count) is left alone.
     */
    public static boolean isPreviousDefault(String look, Layout saved, float w, float h) {
        if (!isSilveradoLook(look)) return false;
        boolean list = isList(look);
        Layout old = new Layout(w, h, HoloFace.minSize(look));
        if (list) list(old, w, h, OLD_LIST_IDS); else grid(old, w, h, OLD_GRID_IDS);
        if (saved.gauges.size() != old.gauges.size()) return false;
        for (int i = 0; i < old.gauges.size(); i++) {
            GaugeSpec a = saved.gauges.get(i), b = old.gauges.get(i);
            if (!a.paramId.equals(b.paramId) || a.type != b.type || !a.key.equals(b.key)) return false;
            if (Math.abs(a.x - b.x) > 1.5f || Math.abs(a.y - b.y) > 1.5f || Math.abs(a.w - b.w) > 1.5f || Math.abs(a.h - b.h) > 1.5f) return false;
            if (a.warnOn || a.unit != null && !a.unit.isEmpty() || a.depth != 0 || a.rangeMin != null || a.rangeMax != null || a.redFrom != null) return false;
        }
        return true;
    }

    private static final Map<String, String> TILE_NAME = new HashMap<>();
    private static final Map<String, String> ROW_NAME = new HashMap<>();
    private static final Map<String, String> GRID_PARTNER = new HashMap<>();
    private static final Map<String, String> LIST_PARTNER = new HashMap<>();
    private static final Map<String, Integer> GRID_DECIMALS = new HashMap<>();
    private static final Map<String, Integer> LIST_DECIMALS = new HashMap<>();

    static {
        String[][] tile = {{"speed", "SPEED"}, {"rpm", "RPM"}, {"gear", "GEAR"}, {"trans_temp", "TRANS TEMP"},
                {"coolant", "COOLANT"}, {"mpg", "MPG NOW"}, {"mpg_avg", "MPG TRIP"}, {"batt_v", "VOLTS"},
                {"fuel_level", "FUEL LVL"}, {"iat", "IAT"}, {"ltft_b1", "LTFT B1/B2"}, {"stft_b1", "STFT B1/B2"},
                {"ltft_b2", "LTFT B2"}, {"stft_b2", "STFT B2"}, {"spark", "TIMING"}, {"knock_retard", "KNOCK"},
                {"map", "MAP"}, {"load", "LOAD"}, {"throttle", "TPS"}, {"maf", "MAF"}, {"o2_b1s1", "O2 B1S1"},
                {"o2_b1s2", "O2 B1S2"}, {"o2_b2s1", "O2 B2S1"}, {"o2_b2s2", "O2 B2S2"}, {"tcc_slip", "TCC SLIP"},
                {"fuel_used", "GALLONS"}, {"fuel_gph", "GAL/H"}, {"run_time", "RUN TIME"},
                {"oil_press", "OIL PRESS"}, {"ign_volts", "IGN VOLTS"}, {"target_afr", "TARGET AFR"}, {"run_time_gm", "RUN TIME"},
                {"baro_gm", "BARO"}, {"inj_pw_r", "INJ PW R"}, {"maf_hz", "MAF HZ"}, {"iac_desired", "IAC"},
                {"loop_status", "LOOP"}, {"ltft_b1_gm", "GM LTFT B1"}, {"ltft_b2_gm", "GM LTFT B2"}, {"gear_gm", "GEAR (PCM)"}};
        for (String[] t : tile) TILE_NAME.put(t[0], t[1]);
        String[][] row = {{"speed", "Speed"}, {"rpm", "Engine speed"}, {"gear", "Gear"}, {"trans_temp", "Trans temp"},
                {"coolant", "Coolant"}, {"iat", "Intake air"}, {"batt_v", "Battery"}, {"fuel_level", "Fuel level"},
                {"mpg", "MPG now / trip"}, {"fuel_used", "Gallons this drive"}, {"ltft_b1", "Fuel trim long B1 / B2"},
                {"stft_b1", "Fuel trim short B1 / B2"}, {"spark", "Timing advance"}, {"knock_retard", "Knock retard"},
                {"map", "Manifold pressure"}, {"load", "Engine load"}, {"throttle", "Throttle"},
                {"maf", "Mass air flow"}, {"o2_b1s1", "O2 B1S1 / B2S1"}, {"tcc_slip", "TCC slip"},
                {"oil_press", "Oil pressure"}, {"ign_volts", "Ignition volts"}, {"target_afr", "Target air/fuel"}};
        for (String[] r : row) ROW_NAME.put(r[0], r[1]);
        GRID_PARTNER.put("ltft_b1", "ltft_b2");
        GRID_PARTNER.put("stft_b1", "stft_b2");
        LIST_PARTNER.putAll(GRID_PARTNER);
        LIST_PARTNER.put("o2_b1s1", "o2_b2s1");
        LIST_PARTNER.put("mpg", "mpg_avg");
        // figures: whole numbers on the Grid's big tiles, a decimal where the mockup's List has one
        for (String id : new String[]{"speed", "rpm", "gear", "trans_temp", "coolant", "iat", "fuel_level", "load",
                "throttle", "tcc_slip", "run_time", "spark", "ltft_b1", "ltft_b2", "stft_b1", "stft_b2"})
            GRID_DECIMALS.put(id, 0);
        for (String id : new String[]{"mpg", "mpg_avg", "batt_v", "knock_retard", "map", "maf", "fuel_gph"})
            GRID_DECIMALS.put(id, 1);
        GRID_DECIMALS.put("o2_b1s1", 2);
        GRID_DECIMALS.put("o2_b1s2", 2);
        GRID_DECIMALS.put("o2_b2s1", 2);
        GRID_DECIMALS.put("o2_b2s2", 2);
        GRID_DECIMALS.put("fuel_used", 2);
        for (String id : new String[]{"oil_press", "baro_gm", "maf_hz", "iac_desired", "run_time_gm", "gear_gm", "loop_status"})
            GRID_DECIMALS.put(id, 0);
        for (String id : new String[]{"ign_volts", "target_afr", "inj_pw_r", "ltft_b1_gm", "ltft_b2_gm"}) GRID_DECIMALS.put(id, 1);
        LIST_DECIMALS.putAll(GRID_DECIMALS);
        for (String id : new String[]{"spark", "ltft_b1", "ltft_b2", "stft_b1", "stft_b2", "oil_press"}) LIST_DECIMALS.put(id, 1);
        LIST_DECIMALS.put("mpg", 1);
    }

    /**
     * The Terminal look's amber: a reading outside normal. Either fuel trim beyond 10 % either way, coolant over 225 F,
     * transmission over 200 F, volts under 12.5 or over 15 (the dongle's and the computer's ignition volts alike). {@code unit} is the unit the reading is shown in (F or C).
     */
    public static boolean watch(String id, String unit, Double v) {
        if (id == null || v == null) return false;
        boolean celsius = unit != null && unit.endsWith("C");
        if (id.startsWith("ltft") || id.startsWith("stft")) return Math.abs(v) > 10;
        if ("ign_volts".equals(id)) return v < 12.5 || v > 15;
        if ("coolant".equals(id)) return (celsius ? v * 9 / 5 + 32 : v) > 225;
        if ("trans_temp".equals(id)) return (celsius ? v * 9 / 5 + 32 : v) > 200;
        if ("batt_v".equals(id)) return v < 12.5 || v > 15;
        return false;
    }

    /** The readings that share a tile or row with this one ("+3/+2"): null for most. */
    public static String partner(String look, String id) {
        return (isList(look) ? LIST_PARTNER : GRID_PARTNER).get(id);
    }

    /** The look's partner ids added to the given ones, so a shared tile gets both read (the given set is not changed). */
    public static java.util.Set<String> withPartners(String look, java.util.Set<String> ids) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>(ids);
        for (String id : ids) {
            String p = partner(look, id);
            if (p != null) out.add(p);
        }
        return out;
    }

    /** The small teal caps label of a tile. */
    public static String tileName(String id, String paramName) {
        String n = TILE_NAME.get(id);
        return n != null ? n : paramName.toUpperCase(Locale.US);
    }

    /** The name on a List row. */
    public static String rowName(String id, String paramName) {
        String n = ROW_NAME.get(id);
        return n != null ? n : paramName;
    }

    /** The small grey unit beside a tile's figure. */
    public static String unitText(String id, String unit) {
        switch (id) {
            case "gear": case "gear_gm": case "loop_status": return "";
            case "knock_retard": return "° ret";
            case "mpg": case "mpg_avg": return "mpg";
            default: return unit;
        }
    }

    /** What a tile or row shows when there is no reading, and for a GM extra not yet read. */
    public static final String NONE = "--";

    /** One figure: "47", "1,812", "-1.0", "+3"; "--" without a reading. Trims carry their sign. */
    public static String figure(String id, Double v, boolean list) {
        if (v == null) return NONE;
        int dec = (list ? LIST_DECIMALS : GRID_DECIMALS).getOrDefault(id, defaultDecimals(id));
        if ("loop_status".equals(id)) return v >= 0.5 ? "CLOSED" : "OPEN";     // 1105 bit 0: 1 = closed loop
        boolean signed = id.startsWith("ltft") || id.startsWith("stft") || id.startsWith("ltft_b") && id.endsWith("_gm");
        String s = String.format(Locale.US, "%." + dec + "f", Math.abs(v));
        double rounded = Double.parseDouble(s);
        boolean negative = v < 0 && rounded != 0;
        if ("rpm".equals(id) && rounded >= 1000) s = String.format(Locale.US, "%,.0f", rounded);
        if (negative) return "−" + s;
        return signed && rounded != 0 ? "+" + s : s;
    }

    private static int defaultDecimals(String id) {
        Param p = Catalog.byId(id);
        if (p == null) return 1;
        if (p.max - p.min > 250) return 0;
        return p.max - p.min <= 2 ? 2 : 1;
    }

    /** A tile's text: the figure, or the pair "+3/+2" when it shares with a partner. */
    public static String tileText(String id, Double v, Double partner, boolean paired) {
        if (!paired) return figure(id, v, false);
        return figure(id, v, false) + "/" + figure(id, partner, false);
    }

    /** A List row's value: "47 mph", "+3.1 / +2.3 %", "19.4 / 16.8". */
    public static String rowText(String id, Double v, Double partner, boolean paired, String unit) {
        String u = unitText(id, unit);
        String s = paired ? figure(id, v, true) + " / " + figure(id, partner, true) : figure(id, v, true);
        if (v == null && (!paired || partner == null)) return NONE;
        boolean mpg = "mpg".equals(id);
        return mpg || u.isEmpty() ? s : s + " " + u;
    }

    // ---------------- where the tiles sit ----------------

    private static final float MARGIN = 6, GAP = 4;

    /** The status strip along the bottom (link, REC, codes, MARK, menu): about a ninth of the height, 34 to 48 dp. */
    public static float stripHeight(float h) { return Math.max(34, Math.min(48, h * 0.11f)); }

    /** The Grid: 20 tiles, 5 columns by 4 rows, filling the screen above the strip with a thin gap. */
    public static void grid(Layout l, float w, float h) { grid(l, w, h, GRID_IDS); }

    static void grid(Layout l, float w, float h, String[] ids) {
        float top = MARGIN, bottom = h - stripHeight(h);
        float tw = (w - 2 * MARGIN - (COLS - 1) * GAP) / COLS, th = (bottom - top - (ROWS - 1) * GAP) / ROWS;
        for (int i = 0; i < TILES; i++) {
            int col = i % COLS, row = i / COLS;
            l.add(new GaugeSpec("g" + (i + 1), ids[i], GaugeType.DIGITAL,
                    MARGIN + col * (tw + GAP), top + row * (th + GAP), tw, th));
        }
    }

    /** The List: two columns of ten rows, left column first, filling the height above the strip. */
    public static void list(Layout l, float w, float h) { list(l, w, h, LIST_IDS); }

    static void list(Layout l, float w, float h, String[] ids) {
        int perColumn = ids.length / 2;
        float top = MARGIN, bottom = h - stripHeight(h);
        float cw = (w - 2 * MARGIN - 2 * GAP) / 2, rh = (bottom - top) / perColumn;
        for (int i = 0; i < ids.length; i++) {
            int col = i / perColumn, row = i % perColumn;
            l.add(new GaugeSpec("g" + (i + 1), ids[i], GaugeType.DIGITAL,
                    MARGIN + col * (cw + 2 * GAP), top + row * rh, cw, rh));
        }
    }
}
