package com.strickland.jeepdash.core;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Offline address search over a county address pack, no Android: the stored records ({@link Point}, {@link Range}), the index the app
 * implements over SQLite ({@link Index}), the match scoring (street name with one-letter typos, directionals, type, city, zip), the
 * placement of a house number along a TIGER address range by odd/even side, and the FTS query text. Results are {@link Hit}s sorted by
 * match tier then distance.
 */
public final class AddressSearch {
    private AddressSearch() { }

    public static final String SRC_POINT = "county address point", SRC_RANGE = "estimated from address range", SRC_ONLINE = "online (US Census)";

    /** One county address point. All text normalised as by {@link AddressParse}. */
    public static final class Point {
        public final String number, unit, pre, name, type, post, city, zip;
        public final int num;
        public final double lat, lon;

        public Point(String number, int num, String unit, String pre, String name, String type, String post, String city, String zip, double lat, double lon) {
            this.number = number; this.num = num; this.unit = unit; this.pre = pre; this.name = name; this.type = type; this.post = post;
            this.city = city; this.zip = zip; this.lat = lat; this.lon = lon;
        }
    }

    /** One side of a TIGER address feature: house numbers from..to with a parity, along a line. */
    public static final class Range {
        public final String pre, name, type, post, zip;
        public final char side;          // 'L' or 'R' of the drawing direction
        public final int from, to;
        public final char parity;        // 'E' even, 'O' odd, 'B' both
        public final double[] lon, lat;

        public Range(String pre, String name, String type, String post, String zip, char side, int from, int to, char parity, double[] lon, double[] lat) {
            this.pre = pre; this.name = name; this.type = type; this.post = post; this.zip = zip; this.side = side; this.from = from; this.to = to;
            this.parity = parity; this.lon = lon; this.lat = lat;
        }

        /** True when the number falls in the range on this side's parity. */
        public boolean covers(int n) {
            int lo = Math.min(from, to), hi = Math.max(from, to);
            if (n < lo || n > hi) return false;
            if (parity == 'E') return n % 2 == 0;
            if (parity == 'O') return n % 2 != 0;
            return true;
        }

        /** Position of house number n: along the line by its place in the range, a few metres to the range's side. Null when not covered. */
        public double[] locate(int n) {
            if (!covers(n) || lon.length < 2) return null;
            double t = from == to ? 0.5 : (n - (double) from) / (to - from);
            t = Math.max(0, Math.min(1, t));
            return along(lon, lat, t, side == 'L' ? SIDE_M : -SIDE_M);
        }

        public byte[] geometry() { return encode(lon, lat); }
    }

    /** How far a house is put from the street's centre line (metres) when it comes from a range. */
    public static final double SIDE_M = 9;

    /** A point at fraction t of the line's length, moved sideways by offsetM (positive = left of the line's direction). Returns {lat, lon}. */
    public static double[] along(double[] lon, double[] lat, double t, double offsetM) {
        double k = Math.cos(Math.toRadians(lat[0]));
        double[] len = new double[lon.length];
        double total = 0;
        for (int i = 1; i < lon.length; i++) {
            total += Math.hypot((lon[i] - lon[i - 1]) * k, lat[i] - lat[i - 1]);
            len[i] = total;
        }
        if (total == 0) return new double[]{lat[0], lon[0]};
        double want = total * t;
        int i = 1;
        while (i < lon.length - 1 && len[i] < want) i++;
        double seg = len[i] - len[i - 1];
        double u = seg == 0 ? 0 : (want - len[i - 1]) / seg;
        double x = lon[i - 1] + (lon[i] - lon[i - 1]) * u, y = lat[i - 1] + (lat[i] - lat[i - 1]) * u;
        double dx = (lon[i] - lon[i - 1]) * k, dy = lat[i] - lat[i - 1];
        double dl = Math.hypot(dx, dy);
        if (dl > 0 && offsetM != 0) {
            double deg = offsetM / 111320.0;
            double lx = -dy / dl, ly = dx / dl;               // left of the direction, in local degrees
            x += lx * deg / k;
            y += ly * deg;
        }
        return new double[]{y, x};
    }

    public static byte[] encode(double[] lon, double[] lat) {
        ByteBuffer b = ByteBuffer.allocate(lon.length * 8);
        for (int i = 0; i < lon.length; i++) { b.putFloat((float) lon[i]); b.putFloat((float) lat[i]); }
        return b.array();
    }

    /** Reads the line stored by {@link #encode}: result[0] = lon, result[1] = lat. */
    public static double[][] decode(byte[] data) {
        int n = data.length / 8;
        double[] lon = new double[n], lat = new double[n];
        ByteBuffer b = ByteBuffer.wrap(data);
        for (int i = 0; i < n; i++) { lon[i] = b.getFloat(); lat[i] = b.getFloat(); }
        return new double[][]{lon, lat};
    }

    /** What the app's SQLite store offers the search. */
    public interface Index {
        /** Every distinct normalised street name (points and ranges), for typo matching. */
        List<String> streetNames();

        /** Normalised street names that start with the typed words (an FTS prefix match in the app). */
        List<String> namesWithPrefix(String prefixWords);

        List<Point> points(String name, int num);

        List<Range> ranges(String name);
    }

    public static final class Hit {
        public final String label, source;
        public final double lat, lon;
        public final int quality;
        public double distM;

        public Hit(String label, String source, double lat, double lon, int quality) {
            this.label = label; this.source = source; this.lat = lat; this.lon = lon; this.quality = quality;
        }

        /** 2 = exact, 1 = close (a small difference), 0 = loose (a typo or a guess). */
        public int tier() { return AddressSearch.tier(quality); }
    }

