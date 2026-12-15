package com.strickland.jeepdash.core;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which charm.li pages the offline copy holds, and the rules for fetching them politely. Pure logic (no network, no
 * files): the scope, address safety, page rewriting for local viewing, labels, and the back-off timing.
 */
public final class CharmCrawl {
    private CharmCrawl() { }

    public static final String USER_AGENT = "JeepDash/1.0 (personal offline copy)";
    /** Overall pacing: request starts are at least this far apart across all workers (2 a second at most). */
    public static final long MIN_GAP_MS = 500;
    public static final int MAX_IN_FLIGHT = 2;
    public static final long MIN_FREE_BYTES = 1_000_000_000L;

    static final String VEHICLE_97 = "Grand Cherokee 4WD V8-5.2L VIN Y";
    static final String VEHICLE_98 = "Grand Cherokee 4WD V8-5.9L VIN Z";
    public static final String LIST_RD97 = "https://charm.li/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/";
    public static final String LIST_PL97 = "https://charm.li/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Parts%20and%20Labor/";
    public static final String LIST_RD98 = "https://charm.li/Jeep/1998/Grand%20Cherokee%204WD%20V8-5.9L%20VIN%20Z/Repair%20and%20Diagnosis/";
    public static final List<String> LISTS = Arrays.asList(LIST_RD97, LIST_PL97, LIST_RD98);

    /** The 1998 5.9's folders that matter for the swapped engine and computer. */
    static final Set<String> KEEP_98 = new HashSet<>(Arrays.asList(
            "Engine, Cooling and Exhaust", "Powertrain Management", "Sensors and Switches"));

