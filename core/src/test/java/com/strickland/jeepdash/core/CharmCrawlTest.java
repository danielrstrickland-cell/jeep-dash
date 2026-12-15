package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

public final class CharmCrawlTest {
    private CharmCrawlTest() { }

    static final String V97 = "https://charm.li/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/";
    static final String V98 = "https://charm.li/Jeep/1998/Grand%20Cherokee%204WD%20V8-5.9L%20VIN%20Z/";

    static List<CharmTopics.Topic> topics(String page, String... hrefs) {
        StringBuilder b = new StringBuilder("<html><body>");
        for (String h : hrefs) b.append("<a href=\"").append(h).append("\">").append(java.net.URLDecoder.decode(h.replaceAll(".*/([^/]+)/?$", "$1"), java.nio.charset.StandardCharsets.UTF_8)).append("</a>");
        return CharmTopics.parse(b.append("</body></html>").toString(), page);
    }

    public static void scope() {
        T.ok(CharmCrawl.inScope(V97 + "Repair%20and%20Diagnosis/Engine/Oil/"), "97 repair");
        T.ok(CharmCrawl.inScope(V97 + "Parts%20and%20Labor/Brakes/Pads/"), "97 parts");
        T.ok(!CharmCrawl.inScope(V97 + "Repair%20and%20Diagnosis/"), "the list itself is not a topic");
        T.ok(!CharmCrawl.inScope(V97 + "Specifications/Torque/"), "97 other section");
        T.ok(!CharmCrawl.inScope("https://charm.li/Jeep/1997/"), "breadcrumb");
        T.ok(!CharmCrawl.inScope("https://charm.li/Jeep/1996/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/A/B/"), "other year");
        T.ok(CharmCrawl.inScope(V98 + "Repair%20and%20Diagnosis/Powertrain%20Management/Sensors/Map/"), "98 powertrain");
        T.ok(CharmCrawl.inScope(V98 + "Repair%20and%20Diagnosis/Engine%2C%20Cooling%20and%20Exhaust/Head/"), "98 engine, encoded comma");
        T.ok(CharmCrawl.inScope(V98 + "Repair%20and%20Diagnosis/Sensors%20and%20Switches/Knock/"), "98 sensors");
        T.ok(!CharmCrawl.inScope(V98 + "Repair%20and%20Diagnosis/Brakes%20and%20Traction%20Control/Pads/"), "98 brakes out");
        T.ok(!CharmCrawl.inScope(V98 + "Parts%20and%20Labor/Engine%2C%20Cooling%20and%20Exhaust/X/"), "98 parts not wanted");
        T.ok(CharmCrawl.inScope(V97.replace("/Jeep/", "/Jeep%20Truck/") + "Repair%20and%20Diagnosis/A/B/"), "Jeep Truck spelling");
        T.ok(!CharmCrawl.inScope("http://charm.li/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/A/B/"), "http");
        T.ok(!CharmCrawl.inScope("https://example.com/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/A/B/"), "other host");
    }

    public static void planIsUnique() {
        String rd = V97 + "Repair%20and%20Diagnosis/";
        List<CharmTopics.Topic> t = new ArrayList<>(topics(rd, rd + "A/One/", rd + "A/Two/", rd + "A/One/", V97, "https://charm.li/Jeep/"));
        t.addAll(topics(V98 + "Repair%20and%20Diagnosis/", V98 + "Repair%20and%20Diagnosis/Brakes/X/", V98 + "Repair%20and%20Diagnosis/Powertrain%20Management/Y/"));
        List<String> plan = CharmCrawl.plan(t);
        T.eq(3, plan.size(), "two 97 pages and one 98 page, once each");
        T.ok(plan.contains(rd + "A/One/") && plan.contains(V98 + "Repair%20and%20Diagnosis/Powertrain%20Management/Y/"), "contents");
    }

