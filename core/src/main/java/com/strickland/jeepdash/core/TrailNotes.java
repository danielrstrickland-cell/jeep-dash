package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Trail difficulty notes: the owner's own notes about a spot or stretch of trail (a soft sand bend, a deep puddle, a gate), each with a
 * difficulty from his own judgment. Kept as text on the tablet, so they work offline. Nothing is generated or guessed.
 */
public final class TrailNotes {
    private TrailNotes() { }

    public enum Level {
        EASY("Easy", "#4cd964"), MODERATE("Moderate", "#ffd60a"), HARD("Hard", "#ff9f0a"), EXTREME("Extreme", "#ff453a");
        public final String label, color;
        Level(String l, String c) { label = l; color = c; }
        public static Level of(String s) {
            if (s != null) for (Level l : values()) if (l.name().equalsIgnoreCase(s) || l.label.equalsIgnoreCase(s)) return l;
            return MODERATE;
        }
    }

    public static final class Note {
        public final String id, text, route;      // route: e.g. "Route 4" or "" when the note is just a spot
        public final Level level;
        public final double lat, lon;
        public final long timeMs;
        public Note(String id, double lat, double lon, Level level, String route, String text, long timeMs) {
            this.id = id; this.lat = lat; this.lon = lon; this.level = level; this.route = route == null ? "" : route; this.text = text == null ? "" : text; this.timeMs = timeMs;
        }
        public String title() { return level.label + (route.isEmpty() ? "" : " · " + route); }
    }

    private static String clean(String s) { return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }

    public static String encode(Note n) {
        return String.format(Locale.US, "%s\t%.7f\t%.7f\t%s\t%d\t%s\t%s", clean(n.id), n.lat, n.lon, n.level.name(), n.timeMs, clean(n.route), clean(n.text));
    }

    public static Note decode(String line) {
        if (line == null) return null;
        String[] f = line.split("\t", -1);
        if (f.length < 7) return null;
        try {
            return new Note(f[0], Double.parseDouble(f[1]), Double.parseDouble(f[2]), Level.of(f[3]), f[5], f[6], Long.parseLong(f[4]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static List<Note> decodeAll(String text) {
        List<Note> out = new ArrayList<>();
        if (text != null) for (String l : text.split("\n")) { Note n = decode(l); if (n != null) out.add(n); }
        return out;
    }

    public static String encodeAll(List<Note> notes) {
        StringBuilder sb = new StringBuilder();
        for (Note n : notes) sb.append(encode(n)).append('\n');
        return sb.toString();
    }

    /** The notes within maxM of a point, nearest first. */
    public static List<Note> near(List<Note> all, double lat, double lon, double maxM) {
        List<Note> out = new ArrayList<>();
        final double[] d = new double[all.size()];
        List<double[]> tmp = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            double m = TrailLog.metres(lat, lon, all.get(i).lat, all.get(i).lon);
            if (m <= maxM) tmp.add(new double[]{m, i});
        }
        tmp.sort((a, b) -> Double.compare(a[0], b[0]));
        for (double[] t : tmp) out.add(all.get((int) t[1]));
        return out;
    }

    /** Map layer: Point features with d (level name), c (colour), t (short text). */
    public static String geoJson(List<Note> notes) {
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (Note n : notes) {
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"type\":\"Feature\",\"properties\":{\"id\":\"").append(json(n.id)).append("\",\"d\":\"").append(n.level.name()).append("\",\"c\":\"").append(n.level.color)
                    .append("\",\"t\":\"").append(json(n.level.label)).append("\"},\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
                    .append(String.format(Locale.US, "%.6f,%.6f", n.lon, n.lat)).append("]}}");
        }
        return sb.append("]}").toString();
    }

    static String json(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c < 32) sb.append(' ');
            else sb.append(c);
        }
        return sb.toString();
    }
}