    private static final Pattern IMG = Pattern.compile("<img\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANCHOR = Pattern.compile("<a\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HREF = Pattern.compile("(\\shref\\s*=\\s*)([\"'])(.*?)\\2", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SRC = Pattern.compile("(\\ssrc\\s*=\\s*)([\"'])(.*?)\\2", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    // ---------------- addresses ----------------

    private static List<String> segments(String url) {
        List<String> out = new ArrayList<>();
        try {
            String p = URI.create(url).getRawPath();
            if (p == null) return out;
            for (String s : p.split("/")) {
                if (s.isEmpty()) continue;
                try { out.add(URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8)); } catch (RuntimeException e) { out.add(s); }
            }
        } catch (RuntimeException e) { /* none */ }
        return out;
    }

    /** True for https://charm.li/... only (no other host, port or login part). */
    public static boolean isAllowed(String url) {
        if (url == null) return false;
        try {
            URI u = URI.create(url);
            return "https".equalsIgnoreCase(u.getScheme()) && CharmTopics.HOST.equalsIgnoreCase(u.getHost())
                    && u.getPort() == -1 && u.getRawUserInfo() == null && u.getRawPath() != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** One spelling of an address: https, host and path only (no fragment), /Jeep/ rather than /Jeep Truck/. */
    public static String normalize(String url) {
        if (url == null) return null;
        try {
            URI u = URI.create(url.trim().replace(" ", "%20"));
            if (u.getHost() == null || u.getRawPath() == null) return url;
            String q = u.getRawQuery() == null ? "" : "?" + u.getRawQuery();
            return CharmTopics.canonical("https://" + u.getHost().toLowerCase(Locale.ROOT) + u.getRawPath() + q);
        } catch (RuntimeException e) {
            return url;
        }
    }

    /** A short stable name for a stored file: 16 hex digits of the address's SHA-256. */
    public static String key(String url) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(normalize(url).getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 8; i++) b.append(String.format("%02x", d[i] & 0xff));
            return b.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------------- scope ----------------

    /** True when the topic address is one the offline copy should hold. */
    public static boolean inScope(String url) {
        if (!isAllowed(url)) return false;
        List<String> s = segments(normalize(url));
        if (s.size() < 5 || !s.get(0).equals("Jeep")) return false;
        String year = s.get(1), vehicle = s.get(2), section = s.get(3);
        if (year.equals("1997") && vehicle.equals(VEHICLE_97)) return section.equals("Repair and Diagnosis") || section.equals("Parts and Labor");
        if (year.equals("1998") && vehicle.equals(VEHICLE_98)) return section.equals("Repair and Diagnosis") && KEEP_98.contains(s.get(4));
        return false;
    }

    /** The pages to download: every in-scope topic once, in the order given (97 first when the lists are loaded in order). */
    public static List<String> plan(List<CharmTopics.Topic> topics) {
        Set<String> out = new LinkedHashSet<>();
        for (CharmTopics.Topic t : topics) {
            String u = normalize(t.url);
            if (inScope(u)) out.add(u);
        }
        return new ArrayList<>(out);
    }

    // ---------------- priority order ----------------

    public static final int BANDS = 7;
    private static final String[] BAND_NAMES = {"Engine, cooling and exhaust", "Powertrain management", "Sensors and switches",
            "Transmission and drivetrain", "Maintenance and specifications", "Everything else", "Diagrams and parts and labor"};
    /** Folders inside a chapter that go first, in order (the rest of the chapter follows). */
    private static final String[][] FIRST_IN_CHAPTER = {
            {"Engine"},
            {"Fuel Delivery and Air Induction", "Ignition System", "Computers and Control Systems"},
            {},
            {"Automatic Transmission/Transaxle", "Transfer Case"},
            {"Maintenance", "Specifications"},
            {},
            {}};

    public static String bandName(int band) { return band < 0 || band >= BAND_NAMES.length ? "" : BAND_NAMES[band]; }

    /** 0 to 6: the priority band of a page (see the order in the download: engine first, diagrams and parts and labor last). */
    public static int band(String url) {
        List<String> s = segments(normalize(url));
        if (s.size() < 4) return 5;
        if (s.get(3).equals("Parts and Labor")) return 6;
        for (int i = 4; i < s.size(); i++) if (s.get(i).equals("Diagrams")) return 6;
        String chapter = s.size() > 4 ? s.get(4) : "";
        switch (chapter) {
            case "Engine, Cooling and Exhaust": return 0;
            case "Powertrain Management": return 1;
            case "Sensors and Switches": return 2;
            case "Transmission and Drivetrain": return 3;
            case "Maintenance": case "Specifications": return 4;
            default: return 5;
        }
    }

    /** 0 for the folder inside the chapter that goes first, 1 for the next, and so on; after them the rest of the chapter. */
    private static int sub(String url, int band) {
        List<String> s = segments(normalize(url));
        String[] first = FIRST_IN_CHAPTER[band];
        if (band == 4) return s.size() > 4 && s.get(4).equals("Specifications") ? 1 : 0;
        if (band == 6) return s.size() > 3 && s.get(3).equals("Parts and Labor") ? 1 : 0;
        String folder = s.size() > 5 ? s.get(5) : "";
        for (int i = 0; i < first.length; i++) if (first[i].equals(folder)) return i;
        return first.length;
    }

    /** 0 for the 1998 5.9 and 1 for the 97 5.2 in the engine and computer chapters (his engine and PCM are the 98 5.9's); 0 elsewhere. */
    private static int yearRank(String url, int band) {
        if (band > 2) return 0;
        List<String> s = segments(normalize(url));
        return s.size() > 1 && s.get(1).equals("1998") ? 0 : 1;
    }

    /** Sort key: band, then folder inside the chapter, then the vehicle; smaller goes first. */
    public static int rank(String url) {
        int b = band(url);
        return (b * 100 + Math.min(sub(url, b), 9)) * 10 + yearRank(url, b);
    }

    /** "Engine and fuel ready · now Transmission and drivetrain" from the band being worked on; "" when nothing is left. */
    public static String bandStatus(int current) {
        if (current < 0 || current >= BANDS) return "";
        String n = BAND_NAMES[current];
        String low = n.substring(0, 1).toLowerCase(Locale.ROOT) + n.substring(1);
        return current >= 2 ? "Engine and fuel ready \u00b7 now " + low : "Now " + low;
    }

    /**
     * The download queue in priority order, safe to share between workers. Pages sort by {@link #rank}; inside one rank they
     * keep the order they were added, except a sub-page found inside a page, which takes its parent's rank and goes to the
     * front of it. take() blocks until a page is ready; it returns null when nothing is left and no page is still being
     * fetched (a page being fetched may yet find sub-pages), or after close().
     */
    public static final class Queue {
        private static final class Item {
            final String url; final int rank; final long seq; boolean done;
            Item(String url, int rank, long seq) { this.url = url; this.rank = rank; this.seq = seq; }
        }
        private static final Comparator<Item> ORDER = (a, b) -> a.rank != b.rank ? Integer.compare(a.rank, b.rank) : Long.compare(a.seq, b.seq);
        private final Map<String, Item> all = new HashMap<>();
        private final TreeSet<Item> pending = new TreeSet<>(ORDER);
        private long back, front;
        private int active;
        private boolean closed;

        /** Adds a page at the back of its rank; false when already known. */
        public synchronized boolean add(String url) {
            String u = normalize(url);
            if (all.containsKey(u)) return false;
            Item it = new Item(u, rank(u), back++);
            all.put(u, it);
            pending.add(it);
            notifyAll();
            return true;
        }

        /** Adds a sub-page at the front of its parent's rank; false when already known. */
        public synchronized boolean addChild(String url, String parentUrl) {
            String u = normalize(url);
            if (all.containsKey(u)) return false;
            Item p = all.get(normalize(parentUrl));
            Item it = new Item(u, p != null ? p.rank : rank(u), --front);
            all.put(u, it);
            pending.add(it);
            notifyAll();
            return true;
        }

        /** Notes a page finished earlier (known, not queued). */
        public synchronized void addDone(String url) {
            String u = normalize(url);
            Item it = all.get(u);
            if (it == null) { it = new Item(u, rank(u), back++); all.put(u, it); }
            it.done = true;
            pending.remove(it);
        }

        public synchronized String take() throws InterruptedException {
            while (!closed) {
                Item it = pending.pollFirst();
                if (it != null) { active++; return it.url; }
                if (active == 0) return null;
                wait(1000);
            }
            return null;
        }

        /** The page taken has been handled (sub-pages already added). */
        public synchronized void finish(String url) {
            Item it = all.get(normalize(url));
            if (it != null) it.done = true;
            if (active > 0) active--;
            notifyAll();
        }

        public synchronized void close() { closed = true; notifyAll(); }
        public synchronized int known() { return all.size(); }
        public synchronized int pending() { return pending.size() + active; }
        public synchronized int doneCount() { int n = 0; for (Item it : all.values()) if (it.done) n++; return n; }

        /** The band of the next page to fetch, or of one being fetched when none wait; -1 when nothing is left. */
        public synchronized int currentBand() { return pending.isEmpty() ? -1 : pending.first().rank / 1000; }

        /** Every known page, finished or not, in priority order (what plan.txt keeps; reloading it with add() restores the order). */
        public synchronized List<String> snapshot() {
            List<Item> l = new ArrayList<>(all.values());
            l.sort(ORDER);
            List<String> out = new ArrayList<>(l.size());
            for (Item it : l) out.add(it.url);
            return out;
        }
    }

    // ---------------- sub-pages ----------------

    /** True when the address's folders start with all of the parent's folders and add at least one more. */
    public static boolean isBelow(String parentUrl, String url) {
        List<String> p = segments(normalize(parentUrl)), c = segments(normalize(url));
        if (c.size() <= p.size()) return false;
        for (int i = 0; i < p.size(); i++) if (!p.get(i).equals(c.get(i))) return false;
        return true;
    }

    /**
     * The links of a downloaded page that lead to sub-pages worth fetching: on charm.li, in scope (same vehicle, and for
     * 1998 only the wanted chapters), and strictly below the page's own address. Parents, siblings, other vehicles,
     * other sites and files are left out. Addresses are normalized (/Jeep Truck/ becomes /Jeep/), each once.
     */
    public static List<CharmTopics.Topic> subPages(String html, String pageUrl) {
        List<CharmTopics.Topic> out = new ArrayList<>();
        if (html == null || pageUrl == null) return out;
        String page = normalize(pageUrl);
        Set<String> seen = new HashSet<>();
        for (CharmTopics.Topic t : CharmTopics.parse(html, page)) {
            String u = normalize(t.url);
            if (!inScope(u) || !isBelow(page, u) || !seen.add(u)) continue;
            List<String> s = segments(u);
            if (s.get(s.size() - 1).toLowerCase(Locale.ROOT).matches(".*\\.(jpe?g|png|gif|svg|webp|bmp|pdf|zip|css|js)")) continue;
            out.add(CharmTopics.Topic.of(t.title, u));
        }
        return out;
    }

    // ---------------- labels ----------------

    /** "charm.li 97 5.2" from the year and engine folders; "charm.li" when the address is not a vehicle page. */
    public static String sourceLabel(String url) {
        List<String> s = segments(url);
        if (s.size() < 3 || !s.get(0).equals("Jeep") || !s.get(1).matches("\\d{4}")) return "charm.li";
        Matcher m = Pattern.compile("(\\d\\.\\d)L").matcher(s.get(2));
        String yy = s.get(1).substring(2);
        return "charm.li " + yy + (m.find() ? " " + m.group(1) : " " + s.get(2));
    }

    /** "charm.li 97 5.2 · Transmission and Drivetrain › Transfer Case". */
    public static String fullLabel(String url) {
        String path;
        try { path = CharmTopics.pathOf(URI.create(url).getRawPath()); } catch (RuntimeException e) { path = ""; }
        return path.isEmpty() ? sourceLabel(url) : sourceLabel(url) + " \u00b7 " + path;
    }

    // ---------------- page rewriting ----------------

    public static final class Page {
        public final String html;
        public final List<String> images;       // normalized addresses of the images to fetch, each once
        Page(String html, List<String> images) { this.html = html; this.images = images; }
    }

    /** The file extension kept for an image (jpg, png, gif, svg, webp), "img" when unknown. */
    public static String imageExt(String url) {
        String p = url.toLowerCase(Locale.ROOT);
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        int dot = p.lastIndexOf('.');
        String e = dot >= 0 ? p.substring(dot + 1) : "";
        return e.matches("jpg|jpeg|png|gif|svg|webp|bmp") ? e : "img";
    }

    public static String imageFile(String imageUrl) { return key(imageUrl) + "." + imageExt(imageUrl); }

    /**
     * Makes a fetched page safe and local: scripts, event handlers and base tags removed; every charm.li image's src
     * pointed at ../img/(hash).(ext); images from anywhere else dropped. Page and image files sit side by side in
     * sibling folders (pages/ and img/).
     */
    public static Page localize(String html, String pageUrl) {
        String h = html == null ? "" : html;
        h = h.replaceAll("(?is)<script\\b.*?</script\\s*>", "");
        h = h.replaceAll("(?is)<base\\b[^>]*>", "");
        h = h.replaceAll("(?is)\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*')", "");
        URI base;
        try { base = URI.create(pageUrl); } catch (RuntimeException e) { base = null; }
        Set<String> imgs = new LinkedHashSet<>();
        StringBuilder out = new StringBuilder();
        Matcher m = IMG.matcher(h);
        int at = 0;
        while (m.find()) {
            out.append(h, at, m.start());
            at = m.end();
            String tag = m.group().replaceAll("(?is)\\s(srcset|data-src|data-srcset)\\s*=\\s*(\"[^\"]*\"|'[^']*')", "");
            Matcher s = SRC.matcher(tag);
            if (s.find()) {
                String abs = null;
                try { abs = base == null ? null : normalize(base.resolve(s.group(3).trim().replace(" ", "%20")).toString()); } catch (RuntimeException e) { /* dropped */ }
                if (abs != null && isAllowed(abs)) {
                    imgs.add(abs);
                    tag = tag.substring(0, s.start()) + s.group(1) + "\"../img/" + imageFile(abs) + "\"" + tag.substring(s.end());
                } else {
                    tag = tag.substring(0, s.start()) + tag.substring(s.end());
                }
            }
            out.append(tag);
        }
        out.append(h.substring(at));
        // links become absolute addresses so a local copy can find the local page they lead to
        String body = out.toString();
        Matcher a = ANCHOR.matcher(body);
        StringBuilder done = new StringBuilder();
        int from = 0;
        while (a.find()) {
            done.append(body, from, a.start());
            from = a.end();
            String tag = a.group();
            Matcher hr = HREF.matcher(tag);
            if (hr.find()) {
                String v = hr.group(3).trim();
                String repl = null;
                if (v.startsWith("#")) repl = v;
                else if (base != null && !v.toLowerCase(Locale.ROOT).startsWith("javascript:") && !v.toLowerCase(Locale.ROOT).startsWith("data:")) {
                    try {
                        URI r = base.resolve(v.replace(" ", "%20"));
                        String frag = r.getRawFragment() == null ? "" : "#" + r.getRawFragment();
                        repl = (isAllowed(r.toString()) ? normalize(r.toString()) : r.toString()) + frag;
                    } catch (RuntimeException e) { /* dropped */ }
                }
                tag = tag.substring(0, hr.start()) + hr.group(1) + "\"" + (repl == null ? "#" : repl.replace("\"", "%22")) + "\"" + tag.substring(hr.end());
            }
            done.append(tag);
        }
        done.append(body.substring(from));
        return new Page(done.toString(), new ArrayList<>(imgs));
    }

    // ---------------- pacing and back-off ----------------

    /** How long to wait before the next request so starts are at least MIN_GAP_MS apart. */
    public static long waitMs(long lastStartMs, long nowMs) {
        if (lastStartMs <= 0) return 0;
        long gone = nowMs - lastStartMs;
        return gone < 0 ? MIN_GAP_MS : Math.max(0, MIN_GAP_MS - gone);
    }

    /** True for answers that mean "slow down and retry": 429 and any 5xx. */
    public static boolean shouldBackOff(int code) { return code == 429 || (code >= 500 && code <= 599); }

    /** True for answers that mean this page is simply not there (skip it, keep going). */
    public static boolean isGone(int code) { return code == 404 || code == 410 || code == 403 || code == 400; }

    /** Waits after 429/5xx: 60 s, then doubling up to 10 minutes; a success starts over. */
    public static final class Backoff {
        private long next = 60_000;
        public long next() { long w = next; next = Math.min(600_000, next * 2); return w; }
        public void reset() { next = 60_000; }
    }
}
