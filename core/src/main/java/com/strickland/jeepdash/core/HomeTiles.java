package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The Home screen's tiles: one per top-level screen the app opens into, mapped one to one from the old dash menu and the
 * Jeep Center's tabs. Which tiles a car gets, the default order, and the owner's saved order (long-press a tile to move it).
 * The Android side draws them and opens the screen for an id.
 */
public final class HomeTiles {
    private HomeTiles() { }

    public static final String DASH = "dash", MAP = "map", VISUALIZER = "visualizer", SOUND = "sound", CENTER = "center", CODES = "codes",
            TESTS = "tests", REPORTS = "reports", MAINT = "maint", MANUAL = "manual", LAB = "lab", LOGS = "logs", SETTINGS = "settings";

    public static final class Tile {
        public final String id, title, hint;
        /** Colour group: the palette gives each group its own tint (0 gauges, 1 map, 2 sound, 3 center, 4 alert, 5 tools, 6 reports, 7 service, 8 neutral). */
        public final int group;
        Tile(String id, String title, String hint, int group) { this.id = id; this.title = title; this.hint = hint; this.group = group; }
    }

    private static final Tile[] ALL = {
            new Tile(DASH, "Dash", "gauges & looks", 0),
            new Tile(MAP, "Map", "offline maps & GPS", 1),
            new Tile(VISUALIZER, "Visualizer", "music & light show", 2),
            new Tile(SOUND, "Sound", "EQ, DSP & stereo", 2),
            new Tile(CENTER, "Center", "live data & system", 3),
            new Tile(CODES, "Codes", "trouble codes", 4),
            new Tile(TESTS, "Engine tools", "tests & tools", 5),
            new Tile(REPORTS, "Reports", "drives & trends", 6),
            new Tile(MAINT, "Maintenance", "due list & service log", 7),
            new Tile(MANUAL, "Manual", "service manual", 8),
            new Tile(LAB, "Lab", "decode & explore", 3),
            new Tile(LOGS, "Logs", "share & debug", 8),
            new Tile(SETTINGS, "Settings", "looks, link, car", 8),
    };

    public static Tile byId(String id) {
        for (Tile t : ALL) if (t.id.equals(id)) return t;
        return null;
    }

    /** The Jeep Center's title for this car ("Jeep Center", "Cayenne Center", "Truck Center"). */
    public static String centerTitle(Vehicle v) { return DashMenu.centerTitle(v); }

    /**
     * The tiles this car has, in the default order. Tiles that open a Jeep Center tab are there when the car has that tab;
     * the Sound hub is not the Silverado's; Engine tools are the Jeep's; Reports are the Jeep's and the Cayenne's.
     * The Map tile is there when the car has the Jeep Center's Map tab (the Jeep), or when a separate map screen is passed in ({@code mapAvailable}).
     */
    public static List<Tile> forVehicle(Vehicle v, boolean mapAvailable) {
        List<CenterTabs.Tab> tabs = CenterTabs.forVehicle(v);
        List<Tile> out = new ArrayList<>();
        for (Tile t : ALL) {
            boolean keep;
            switch (t.id) {
                case MAP: keep = mapAvailable || tabs.contains(CenterTabs.Tab.MAP); break;
                case SOUND: keep = v != Vehicle.SILVERADO; break;
                case TESTS: keep = v == Vehicle.JEEP; break;
                case REPORTS: keep = v != Vehicle.SILVERADO; break;
                case CODES: keep = tabs.contains(CenterTabs.Tab.CODES); break;
                case LAB: keep = tabs.contains(CenterTabs.Tab.LAB); break;
                case LOGS: keep = tabs.contains(CenterTabs.Tab.LOGS); break;
                case MAINT: keep = tabs.contains(CenterTabs.Tab.MAINTENANCE); break;
                case MANUAL: keep = tabs.contains(CenterTabs.Tab.MANUAL); break;
                default: keep = true;
            }
            if (keep) out.add(t.id.equals(CENTER) ? new Tile(CENTER, centerTitle(v), t.hint, t.group) : t);
        }
        return out;
    }

    /**
     * The default list put in the owner's saved order: saved ids first (those no longer offered are skipped), then any tile
     * the saved order does not know (a new one lands at its default place among the leftovers, after the saved ones).
     */
    public static List<Tile> ordered(List<Tile> defaults, String saved) {
        List<Tile> out = new ArrayList<>();
        Set<String> used = new LinkedHashSet<>();
        for (String id : parseOrder(saved)) {
            for (Tile t : defaults) if (t.id.equals(id) && used.add(id)) out.add(t);
        }
        for (Tile t : defaults) if (used.add(t.id)) out.add(t);
        return out;
    }

    public static List<String> parseOrder(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String p : s.split(",")) {
            String id = p.trim();
            if (!id.isEmpty() && !out.contains(id)) out.add(id);
        }
        return out;
    }

    public static String formatOrder(List<Tile> tiles) {
        StringBuilder b = new StringBuilder();
        for (Tile t : tiles) b.append(b.length() == 0 ? "" : ",").append(t.id);
        return b.toString();
    }

    /** Moves the tile at {@code from} to position {@code to} (both clamped); returns a new list. */
    public static List<Tile> move(List<Tile> tiles, int from, int to) {
        List<Tile> out = new ArrayList<>(tiles);
        if (from < 0 || from >= out.size()) return out;
        Tile t = out.remove(from);
        out.add(Math.max(0, Math.min(out.size(), to)), t);
        return out;
    }

    /** The tiles not in the hidden list (comma ids), in the given order. */
    public static List<Tile> visible(List<Tile> tiles, String hidden) {
        List<String> h = parseOrder(hidden);
        List<Tile> out = new ArrayList<>();
        for (Tile t : tiles) if (!h.contains(t.id)) out.add(t);
        return out;
    }

    /** The tiles in the hidden list that this car offers, in the given order. */
    public static List<Tile> hiddenOf(List<Tile> tiles, String hidden) {
        List<String> h = parseOrder(hidden);
        List<Tile> out = new ArrayList<>();
        for (Tile t : tiles) if (h.contains(t.id)) out.add(t);
        return out;
    }

    /** The hidden list with {@code id} added ({@code hide} true) or taken out. */
    public static String setHidden(String hidden, String id, boolean hide) {
        List<String> h = parseOrder(hidden);
        h.remove(id);
        if (hide) h.add(id);
        return String.join(",", h);
    }

    /**
     * Moves visible tile {@code from} to visible position {@code to} and returns the full saved order: the visible tiles in
     * their new order, then the hidden ones (so an app added back lands at the end).
     */
    public static String moveVisible(List<Tile> ordered, String hidden, int from, int to) {
        List<Tile> v = move(visible(ordered, hidden), from, to);
        v.addAll(hiddenOf(ordered, hidden));
        return formatOrder(v);
    }

    /** The Jeep Center tab a tile opens (null when the tile opens its own screen). */
    public static CenterTabs.Tab centerTab(String id) {
        switch (id) {
            case CENTER: return CenterTabs.Tab.LIVE;
            case CODES: return CenterTabs.Tab.CODES;
            case LAB: return CenterTabs.Tab.LAB;
            case LOGS: return CenterTabs.Tab.LOGS;
            case MAP: return CenterTabs.Tab.MAP;
            default: return null;
        }
    }

    static List<String> ids(List<Tile> l) {
        List<String> out = new ArrayList<>();
        for (Tile t : l) out.add(t.id);
        return Collections.unmodifiableList(out);
    }
}