    public static void addressSafety() {
        T.ok(CharmCrawl.isAllowed("https://charm.li/Jeep/x"), "charm.li");
        T.ok(!CharmCrawl.isAllowed("http://charm.li/Jeep/x"), "http");
        T.ok(!CharmCrawl.isAllowed("https://charm.li.evil.com/x"), "lookalike host");
        T.ok(!CharmCrawl.isAllowed("https://user@charm.li/x"), "login part");
        T.ok(!CharmCrawl.isAllowed("https://charm.li:8443/x"), "port");
        T.ok(!CharmCrawl.isAllowed(null), "null");
        T.eq(CharmCrawl.key(V97 + "A/"), CharmCrawl.key(V97.replace("/Jeep/", "/Jeep%20Truck/") + "A/#frag"), "one key per page");
        T.eq(16, CharmCrawl.key(V97).length(), "short key");
    }

    public static void labels() {
        T.eq("charm.li 97 5.2", CharmCrawl.sourceLabel(V97 + "Repair%20and%20Diagnosis/X/"), "97");
        T.eq("charm.li 98 5.9", CharmCrawl.sourceLabel(V98 + "Repair%20and%20Diagnosis/X/"), "98");
        T.eq("charm.li 97 5.2 · Transmission and Drivetrain › Transfer Case",
                CharmCrawl.fullLabel(V97 + "Repair%20and%20Diagnosis/Transmission%20and%20Drivetrain/Transfer%20Case/"), "full label");
        T.eq("charm.li", CharmCrawl.sourceLabel("https://charm.li/"), "no vehicle");
    }

    public static void localizeRewritesImagesAndStripsScripts() {
        String page = V97 + "Repair%20and%20Diagnosis/A/B/";
        String html = "<html><head><script>alert(1)</script><base href=\"https://evil.example/\"></head>"
                + "<body onload=\"x()\"><p onclick='y()'>Text</p>"
                + "<img src=\"/Jeep/img/a.PNG\" srcset=\"/a2.png 2x\"><img src='https://charm.li/p/b.jpg?v=2'>"
                + "<img src=\"https://tracker.example/pixel.gif\"><img src=\"/Jeep/img/a.PNG\">"
                + "<a href=\"../C/\">c</a><a href='#top'>t</a><a href=\"javascript:go()\">j</a><a href=\"https://other.example/z\">o</a>"
                + "<script src=\"https://charm.li/x.js\"></script></body></html>";
        CharmCrawl.Page p = CharmCrawl.localize(html, page);
        T.ok(!p.html.contains("<script") && !p.html.contains("alert") && !p.html.contains("onload") && !p.html.contains("onclick"), "scripts and handlers gone");
        T.ok(!p.html.contains("evil.example") && !p.html.contains("tracker.example") && !p.html.contains("srcset"), "outside and srcset gone");
        T.eq(2, p.images.size(), "two images once each");
        T.eq("https://charm.li/Jeep/img/a.PNG", p.images.get(0), "first image address");
        T.ok(p.html.contains("src=\"../img/" + CharmCrawl.key(p.images.get(0)) + ".png\""), "png extension kept");
        T.ok(p.html.contains("src=\"../img/" + CharmCrawl.key(p.images.get(1)) + ".jpg\""), "jpg extension kept");
        T.ok(p.html.contains("Text"), "text kept");
        T.ok(p.html.contains("href=\"" + V97 + "Repair%20and%20Diagnosis/A/C/\""), "relative link made absolute");
        T.ok(p.html.contains("href=\"#top\"") && !p.html.contains("javascript:"), "anchor kept, javascript link dropped");
    }

