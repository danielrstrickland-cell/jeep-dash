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
            "https://charm.li/Jeep%20Truck/1998/Grand%20Cherokee%204WD%20V8-5.9L%20VIN%20Z/Repair%20and%20Diagnosis/";
    public static final String USER_AGENT = "JeepDash/1.0";
    private static final Pattern LINK = Pattern.compile("<a\\s[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    public static final class Topic {
        public final String title, path, url;
        Topic(String title, String path, String url) { this.title = title; this.path = path; this.url = url; }
    }

    static String text(String html) {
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
            String url = "https://" + HOST + path;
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
            else if (d.equals("Repair and Diagnosis")) after = true;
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
        for (double[] d : scored) { out.add(topics.get((int) d[0])); if (out.size() >= max) break; }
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

    public static boolean isCharm(String url) {
        try { return HOST.equalsIgnoreCase(URI.create(url).getHost()); } catch (RuntimeException e) { return false; }
    }
}
