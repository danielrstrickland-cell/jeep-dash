package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What the map downloads say about themselves, with no Android: the layers an area can have, how speed and the time left are worked out,
 * the plain-words reasons a layer failed, the one line shown per layer, and the lines written to the diagnostics log (tag MAPDL).
 */
public final class MapDl {
    private MapDl() { }

    public static final String LOG_TAG = "MAPDL";

    /** Every layer of an area, in the order the download does them. */
    public enum Layer {
        MAP("Map", "map"), TERRAIN("Terrain", "terrain"), SATELLITE("Satellite", "satellite"), COUNTY("County aerials (Palm Beach 2025)", "county"),
        ROUTING("Routing", "routing"), PUBLIC("Public land", "public land"), WMA("FWC wildlife area data", "fwc"), CONTOURS("Contours", "contours"),
        TRAIL("Florida Trail", "trail"), WETLANDS("Wetlands", "wetlands"), WATER("Water lines", "water"), INFO("FWC area info", "info"),
        ADDRESS("Address search (county)", "address"), SEARCH("Search index", "search");

        public final String label, key;

        Layer(String label, String key) { this.label = label; this.key = key; }

        public static Layer byKey(String k) {
            for (Layer l : values()) if (l.key.equals(k)) return l;
            return null;
        }
    }

    public enum State {
        WAITING("Waiting"), RUNNING("Downloading"), PAUSED("Paused"), DONE("Done"), FAILED("Failed"), SKIPPED("Skipped");

        public final String text;

        State(String t) { text = t; }

        public static State byName(String n) {
            for (State s : values()) if (s.name().equals(n)) return s;
            return WAITING;
        }
    }

    /** The layers an area gets: map and terrain and public land always, the others as chosen; search index last (it reads the map). */
    public static List<Layer> plan(boolean satellite, boolean routing, boolean wma, boolean contours) {
        return plan(satellite, false, routing, wma, contours, false, false, false, false);
    }

    /** The same with the county aerials and the Corbett extras (Florida Trail, wetlands, water lines, FWC area info). */
    public static List<Layer> plan(boolean satellite, boolean county, boolean routing, boolean wma, boolean contours,
                                   boolean trail, boolean wetlands, boolean water, boolean info) {
        return plan(satellite, county, routing, wma, contours, trail, wetlands, water, info, false);
    }

    /** The same with the county address pack (Palm Beach / St. Lucie) before the search index. */
    public static List<Layer> plan(boolean satellite, boolean county, boolean routing, boolean wma, boolean contours,
                                   boolean trail, boolean wetlands, boolean water, boolean info, boolean address) {
        List<Layer> l = new ArrayList<>();
        l.add(Layer.MAP);
        l.add(Layer.TERRAIN);
        if (satellite) l.add(Layer.SATELLITE);
        if (county) l.add(Layer.COUNTY);
        if (routing) l.add(Layer.ROUTING);
        l.add(Layer.PUBLIC);
        if (wma) l.add(Layer.WMA);
        if (contours) l.add(Layer.CONTOURS);
        if (trail) l.add(Layer.TRAIL);
        if (wetlands) l.add(Layer.WETLANDS);
        if (water) l.add(Layer.WATER);
        if (info) l.add(Layer.INFO);
        if (address) l.add(Layer.ADDRESS);
        l.add(Layer.SEARCH);
        return l;
    }

    // ---------------- speed and time left ----------------

    /** Download speed over the last few seconds, from byte counts noted as the download goes. */
    public static final class Speed {
        private static final long WINDOW_MS = 15_000;
        private final long[] t = new long[64];
        private final long[] b = new long[64];
        private int n, head;

        /** Notes the bytes done so far at a time (ms). Counts that go backwards (a restart) clear the history. */
        public synchronized void add(long timeMs, long bytes) {
            if (n > 0) {
                int last = (head + n - 1) % t.length;
                if (bytes < b[last] || timeMs < t[last]) { n = 0; head = 0; }
                else if (timeMs - t[last] < 400) { b[last] = bytes; return; }
            }
            if (n == t.length) { head = (head + 1) % t.length; n--; }
            int at = (head + n) % t.length;
            t[at] = timeMs;
            b[at] = bytes;
            n++;
            while (n > 2 && timeMs - t[head] > WINDOW_MS) { head = (head + 1) % t.length; n--; }
        }

        /** Bytes a second, 0 when there is too little to say. */
        public synchronized double bps() {
            if (n < 2) return 0;
            int first = head, last = (head + n - 1) % t.length;
            long dt = t[last] - t[first];
            if (dt < 1000) return 0;
            return Math.max(0, (b[last] - b[first]) * 1000.0 / dt);
        }

        public synchronized void clear() { n = 0; head = 0; }
    }