    public static void backoffAndPacing() {
        CharmCrawl.Backoff b = new CharmCrawl.Backoff();
        long[] want = {60_000, 120_000, 240_000, 480_000, 600_000, 600_000};
        for (long w : want) T.eq(w, b.next(), "wait " + w);
        b.reset();
        T.eq(60_000L, b.next(), "reset");
        T.ok(CharmCrawl.shouldBackOff(429) && CharmCrawl.shouldBackOff(503) && !CharmCrawl.shouldBackOff(404) && !CharmCrawl.shouldBackOff(200), "codes");
        T.ok(CharmCrawl.isGone(404) && !CharmCrawl.isGone(500), "gone");
        T.eq(0L, CharmCrawl.waitMs(0, 5000), "first request");
        T.eq(600L, CharmCrawl.waitMs(10_000, 10_400), "one per second");
        T.eq(0L, CharmCrawl.waitMs(10_000, 11_500), "long enough ago");
    }

    static ManualSearch.Hit text(String url, String title, double score) {
        ManualSearch.Hit h = new ManualSearch.Hit();
        h.charm = true; h.ref = url; h.title = title; h.score = score; h.label = CharmCrawl.fullLabel(url); h.snippet = "";
        return h;
    }

    public static void combinedRanking() {
        String rd = V97 + "Repair%20and%20Diagnosis/";
        String tc = rd + "Transmission%20and%20Drivetrain/Transfer%20Case/";
        ManualSearch.Hit body = text(rd + "Brakes/Bleeding/", "Bleeding", 30);
        ManualSearch.Hit titled = text(tc, "Transfer Case", 8);
        ManualSearch.Hit pdf = new ManualSearch.Hit();
        pdf.title = "Section"; pdf.score = 12; pdf.label = "1998 ZJ service manual · p. 21-142"; pdf.page = 142;
        List<CharmTopics.Topic> tops = topics(rd, tc, rd + "Transmission%20and%20Drivetrain/Transfer%20Case%20Fluid/", rd + "Engine/Notes/");
        String q = "transfer case";
        List<CharmTopics.Topic> found = CharmTopics.search(q, tops, 10);
        List<ManualSearch.Hit> out = CombinedSearch.merge(q, new ArrayList<>(Arrays.asList(body, titled, pdf)), found,
                new HashSet<>(Arrays.asList(CharmCrawl.normalize(tc))), 10);
        T.eq(4, out.size(), "three text hits and the one undownloaded topic");
        T.ok(out.get(0).title.equals("Transfer Case") && !out.get(0).topicOnly, "downloaded title match first");
        T.ok(out.get(1).topicOnly && out.get(1).title.startsWith("Transfer Case Fluid"), "undownloaded title match before body-only hits");
        T.ok(out.get(2) == body && out.get(3) == pdf, "then by score");
    }

    public static void combinedDedupes() {
        String rd = V97 + "Repair%20and%20Diagnosis/";
        List<CharmTopics.Topic> a = topics(rd, rd + "X/Fuse/");
        List<CharmTopics.Topic> b = topics(rd, rd.replace("/Jeep/", "/Jeep%20Truck/") + "X/Fuse/");
        List<CharmTopics.Topic> both = new ArrayList<>(a);
        both.addAll(b);
        List<ManualSearch.Hit> out = CombinedSearch.merge("fuse", new ArrayList<>(), both, null, 10);
        T.eq(1, out.size(), "same topic under two addresses once");
        T.eq("charm.li 97 5.2 · X › Fuse", out.get(0).label, "label");
        List<CharmTopics.Topic> other = topics(V98 + "Repair%20and%20Diagnosis/", V98 + "Repair%20and%20Diagnosis/X/Fuse/");
        both.addAll(other);
        T.eq(2, CombinedSearch.merge("fuse", new ArrayList<>(), both, null, 10).size(), "the 98 manual's topic stays separate");
    }

    public static void preLoweredSearch() {
        List<String> pages = Arrays.asList("the transfer case holds 2.0 pints of atf", "nothing here");
        List<String> titles = Arrays.asList("Transfer Case", "Other");
        List<String> refs = Arrays.asList(V97 + "A/B/", V97 + "A/C/");
        ManualSearch.Source s = new ManualSearch.Source("offline", "charm.li", true, pages, refs, titles, true);
        List<ManualSearch.Hit> h = ManualSearch.search("transfer atf", Arrays.asList(s), 5);
        T.eq(1, h.size(), "one page has both words");
        T.eq("Transfer Case", h.get(0).title, "given title");
        T.eq(V97 + "A/B/", h.get(0).ref, "ref");
    }