    public static int tier(int quality) { return quality >= 90 ? 2 : quality >= 70 ? 1 : 0; }

    // ---------------- FTS ----------------

    /** FTS4 match text for street-name words: every word as a prefix, all required ("south j" is not used: only the name, "j*"); null when empty. */
    public static String ftsQuery(String nameWords) {
        List<String> w = MapSearch.tokens(nameWords);
        if (w.isEmpty()) return null;
        StringBuilder b = new StringBuilder();
        for (String s : w) { if (b.length() > 0) b.append(' '); b.append(s).append('*'); }
        return b.toString();
    }

    // ---------------- search ----------------

    public static final int MIN_QUALITY = 45;

    /** Street names the typed name may mean: exact, one typo (names of 4+ letters), or a longer name that starts with it. Value = penalty. */
    static List<Object[]> candidateNames(Index idx, String typed) {
        List<Object[]> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String n : idx.streetNames()) {
            if (n.equals(typed)) { out.add(new Object[]{n, 0}); seen.add(n); }
        }
        if (typed.length() >= 4) {
            for (String n : idx.streetNames()) {
                if (seen.contains(n)) continue;
                if (AddressParse.distance(typed, n, 1) <= 1) { out.add(new Object[]{n, 32}); seen.add(n); }
            }
        }
        if (typed.length() >= 3) {
            for (String n : idx.namesWithPrefix(typed)) {
                if (seen.add(n) && n.startsWith(typed)) out.add(new Object[]{n, 12});
            }
        }
        return out;
    }

    private static int score(AddressParse.Parsed q, int namePenalty, String pre, String type, String post, String city, String zip, boolean range) {
        int s = 100 - namePenalty;
        if (!q.pre.isEmpty()) { if (!q.pre.equals(pre)) s -= 22; } else if (!pre.isEmpty()) s -= 4;
        if (!q.type.isEmpty()) { if (!q.type.equals(type)) s -= 25; } else if (!type.isEmpty()) s -= 3;
        if (!q.post.isEmpty()) { if (!q.post.equals(post)) s -= 15; } else if (!post.isEmpty()) s -= 2;
        if (!q.city.isEmpty() && !city.isEmpty() && !q.city.equals(AddressParse.canonCity(city))) s -= 20;
        if (!q.zip.isEmpty() && !zip.isEmpty() && !q.zip.equals(zip)) s -= 30;
        if (range) s -= 5;
        return Math.max(0, s);
    }

    /**
     * Finds the typed address in the index. Needs a house number and a street name; returns an empty list otherwise. Sorted by tier (exact first),
     * then distance from (nearLat, nearLon), then quality.
     */
    public static List<Hit> search(Index idx, AddressParse.Parsed q, double nearLat, double nearLon, int limit) {
        List<Hit> out = new ArrayList<>();
        if (q.num < 0 || q.name.isEmpty()) return out;
        Set<String> pointStreets = new HashSet<>();
        List<Hit> ranges = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Object[] c : candidateNames(idx, q.name)) {
            String name = (String) c[0];
            int pen = (Integer) c[1];
            for (Point p : idx.points(name, q.num)) {
                int s = score(q, pen, p.pre, p.type, p.post, p.city, p.zip, false);
                if (!q.unit.isEmpty() && p.unit.equals(q.unit)) s = Math.min(100, s + 2);
                else if (q.unit.isEmpty() && !p.unit.isEmpty()) s = Math.max(0, s - 1);
                if (s < MIN_QUALITY) continue;
                AddressParse.Parsed lp = AddressParse.fromColumns(p.number, p.unit, p.pre, p.name, p.type, p.post, p.city, p.zip);
                String label = AddressParse.label(lp);
                if (!seen.add(label + "|" + Math.round(p.lat * 1e5) + "|" + Math.round(p.lon * 1e5))) continue;
                out.add(new Hit(label, SRC_POINT, p.lat, p.lon, s));
                pointStreets.add(p.pre + "|" + p.name + "|" + p.type + "|" + p.post);
            }
            for (Range r : idx.ranges(name)) {
                double[] pos = r.locate(q.num);
                if (pos == null) continue;
                int s = score(q, pen, r.pre, r.type, r.post, "", r.zip, true);
                if (s < MIN_QUALITY) continue;
                AddressParse.Parsed lp = new AddressParse.Parsed();
                lp.number = q.number.isEmpty() ? String.valueOf(q.num) : q.number;
                lp.pre = r.pre; lp.name = r.name; lp.type = r.type; lp.post = r.post; lp.zip = r.zip;
                lp.city = q.city;                       // TIGER ranges carry a zip, not a city: show the city the owner typed
                String label = AddressParse.label(lp);
                if (!seen.add(label + "|" + Math.round(pos[0] * 1e4) + "|" + Math.round(pos[1] * 1e4))) continue;
                ranges.add(new Hit(label, SRC_RANGE, pos[0], pos[1], s));
            }
        }
        // a real point for the same house makes the guess from the range unnecessary
        for (Hit h : ranges) {
            boolean covered = false;
            for (Hit o : out) if (o.source.equals(SRC_POINT) && MapSearch.distanceM(o.lat, o.lon, h.lat, h.lon) < 400 && o.label.toLowerCase(Locale.ROOT).startsWith(h.label.toLowerCase(Locale.ROOT).split(",")[0])) { covered = true; break; }
            if (!covered) out.add(h);
        }
        for (Hit h : out) h.distM = MapSearch.distanceM(nearLat, nearLon, h.lat, h.lon);
        Collections.sort(out, (a, b) -> {
            if (a.tier() != b.tier()) return b.tier() - a.tier();
            int d = Double.compare(a.distM, b.distM);
            return d != 0 ? d : b.quality - a.quality;
        });
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }
}