    /** Seconds left at this speed, or -1 when it cannot be said. */
    public static long etaSeconds(long remainingBytes, double bps) {
        if (remainingBytes <= 0) return 0;
        if (bps < 1024) return -1;
        return Math.round(remainingBytes / bps);
    }

    /** Total size to expect: the real figure when the server said it, else extrapolated from the share done, else the planning estimate. */
    public static long totalBytes(long bytesDone, long countDone, long countTotal, long estimateBytes) {
        if (countTotal > 0 && countDone >= Math.max(20, countTotal / 20)) return Math.max(bytesDone, Math.round(bytesDone * (double) countTotal / countDone));
        return Math.max(bytesDone, estimateBytes);
    }

    public static double percent(long done, long total) {
        if (total <= 0) return 0;
        return Math.max(0, Math.min(100, done * 100.0 / total));
    }

    // ---------------- words ----------------

    public static String mb(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.US, "%.1f GB", bytes / (double) (1L << 30));
        double m = bytes / 1048576.0;
        if (m < 10 && bytes > 0) return String.format(Locale.US, "%.1f MB", Math.max(0.1, m));
        return String.format(Locale.US, "%d MB", Math.round(m));
    }

    public static String speed(double bps) {
        if (bps < 1024) return "";
        if (bps >= 1048576) return String.format(Locale.US, "%.1f MB/s", bps / 1048576.0);
        return String.format(Locale.US, "%d KB/s", Math.round(bps / 1024.0));
    }

    public static String eta(long seconds) {
        if (seconds < 0) return "";
        if (seconds < 45) return "under a minute left";
        if (seconds < 90) return "about 1 min left";
        if (seconds < 3600) return "about " + Math.round(seconds / 60.0) + " min left";
        long h = seconds / 3600, m = Math.round((seconds % 3600) / 60.0);
        if (m == 60) { h++; m = 0; }
        return "about " + h + " h " + m + " min left";
    }

    public static String date(long ms) {
        if (ms <= 0) return "never";
        java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"), Locale.US);
        c.setTimeInMillis(ms);
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH));
    }

    /** One layer, one line: "Satellite: 43% · 18 of 41 MB · 2.1 MB/s · about 4 min left", "Map: Done · 14 MB", "Routing: Failed: server said 403". */
    public static String line(Layer layer, State state, long doneBytes, long totalBytes, double bps, long etaSec, String reason, String detail) {
        StringBuilder b = new StringBuilder(layer.label).append(": ");
        switch (state) {
            case DONE:
                b.append("Done");
                if (doneBytes > 0) b.append(" · ").append(mb(doneBytes));
                if (detail != null && !detail.isEmpty()) b.append(" · ").append(detail);
                break;
            case FAILED:
                b.append("Failed: ").append(reason == null || reason.isEmpty() ? "unknown reason" : reason);
                break;
            case SKIPPED:
                b.append("Skipped").append(reason == null || reason.isEmpty() ? "" : " (" + reason + ")");
                break;
            case WAITING:
                b.append("Waiting");
                if (reason != null && !reason.isEmpty()) b.append(" · ").append(reason);
                break;
            case PAUSED:
                b.append("Paused");
                if (totalBytes > 0) b.append(" at ").append(String.format(Locale.US, "%.0f%%", percent(doneBytes, totalBytes)));
                if (reason != null && !reason.isEmpty()) b.append(" · ").append(reason);
                break;
            default:
                if (totalBytes > 0) b.append(String.format(Locale.US, "%.0f%%", percent(doneBytes, totalBytes))).append(" · ").append(mb(doneBytes)).append(" of ").append(mb(totalBytes));
                else b.append(mb(doneBytes)).append(" so far");
                String sp = speed(bps);
                if (!sp.isEmpty()) b.append(" · ").append(sp);
                String e = eta(etaSec);
                if (!e.isEmpty()) b.append(" · ").append(e);
                if (detail != null && !detail.isEmpty()) b.append(" · ").append(detail);
        }
        return b.toString();
    }

    /** The share of the whole download done, 0 to 1000, from each layer's weight (its estimated size) and the fraction of it done. */
    public static int overallPermille(double[] weights, double[] fractions) {
        double w = 0, d = 0;
        for (int i = 0; i < weights.length; i++) {
            double x = Math.max(0.5, weights[i]);
            w += x;
            d += x * Math.max(0, Math.min(1, fractions[i]));
        }
        return w <= 0 ? 0 : (int) Math.round(d * 1000 / w);
    }

    // ---------------- why it failed, in plain words ----------------

    public static final String NO_WIFI = "no Wi-Fi", NO_NETWORK = "no internet connection", STORAGE_LOW = "storage low (under 1 GB free)",
            TILE_LIMIT = "MapLibre tile limit";

    /** "server said 403 (refused)". */
    public static String http(int code) {
        String more;
        switch (code) {
            case 400: more = "bad request"; break;
            case 401: more = "needs a login"; break;
            case 403: more = "refused"; break;
            case 404: more = "not found"; break;
            case 408: more = "timed out"; break;
            case 429: more = "too many requests, it is busy"; break;
            case 500: case 502: case 503: case 504: more = "server trouble"; break;
            default: more = code >= 500 ? "server trouble" : code >= 400 ? "request refused" : "unexpected answer";
        }
        return "server said " + code + " (" + more + ")";
    }

    /** From an exception's class name and message (kept as text so this stays pure): unknown host, timeout, no space, a "HTTP 403" in the message. */
    public static String exception(String className, String message) {
        String c = className == null ? "" : className.toLowerCase(Locale.US), m = message == null ? "" : message;
        String lm = m.toLowerCase(Locale.US);
        int code = httpCodeIn(m);
        if (code > 0) return http(code);
        if (c.contains("unknownhost") || lm.contains("unable to resolve host") || lm.contains("no address associated")) return NO_NETWORK;
        if (c.contains("timeout") || lm.contains("timed out")) return "the connection timed out";
        if (lm.contains("no space left") || lm.contains("enospc")) return "storage full";
        if (c.contains("ssl") || lm.contains("handshake")) return "secure connection failed";
        if (c.contains("connect") || lm.contains("connection reset") || lm.contains("connection refused") || lm.contains("broken pipe") || lm.contains("unexpected end of stream"))
            return "the connection dropped";
        return m.isEmpty() ? "the download failed" : (m.length() > 120 ? m.substring(0, 120) : m);
    }

    /** A MapLibre region error: its reason constant name and message. */
    public static String mapLibre(String reason, String message) {
        String r = reason == null ? "" : reason.toUpperCase(Locale.US), m = message == null ? "" : message;
        int code = httpCodeIn(m);
        if (code > 0) return http(code);
        if (m.toLowerCase(Locale.US).contains("tile count limit") || r.contains("LIMIT")) return TILE_LIMIT;
        if (r.contains("NOT_FOUND")) return "server said 404 (not found)";
        if (r.contains("CONNECTION")) return "the connection dropped";
        if (r.contains("SERVER")) return "the map server had trouble" + (m.isEmpty() ? "" : " (" + (m.length() > 80 ? m.substring(0, 80) : m) + ")");
        return m.isEmpty() ? "map download error" : m;
    }

    /** First 3-digit 4xx/5xx number after "HTTP" or "status" in a message, else 0. */
    static int httpCodeIn(String m) {
        if (m == null) return 0;
        String lower = m.toLowerCase(Locale.US);
        for (String key : new String[]{"http status code ", "http ", "status code ", "status ", "server answered ", "answered "}) {
            int i = lower.indexOf(key);
            if (i < 0) continue;
            i += key.length();
            if (i + 3 <= m.length()) {
                try {
                    int c = Integer.parseInt(m.substring(i, i + 3));
                    if (c >= 400 && c < 600) return c;
                } catch (NumberFormatException ignored) { }
            }
        }
        return 0;
    }

    // ---------------- the MAPDL log lines ----------------

    public static String ev(String area, Layer layer, String what, String detail) {
        return (area == null ? "?" : area) + " | " + (layer == null ? "-" : layer.key) + " | " + what + (detail == null || detail.isEmpty() ? "" : " | " + detail);
    }

    // ---------------- which photos an area has offline ----------------

    /** Ground metres per pixel of a 256 px tile at this zoom and latitude. */
    public static double metresPerPixel(int zoom, double lat) {
        return 156543.034 * Math.cos(Math.toRadians(lat)) / (1L << Math.max(0, zoom));
    }

    private static String mpp(int zoom, double lat) {
        double m = metresPerPixel(zoom, lat);
        return m < 1 ? String.format(Locale.US, "about %.0f cm per pixel", m * 100) : String.format(Locale.US, "about %.1f m per pixel", m);
    }

    /**
     * The one line that says how sharp an area's offline photos are: the county 2025 aerials (sharpest), the USGS satellite, or
     * none. A layer counts only when it is Done; one still downloading says so. countyZoom 0 = no county layer.
     */
    public static String imagery(State county, int countyZoom, State sat, int satZoom, double lat) {
        if (county == State.DONE && countyZoom > 0)
            return "Offline photos: county 2025, zoom " + countyZoom + " (" + mpp(countyZoom, lat) + ", the sharpest)";
        String c = county != null && countyZoom > 0 && county != State.DONE
                ? " · county 2025 photos: " + (county == State.FAILED ? "failed" : county == State.SKIPPED ? "skipped" : "not finished") : "";
        if (sat == State.DONE) return "Offline photos: USGS satellite, zoom " + satZoom + " (" + mpp(satZoom, lat) + ")" + (c.isEmpty() ? " · no county photos for this area" : c);
        if (sat != null) return "Offline photos: USGS satellite not finished" + c;
        return "Offline photos: none, map only" + c + " (online, the photos still show)";
    }
}