    static String links(String... hrefs) {
        StringBuilder b = new StringBuilder("<html><body>");
        for (String h : hrefs) b.append("<a href=\"").append(h).append("\">Link ").append(h.hashCode() & 255).append("</a>");
        return b.append("</body></html>").toString();
    }

    public static void subPagesOnlyDescendants() {
        String page = V97 + "Repair%20and%20Diagnosis/Maintenance/Fluids/Engine%20Oil/";
        String html = links(
                page + "Service%20and%20Repair/",                                   // child: kept
                "Specifications/Capacity%20Specifications/",                       // relative child: kept
                page + "Service%20and%20Repair/Drain/Plug/",                       // grandchild: kept
                V97 + "Repair%20and%20Diagnosis/Maintenance/Fluids/",              // parent: dropped
                V97 + "Repair%20and%20Diagnosis/Maintenance/",                     // grandparent: dropped
                V97 + "Repair%20and%20Diagnosis/Maintenance/Fluids/Coolant/",      // sibling: dropped
                V97 + "Repair%20and%20Diagnosis/Maintenance/Fluids/Engine%20Oil%20Extra/",   // look-alike sibling: dropped
                page,                                                              // itself: dropped
                V98 + "Repair%20and%20Diagnosis/Powertrain%20Management/Engine%20Oil/X/",   // other vehicle: dropped
                "https://example.com/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/Maintenance/Fluids/Engine%20Oil/Hack/",   // other site
                "http://other.test/x/",
                "#top", "javascript:void(0)",
                page + "diagram.png",                                              // a file
                page + "Service%20and%20Repair/");                                 // twice
        List<CharmTopics.Topic> r = CharmCrawl.subPages(html, page);
        List<String> urls = new ArrayList<>();
        for (CharmTopics.Topic t : r) urls.add(t.url);
        T.eq(Arrays.asList(page + "Service%20and%20Repair/", page + "Specifications/Capacity%20Specifications/",
                page + "Service%20and%20Repair/Drain/Plug/"), urls, "children and grandchildren only, each once");
    }

    public static void subPagesJeepTruckAndScope() {
        String page = V97 + "Repair%20and%20Diagnosis/Maintenance/Fluids/Engine%20Oil/";
        String truck = "https://charm.li/Jeep%20Truck/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/Maintenance/Fluids/Engine%20Oil/Service%20and%20Repair/";
        List<CharmTopics.Topic> r = CharmCrawl.subPages(links(truck), page);
        T.eq(1, r.size(), "Jeep Truck link kept");
        T.eq(page + "Service%20and%20Repair/", r.get(0).url, "canonicalized to /Jeep/");
        T.eq(1, CharmCrawl.subPages(links(page + "A/"), page.replace("/Jeep/", "/Jeep%20Truck/")).size(), "a Jeep Truck page address too");
        String p98 = V98 + "Repair%20and%20Diagnosis/Powertrain%20Management/Sensors/";
        T.eq(1, CharmCrawl.subPages(links(p98 + "Map/"), p98).size(), "98 allowed chapter");
        String b98 = V98 + "Repair%20and%20Diagnosis/Brakes%20and%20Traction%20Control/Pads/";
        T.eq(0, CharmCrawl.subPages(links(b98 + "Fit/"), b98).size(), "98 chapter not wanted");
        T.eq(0, CharmCrawl.subPages(null, page).size(), "no html");
        T.ok(CharmCrawl.isBelow(page, page + "x/"), "below");
        T.ok(!CharmCrawl.isBelow(page, page), "not itself");
        T.ok(!CharmCrawl.isBelow(page, V97), "not above");
    }
}
