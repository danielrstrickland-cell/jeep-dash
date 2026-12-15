package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Which widgets Home shows, in three columns, and the colour each was given. Saved as text:
 * columns split by "|", widgets by ",", a widget as kind[:param][@hue] (hue in degrees, missing for the moving colour).
 * The Apps widget is always somewhere (it is the way into every screen), so it cannot be removed.
 */
public final class HomeLayout {
    public static final String ENGINE = "engine", MAP = "map", MUSIC = "music", TRIP = "trip", APPS = "apps", HEALTH = "health", GRAPH = "graph", VALUE = "value";
    /** What "Add widget" offers, in order. */
    public static final String[] ADDABLE = {VALUE, GRAPH, TRIP, HEALTH, MUSIC, MAP, ENGINE};
    /** The live values a single-value widget can show. */
    public static final String[] VALUES = {"speed", "rpm", "coolant", "batt_v", "ltft", "stft", "throttle", "map_kpa", "iat", "spark", "o2_front", "load"};
    public static final String DEFAULT = "engine|map,music|trip,apps";

    public static final class Widget {
        public final String kind, param;
        public final float hue;          // NaN: the moving colour
        public Widget(String kind, String param, float hue) { this.kind = kind; this.param = param; this.hue = hue; }
        public Widget withHue(float h) { return new Widget(kind, param, h); }
        String format() {
            return kind + (param == null ? "" : ":" + param) + (Float.isNaN(hue) ? "" : "@" + Math.round(hue));
        }
        public String key() { return kind + (param == null ? "" : ":" + param); }
    }

    public final List<List<Widget>> cols = new ArrayList<>();

    private HomeLayout() { for (int i = 0; i < 3; i++) cols.add(new ArrayList<>()); }

    public static HomeLayout parse(String s) {
        HomeLayout l = new HomeLayout();
        String[] c = (s == null || s.trim().isEmpty() ? DEFAULT : s).split("\\|", -1);
        for (int i = 0; i < 3 && i < c.length; i++) {
            for (String w : c[i].split(",")) {
                Widget x = widget(w.trim());
                if (x != null) l.cols.get(i).add(x);
            }
        }
        if (l.find(APPS) == null) l.cols.get(2).add(new Widget(APPS, null, Float.NaN));
        return l;
    }

    static Widget widget(String w) {
        if (w.isEmpty()) return null;
        float hue = Float.NaN;
        int at = w.indexOf('@');
        if (at >= 0) {
            try { hue = Float.parseFloat(w.substring(at + 1)); } catch (NumberFormatException ignored) { }
            w = w.substring(0, at);
        }
        String kind = w, param = null;
        int colon = w.indexOf(':');
        if (colon >= 0) { kind = w.substring(0, colon); param = w.substring(colon + 1); }
        switch (kind) {
            case ENGINE: case MAP: case MUSIC: case TRIP: case APPS: case HEALTH: case GRAPH: return new Widget(kind, null, hue);
            case VALUE: return param != null && !param.isEmpty() ? new Widget(kind, param, hue) : null;
            default: return null;
        }
    }

    public String format() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            if (i > 0) b.append('|');
            List<Widget> c = cols.get(i);
            for (int k = 0; k < c.size(); k++) { if (k > 0) b.append(','); b.append(c.get(k).format()); }
        }
        return b.toString();
    }

    /** All widgets, column by column, top to bottom (the order colours are handed out in). */
    public List<Widget> all() {
        List<Widget> out = new ArrayList<>();
        for (List<Widget> c : cols) out.addAll(c);
        return out;
    }

    public Widget find(String kind) {
        for (Widget w : all()) if (w.kind.equals(kind)) return w;
        return null;
    }

    /** Removes a widget (not Apps). False when it is Apps or not there. */
    public boolean remove(Widget w) {
        if (w == null || APPS.equals(w.kind)) return false;
        for (List<Widget> c : cols) if (c.remove(w)) return true;
        return false;
    }

    /** Adds a widget to the column with the fewest widgets (the left one on a tie). */
    public void add(Widget w) {
        int best = 0;
        for (int i = 1; i < 3; i++) if (cols.get(i).size() < cols.get(best).size()) best = i;
        cols.get(best).add(w);
    }

    public void replace(Widget old, Widget now) {
        for (List<Widget> c : cols) {
            int i = c.indexOf(old);
            if (i >= 0) { c.set(i, now); return; }
        }
    }

    /** Moves a widget one place up or down within its column (-1 up, +1 down). */
    public void move(Widget w, int by) {
        for (List<Widget> c : cols) {
            int i = c.indexOf(w), j = i + by;
            if (i >= 0 && j >= 0 && j < c.size()) { Collections.swap(c, i, j); return; }
        }
    }

    public static String title(String kind) {
        switch (kind) {
            case ENGINE: return "Engine computer";
            case MAP: return "Map";
            case MUSIC: return "Now playing";
            case TRIP: return "Trip";
            case APPS: return "Apps";
            case HEALTH: return "Health";
            case GRAPH: return "Last 10 minutes";
            default: return "Live value";
        }
    }

    public static String describe(String kind) {
        switch (kind) {
            case ENGINE: return "Speed, rpm, coolant, battery, trim, graph";
            case MAP: return "Offline map that follows the Jeep";
            case MUSIC: return "Kenwood or phone, with controls";
            case TRIP: return "Miles, time, average speed, idle";
            case HEALTH: return "Codes, oil, coolant, charging";
            case GRAPH: return "Rpm and battery, last 10 minutes";
            case VALUE: return "One sensor, big";
            default: return "";
        }
    }
}
