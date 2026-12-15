package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Offline search, pure part. {@link #index} turns the decoded vector tile of an area into search entries (street names, places, POIs,
 * water, parks, peaks and addresses: a house number plus the nearest street); the app stores them in a SQLite FTS table. {@link #query}
 * makes the match text and the distance ordering for it, and {@link #rank} sorts, de-duplicates and merges saved spots.
 */
public final class MapSearch {
    private MapSearch() { }

    public static final class Entry {
        public final String name, kind, cls, extra;
        public final double lat, lon;
        public Entry(String name, String kind, String cls, String extra, double lat, double lon) {
            this.name = name; this.kind = kind; this.cls = cls; this.extra = extra; this.lat = lat; this.lon = lon;
        }
        /** One row per place per tile: the same thing twice in a tile (or in a tile's buffer next to it) is stored once. */
        public String key() { return kind + "|" + name.toLowerCase(Locale.ROOT) + "|" + Math.round(lat * 20000) + "|" + Math.round(lon * 20000); }
    }

    public static final class Hit {
        public final String name, kind, cls;
        public final double lat, lon;
        public double distM;
        public final boolean saved;
        public final String spotId;
        /** Extra line for the result list ("county address point"), or null. */
        public String detail;
        public Hit(String name, String kind, String cls, double lat, double lon, boolean saved, String spotId) {
            this.name = name; this.kind = kind; this.cls = cls; this.lat = lat; this.lon = lon; this.saved = saved; this.spotId = spotId;
        }
    }

    // ---------------- words ----------------

    /** What a person might type for a point of interest class (so "gas" finds a Shell). */
    public static String kindWords(String cls) {
        if (cls == null) return "";
        switch (cls) {
            case "fuel": return "gas fuel station petrol";
            case "charging_station": return "charging ev station";
            case "grocery": case "supermarket": case "convenience": return "store grocery market shop";
            case "shop": case "department_store": case "clothing_store": return "store shop";
            case "pharmacy": return "pharmacy drug store";
            case "restaurant": return "restaurant food";
            case "fast_food": return "fast food restaurant";
            case "cafe": return "cafe coffee";
            case "bar": case "beer": return "bar pub";
            case "ice_cream": return "ice cream";
            case "lodging": return "hotel motel lodging";
            case "campsite": case "caravan_site": return "camp campground camping";
            case "hospital": return "hospital emergency";
            case "doctor": case "dentist": return "doctor clinic";
            case "police": return "police";
            case "fire_station": return "fire station";
            case "parking": return "parking";
            case "bank": case "atm": return "bank atm";
            case "car_repair": case "car": case "car_parts": return "auto car parts repair mechanic";
            case "post": return "post office mail";
            case "school": case "college": case "university": return "school";
            case "park": return "park";
            case "library": return "library";
            case "marina": case "harbor": return "marina boat harbor";
            default: return cls.replace('_', ' ');
        }
    }

    // ---------------- indexing ----------------

    private static final class Seg {
        final String name;
        final double[] x, y;                  // world tile units
        Seg(String name, double[] x, double[] y) { this.name = name; this.x = x; this.y = y; }
    }

    private static String nameOf(Mvt.Feature f) {
        String n = f.str("name");
        if (n == null || n.trim().isEmpty()) n = f.str("name_en");
        return n == null ? null : n.trim();
    }

    /** Entries for one tile (z/x/y) from its decoded layers. */
    public static List<Entry> index(List<Mvt.Layer> layers, int z, int tx, int ty) {
        List<Entry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<Seg> streets = new ArrayList<>();
        double n = Math.pow(2, z);
        Map<String, double[]> bestStreet = new HashMap<>();   // name -> longest line mid point (world units) and its length
        for (Mvt.Layer l : layers) {
            double ext = l.extent <= 0 ? 4096 : l.extent;
            switch (l.name) {
                case "transportation_name": {
                    for (Mvt.Feature f : l.features) {
                        String name = nameOf(f);
                        if (name == null || f.parts.isEmpty()) continue;
                        int[] best = null;
                        for (int[] p : f.parts) if (best == null || p.length > best.length) best = p;
                        int pts = best.length / 2;
                        double[] xs = new double[pts], ys = new double[pts];
                        double len = 0;
                        for (int i = 0; i < pts; i++) {
                            xs[i] = tx + best[2 * i] / ext;
                            ys[i] = ty + best[2 * i + 1] / ext;
                            if (i > 0) len += Math.hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1]);
                        }
                        streets.add(new Seg(name, xs, ys));
                        int mid = pts / 2;
                        double[] cur = bestStreet.get(name);
                        if (cur == null || len > cur[2]) bestStreet.put(name, new double[]{xs[mid], ys[mid], len});
                    }
                    break;
                }
                case "place": case "water_name": case "mountain_peak": case "aerodrome_label": case "poi": case "park": {
                    String kind = l.name.equals("place") ? "place" : l.name.equals("poi") ? "poi" : l.name.equals("water_name") ? "water"
                            : l.name.equals("mountain_peak") ? "peak" : l.name.equals("park") ? "park" : "poi";
                    for (Mvt.Feature f : l.features) {
                        String name = nameOf(f);
                        if (name == null || f.parts.isEmpty()) continue;
                        if (l.name.equals("park") && f.type != Mvt.POINT) continue;      // park polygons repeat in every tile; their label points are enough
                        double[] c = center(f, tx, ty, ext);
                        if (c == null) continue;
                        String cls = f.str("class");
                        if (cls == null) cls = l.name.equals("aerodrome_label") ? "airport" : kind;
                        String sub = f.str("subclass");
                        String extra = (kindWords(cls) + " " + (sub == null || sub.equals(cls) ? "" : kindWords(sub))).trim();
                        add(out, seen, new Entry(name, kind, cls, extra, lat(c[1], n), lon(c[0], n)));
                    }
                    break;
                }
                default:
                    break;
            }
        }
        // one entry per street name per tile: the middle of its longest line
        for (Map.Entry<String, double[]> e : bestStreet.entrySet())
            add(out, seen, new Entry(e.getKey(), "street", "street", "street road", lat(e.getValue()[1], n), lon(e.getValue()[0], n)));
        // addresses: a house number and the nearest named street in the tile
        for (Mvt.Layer l : layers) {
            if (!l.name.equals("housenumber")) continue;
            double ext = l.extent <= 0 ? 4096 : l.extent;
            for (Mvt.Feature f : l.features) {
                String num = f.str("housenumber");
                if (num == null || num.trim().isEmpty() || f.parts.isEmpty()) continue;
                double[] c = center(f, tx, ty, ext);
                if (c == null) continue;
                String street = nearestStreet(streets, c[0], c[1]);
                if (street == null) continue;
                add(out, seen, new Entry(num.trim() + " " + street, "address", "address", "address", lat(c[1], n), lon(c[0], n)));
            }
        }
        return out;
    }

    private static void add(List<Entry> out, Set<String> seen, Entry e) { if (seen.add(e.key())) out.add(e); }

    private static double[] center(Mvt.Feature f, int tx, int ty, double ext) {
        double sx = 0, sy = 0;
        int c = 0;
        int[] part = f.parts.get(0);
        if (f.type == Mvt.LINE && part.length >= 4) {
            int mid = (part.length / 2) / 2;
            return new double[]{tx + part[2 * mid] / ext, ty + part[2 * mid + 1] / ext};
        }
        for (int i = 0; i + 1 < part.length; i += 2) { sx += part[i]; sy += part[i + 1]; c++; }
        if (c == 0) return null;
        return new double[]{tx + sx / c / ext, ty + sy / c / ext};
    }

    private static String nearestStreet(List<Seg> streets, double x, double y) {
        String best = null;
        double bd = Double.MAX_VALUE;
        for (Seg s : streets) {
            for (int i = 0; i + 1 < s.x.length; i++) {
                double d = segDist2(x, y, s.x[i], s.y[i], s.x[i + 1], s.y[i + 1]);
                if (d < bd) { bd = d; best = s.name; }
            }
        }
        return best;
    }

    private static double segDist2(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay;
        double l2 = dx * dx + dy * dy;
        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l2));
        double qx = ax + t * dx - px, qy = ay + t * dy - py;
        return qx * qx + qy * qy;
    }

    private static double lon(double worldX, double n) { return worldX / n * 360.0 - 180.0; }

    private static double lat(double worldY, double n) { return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * worldY / n)))); }

    // ---------------- query ----------------

    /** The words of a typed search (letters and digits, lower case, at most 8). */
    public static List<String> tokens(String input) {
        List<String> t = new ArrayList<>();
        if (input == null) return t;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i <= input.length(); i++) {
            char c = i < input.length() ? input.charAt(i) : ' ';
            if (Character.isLetterOrDigit(c)) cur.append(Character.toLowerCase(c));
            else if (cur.length() > 0) {
                if (t.size() < 8) t.add(cur.toString());
                cur.setLength(0);
            }
        }
        return t;
    }

    /** SQLite FTS match text: every word as a prefix, all required ("main st" is {@code main* st*}); null when there is nothing to search for. */
    public static String match(String input) {
        List<String> t = tokens(input);
        if (t.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (String s : t) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(s).append('*');
        }
        return sb.toString();
    }

    /** SQL order-by that sorts rows by flat distance to a point (cheap, good enough to pick the nearest few hundred). */
    public static String distanceOrder(String latCol, String lonCol, double lat, double lon) {
        double k = Math.cos(Math.toRadians(lat));
        return String.format(Locale.US, "((%s - %.6f) * (%s - %.6f) + (%s - %.6f) * (%s - %.6f) * %.6f)", latCol, lat, latCol, lat, lonCol, lon, lonCol, lon, k * k);
    }

    public static double distanceM(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371008.8 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /** Saved spots that match the typed words (name, note, category words). */
    public static List<Hit> spotHits(List<Spot> spots, String input) {
        List<String> t = tokens(input);
        List<Hit> out = new ArrayList<>();
        if (t.isEmpty()) return out;
        for (Spot s : spots) {
            List<String> words = tokens(s.title() + " " + (s.note == null ? "" : s.note) + " " + s.category.label + " " + s.category.words + " saved spot");
            boolean all = true;
            for (String q : t) {
                boolean any = false;
                for (String w : words) if (w.startsWith(q)) { any = true; break; }
                if (!any) { all = false; break; }
            }
            if (all) out.add(new Hit(s.title(), "spot", s.category.name().toLowerCase(Locale.ROOT), s.lat, s.lon, true, s.id));
        }
        return out;
    }

    /** Sorts by distance from the point, keeps one street/place/water per name and one POI or address per name within 100 m, caps the list. */
    public static List<Hit> rank(List<Hit> hits, double lat, double lon, int limit) {
        for (Hit h : hits) h.distM = distanceM(lat, lon, h.lat, h.lon);
        List<Hit> sorted = new ArrayList<>(hits);
        Collections.sort(sorted, new Comparator<Hit>() {
            @Override public int compare(Hit a, Hit b) { return Double.compare(a.distM, b.distM); }
        });
        List<Hit> out = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Hit h : sorted) {
            String low = h.name.toLowerCase(Locale.ROOT);
            if (h.saved) { out.add(h); continue; }
            boolean wide = h.kind.equals("street") || h.kind.equals("place") || h.kind.equals("water") || h.kind.equals("park") || h.kind.equals("peak");
            if (wide) {
                if (!names.add(h.kind + "|" + low)) continue;
            } else {
                boolean dup = false;
                for (Hit o : out) if (!o.saved && o.kind.equals(h.kind) && o.name.equalsIgnoreCase(h.name) && distanceM(o.lat, o.lon, h.lat, h.lon) < 100) { dup = true; break; }
                if (dup) continue;
            }
            out.add(h);
            if (out.size() >= limit) break;
        }
        return out;
    }

    public static String distanceText(double m) {
        double mi = m / 1609.344;
        if (mi < 0.1) return Math.round(m * 3.28084 / 10) * 10 + " ft";
        return String.format(Locale.US, mi < 10 ? "%.1f mi" : "%.0f mi", mi);
    }
}
