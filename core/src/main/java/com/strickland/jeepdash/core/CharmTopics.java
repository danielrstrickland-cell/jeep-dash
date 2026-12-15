package com.strickland.jeepdash.core;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The topic list of one charm.li page (the owner taps "Get topic list" once): every link on it, as a title and a
 * path such as "Transmission and Drivetrain › Automatic Transmission". Nothing from the site is kept in the repo.
 */
public final class CharmTopics {
    private CharmTopics() { }

    public static final String HOST = "charm.li";
    public static final String LIST_URL =
            "https://charm.li/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/";
    public static final String USER_AGENT = "JeepDash/1.0";
    private static final Pattern LINK = Pattern.compile("<a\\s[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    public static final class Topic {
        public final String title, path, url;
        Topic(String title, String path, String url) { this.title = title; this.path = path; this.url = url; }
        /** A topic from a title and an address (for pages found by the offline download). */
        public static Topic of(String title, String url) { return new Topic(title, pathOf(URI.create(url).getRawPath()), url); }
    }

    public static String text(String html) {
        return html.replaceAll("<[^>]*>", "").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replaceAll("\\s+", " ").trim();
    }

    /** The links of the page that lead to topics (same host, a /Jeep... path, not the page itself). */
    public static List<Topic> parse(String html, String pageUrl) {
        Map<String, Topic> out = new LinkedHashMap<>();
        if (html == null) return new ArrayList<>();
        URI base;
        try { base = new URI(pageUrl); } catch (Exception e) { return new ArrayList<>(); }
        Matcher m = LINK.matcher(html);
        while (m.find()) {
            String href = m.group(1).trim().replace(" ", "%20");
            String title = text(m.group(2));
            if (title.isEmpty() || href.startsWith("#") || href.startsWith("mailto:") || href.startsWith("javascript:")) continue;
            URI u;
            try { u = base.resolve(href); } catch (Exception e) { continue; }
            if (u.getHost() == null || !u.getHost().equalsIgnoreCase(HOST) || u.getRawPath() == null) continue;
            String path = u.getRawPath();
            if (!path.startsWith("/Jeep")) continue;
            String url = canonical("https://" + HOST + path);
            if (url.equals(pageUrl) || url.equals(base.resolve("./").toString())) continue;
            if (!out.containsKey(url)) out.put(url, new Topic(title, pathOf(path), url));
        }
        return new ArrayList<>(out.values());
    }

