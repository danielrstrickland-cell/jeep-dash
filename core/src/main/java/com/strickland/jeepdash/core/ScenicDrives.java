package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** The hand-picked drive library (assets/scenic/drives.json): read once, offline. Corbett has no waypoints and a fwcArea: it routes to the nearest FWC entrance. */
public final class ScenicDrives {
    private ScenicDrives() { }

    public static final class Drive {
        public final String id, name, area, notes, fwcArea;
        public final List<String> tags;
        public final boolean loop, dirt;
        /** Waypoints {lat, lon} in order; empty for an area drive. */
        public final double[][] via;

        Drive(String id, String name, String area, String notes, String fwcArea, List<String> tags, boolean loop, boolean dirt, double[][] via) {
            this.id = id; this.name = name; this.area = area; this.notes = notes; this.fwcArea = fwcArea;
            this.tags = Collections.unmodifiableList(tags); this.loop = loop; this.dirt = dirt; this.via = via;
        }

        /** Straight-line miles between the waypoints in order: a floor for the real length (roads wind), never a routed figure. */
        public double straightMiles() {
            double m = 0;
            for (int i = 1; i < via.length; i++) m += TrailLog.metres(via[i - 1][0], via[i - 1][1], via[i][0], via[i][1]);
            return m / 1609.344;
        }

        public boolean hasTag(String t) { return tags.contains(t); }
    }

    /** Parses the JSON text; throws IllegalArgumentException when it is not a drive list. Drives with no name or id are skipped. */
    @SuppressWarnings("unchecked")
    public static List<Drive> parse(String json) {
        Object root = Json.parse(json);
        if (!(root instanceof Map)) throw new IllegalArgumentException("not a drive list");
        Object list = ((Map<String, Object>) root).get("drives");
        if (!(list instanceof List)) throw new IllegalArgumentException("no drives list");
        List<Drive> out = new ArrayList<>();
        for (Object o : (List<Object>) list) {
            if (!(o instanceof Map)) continue;
            Map<String, Object> m = (Map<String, Object>) o;
            String id = str(m.get("id")), name = str(m.get("name"));
            if (id.isEmpty() || name.isEmpty()) continue;
            List<String> tags = new ArrayList<>();
            Object t = m.get("tags");
            if (t instanceof List) for (Object x : (List<Object>) t) tags.add(str(x));
            List<double[]> via = new ArrayList<>();
            Object v = m.get("via");
            if (v instanceof List) for (Object p : (List<Object>) v) {
                if (!(p instanceof List) || ((List<Object>) p).size() < 2) continue;
                Object la = ((List<Object>) p).get(0), lo = ((List<Object>) p).get(1);
                if (la instanceof Number && lo instanceof Number) via.add(new double[]{((Number) la).doubleValue(), ((Number) lo).doubleValue()});
            }
            out.add(new Drive(id, name, str(m.get("area")), str(m.get("notes")), str(m.get("fwcArea")), tags, Boolean.TRUE.equals(m.get("loop")),
                    Boolean.TRUE.equals(m.get("dirt")), via.toArray(new double[0][])));
        }
        return out;
    }

    private static String str(Object o) { return o instanceof String ? (String) o : ""; }

    /** Every waypoint of every drive, with its drive, for snapping a generated loop toward roads worth driving. */
    public static final class Anchor {
        public final double lat, lon;
        public final Drive drive;
        Anchor(double lat, double lon, Drive drive) { this.lat = lat; this.lon = lon; this.drive = drive; }
    }

    public static List<Anchor> anchors(List<Drive> drives) {
        List<Anchor> out = new ArrayList<>();
        for (Drive d : drives) if (!d.dirt) for (double[] p : d.via) out.add(new Anchor(p[0], p[1], d));
        return out;
    }

    public static Drive byId(List<Drive> drives, String id) {
        for (Drive d : drives) if (d.id.equals(id)) return d;
        return null;
    }

    /** One FWC wildlife management area entrance. */
    public static final class Entrance {
        public final String name, area;
        public final double lat, lon;
        Entrance(String name, String area, double lat, double lon) { this.name = name; this.area = area; this.lat = lat; this.lon = lon; }
    }

    /**
     * The entrances of an area out of the FWC entrance dataset as the app stores it (the features, comma-joined, as {@link Fwc#tag} left them), whose
     * area or entrance name contains areaWord ("Corbett"), case ignored. Features without a point are skipped; text that cannot be read gives an empty list.
     */
    @SuppressWarnings("unchecked")
    public static List<Entrance> entrances(String part, String areaWord) {
        List<Entrance> out = new ArrayList<>();
        if (part == null || part.trim().isEmpty()) return out;
        Object root;
        try {
            root = Json.parse("[" + part + "]");
        } catch (RuntimeException e) {
            return out;
        }
        String w = areaWord.toLowerCase(java.util.Locale.US);
        for (Object f : (List<Object>) root) {
            if (!(f instanceof Map)) continue;
            Object g = ((Map<String, Object>) f).get("geometry"), pr = ((Map<String, Object>) f).get("properties");
            if (!(g instanceof Map) || !(pr instanceof Map)) continue;
            Map<String, Object> props = (Map<String, Object>) pr;
            if (props.containsKey(Fwc.PROP_DS) && !"ent".equals(props.get(Fwc.PROP_DS))) continue;
            Object c = ((Map<String, Object>) g).get("coordinates");
            if (c instanceof List && !((List<Object>) c).isEmpty() && ((List<Object>) c).get(0) instanceof List) c = ((List<Object>) c).get(0);     // a multipoint: its first
            if (!(c instanceof List) || ((List<Object>) c).size() < 2 || !(((List<Object>) c).get(0) instanceof Number) || !(((List<Object>) c).get(1) instanceof Number)) continue;
            String name = str(props.get("NAME_ENT")), area = str(props.get("NAME_WMA"));
            if (!(name + " " + area).toLowerCase(java.util.Locale.US).contains(w)) continue;
            out.add(new Entrance(name, area, ((Number) ((List<Object>) c).get(1)).doubleValue(), ((Number) ((List<Object>) c).get(0)).doubleValue()));
        }
        return out;
    }

    /** The entrance nearest a point, or null with none. */
    public static Entrance nearest(List<Entrance> list, double lat, double lon) {
        Entrance best = null;
        double bd = Double.MAX_VALUE;
        for (Entrance e : list) {
            double d = TrailLog.metres(lat, lon, e.lat, e.lon);
            if (d < bd) { bd = d; best = e; }
        }
        return best;
    }
}