    /** "Transmission and Drivetrain › Automatic Transmission": the URL's folders after "Repair and Diagnosis", decoded. */
    public static String pathOf(String rawPath) {
        String[] segs = rawPath.split("/");
        List<String> keep = new ArrayList<>();
        boolean after = false;
        for (String s : segs) {
            if (s.isEmpty()) continue;
            String d;
            try { d = URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8); } catch (RuntimeException e) { d = s; }
            if (after) keep.add(d);
            else if (d.equals("Repair and Diagnosis") || d.equals("Parts and Labor")) after = true;
        }
        if (keep.isEmpty()) for (String s : segs) if (!s.isEmpty()) keep.add(URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8));
        return String.join(" \u203a ", keep);
    }

    /** Topics whose title or path holds every word, best (title matches, shorter path) first. */
    public static List<Topic> search(String query, List<Topic> topics, int max) {
        List<String> ws = ManualSearch.words(query);
        List<Topic> out = new ArrayList<>();
        if (ws.isEmpty()) return out;
        List<double[]> scored = new ArrayList<>();
        for (int i = 0; i < topics.size(); i++) {
            Topic t = topics.get(i);
            String hay = (t.title + " " + t.path).toLowerCase(Locale.ROOT), ti = t.title.toLowerCase(Locale.ROOT);
            double s = 0;
            boolean all = true;
            for (String w : ws) {
                if (!hay.contains(w)) { all = false; break; }
                s += ti.contains(w) ? 3 : 1;
            }
            if (all) scored.add(new double[]{i, s - t.path.length() / 1000.0});
        }
        scored.sort((a, b) -> Double.compare(b[1], a[1]));
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (double[] d : scored) {
            Topic t = topics.get((int) d[0]);
            if (!seen.add(t.title + "\u0000" + t.path)) continue;   // the same topic listed under two addresses
            out.add(t);
            if (out.size() >= max) break;
        }
        return out;
    }

    public static String encode(List<Topic> ts) {
        StringBuilder b = new StringBuilder();
        for (Topic t : ts) b.append(t.title.replace('\t', ' ').replace('\n', ' ')).append('\t').append(t.url).append('\n');
        return b.toString();
    }

    public static List<Topic> decode(String s) {
        List<Topic> out = new ArrayList<>();
        if (s == null) return out;
        for (String line : s.split("\n")) {
            String[] f = line.split("\t");
            if (f.length == 2 && f[1].startsWith("https://" + HOST + "/")) out.add(new Topic(f[0], pathOf(URI.create(f[1]).getRawPath()), f[1]));
        }
        return out;
    }

    /** A saved web page as the owner imports it: the address it was saved from (may be null) and its HTML. */
    public static final class SavedPage {
        public final String location, html;
        SavedPage(String location, String html) { this.location = location; this.html = html; }
    }

    /**
     * Reads a page saved by a browser: an .mhtml file (Chrome's "Save page as", multipart/related; the HTML part may be
     * binary or quoted-printable) or a plain .html file. Returns null when it holds no HTML.
     */
    public static SavedPage readSaved(String raw) {
        if (raw == null) return null;
        String head = raw.length() > 4000 ? raw.substring(0, 4000) : raw;
        if (!head.contains("multipart/related")) {
            if (!head.toLowerCase(Locale.ROOT).contains("<html")) return null;
            return new SavedPage(canonical(metaUrl(raw)), raw);
        }
        Matcher b = Pattern.compile("boundary=\"([^\"]+)\"").matcher(head);
        if (!b.find()) return null;
        String loc = header(head, "Snapshot-Content-Location");
        for (String part : raw.split(Pattern.quote("--" + b.group(1)))) {
            int split = part.indexOf("\r\n\r\n"), skip = 4;
            int split2 = part.indexOf("\n\n");
            if (split < 0 || (split2 >= 0 && split2 < split)) { split = split2; skip = 2; }
            if (split < 0) continue;
            String hdr = part.substring(0, split), body = part.substring(split + skip);
            String type = header(hdr, "Content-Type");
            if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("text/html")) continue;
            String enc = header(hdr, "Content-Transfer-Encoding");
            if (enc != null && enc.equalsIgnoreCase("quoted-printable")) body = quotedPrintable(body);
            if (loc == null) loc = header(hdr, "Content-Location");
            return new SavedPage(canonical(loc), body);
        }
        return null;
    }

    static String header(String block, String name) {
        Matcher m = Pattern.compile("(?im)^" + Pattern.quote(name) + ":\\s*(\\S+)").matcher(block);
        return m.find() ? m.group(1).trim() : null;
    }

    static String metaUrl(String html) {
        Matcher m = Pattern.compile("(?i)<link[^>]+rel=[\"']canonical[\"'][^>]+href=[\"']([^\"']+)").matcher(html);
        if (m.find()) return m.group(1);
        m = Pattern.compile("(?i)saved from url=\\(\\d+\\)(\\S+)").matcher(html);
        return m.find() ? m.group(1).replace("-->", "").trim() : null;
    }

    /** charm.li serves the same pages under /Jeep%20Truck/ and /Jeep/; keep one spelling. */
    public static String canonical(String url) {
        return url == null ? null : url.replace("://charm.li/Jeep%20Truck/", "://charm.li/Jeep/");
    }

    static String quotedPrintable(String s) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        String t = s.replace("=\r\n", "").replace("=\n", "");
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '=' && i + 2 < t.length()) {
                try { out.write(Integer.parseInt(t.substring(i + 1, i + 3), 16)); i += 2; continue; }
                catch (NumberFormatException e) { /* keep the '=' */ }
            }
            byte[] bs = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            out.write(bs, 0, bs.length);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Plain text of a page body, for search. */
    public static String pageText(String html) {
        String h = html.replaceAll("(?is)<(script|style|head)[^>]*>.*?</\\1>", " ");
        return text(h.replaceAll("(?i)<(br|/p|/li|/div|/h\\d|/tr)[^>]*>", "\n"));
    }

    /** Old and new topics together, each address once (old first). */
    public static List<Topic> merge(List<Topic> old, List<Topic> add) {
        Map<String, Topic> m = new LinkedHashMap<>();
        for (Topic t : old) m.put(canonical(t.url), t);
        for (Topic t : add) m.putIfAbsent(canonical(t.url), t);
        return new ArrayList<>(m.values());
    }

    public static boolean isCharm(String url) {
        try { return HOST.equalsIgnoreCase(URI.create(url).getHost()); } catch (RuntimeException e) { return false; }
    }
}
