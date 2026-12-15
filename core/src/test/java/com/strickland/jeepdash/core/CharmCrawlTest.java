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
        T.eq(100L, CharmCrawl.waitMs(10_000, 10_400), "two a second at most");
        T.eq(0L, CharmCrawl.waitMs(10_000, 10_500), "long enough ago");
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

    static final String R97 = V97 + "Repair%20and%20Diagnosis/";
    static final String R98 = V98 + "Repair%20and%20Diagnosis/";

    public static void bands() {
        T.eq(0, CharmCrawl.band(R98 + "Engine%2C%20Cooling%20and%20Exhaust/Engine/Oil/"), "engine");
        T.eq(1, CharmCrawl.band(R98 + "Powertrain%20Management/Ignition%20System/Coil/"), "powertrain");
        T.eq(2, CharmCrawl.band(R97 + "Sensors%20and%20Switches/Sensors%20and%20Switches%20-%20Powertrain%20Management/X/"), "sensors chapter");
        T.eq(3, CharmCrawl.band(R97 + "Transmission%20and%20Drivetrain/Transfer%20Case/Fluid/"), "transmission");
        T.eq(4, CharmCrawl.band(R97 + "Specifications/Capacity%20Specifications/X/"), "specifications");
        T.eq(4, CharmCrawl.band(R97 + "Maintenance/Fluids/X/"), "maintenance");
        T.eq(5, CharmCrawl.band(R97 + "Brakes%20and%20Traction%20Control/Pads/X/"), "everything else");
        T.eq(6, CharmCrawl.band(R97 + "Diagrams/Electrical%20Diagrams/X/"), "wiring diagrams");
        T.eq(6, CharmCrawl.band(R97 + "Cruise%20Control/Diagrams/X/"), "diagrams inside a chapter");
        T.eq(6, CharmCrawl.band(R97 + "Powertrain%20Management/Diagrams/X/"), "diagrams inside powertrain");
        T.eq(6, CharmCrawl.band(V97 + "Parts%20and%20Labor/Engine%2C%20Cooling%20and%20Exhaust/Engine/X/"), "parts and labor last");
        T.eq(0, CharmCrawl.band(R97.replace("/Jeep/", "/Jeep%20Truck/") + "Engine%2C%20Cooling%20and%20Exhaust/Engine/X/"), "Jeep Truck spelling");
        T.eq("Engine and fuel ready \u00b7 now transmission and drivetrain", CharmCrawl.bandStatus(3), "status text");
        T.eq("Now engine, cooling and exhaust", CharmCrawl.bandStatus(0), "first band text");
        T.eq("", CharmCrawl.bandStatus(-1), "nothing left");
    }

    static List<String> drain(CharmCrawl.Queue q) throws InterruptedException {
        List<String> out = new ArrayList<>();
        for (String u = q.take(); u != null; u = q.take()) { out.add(u); q.finish(u); }
        return out;
    }

    public static void priorityOrder() throws InterruptedException {
        String eng = "Engine%2C%20Cooling%20and%20Exhaust/", pt = "Powertrain%20Management/";
        String[] urls = {
                V97 + "Parts%20and%20Labor/Brakes/Pads/",
                R97 + "Diagrams/Electrical%20Diagrams/W1/",
                R97 + "Brakes%20and%20Traction%20Control/Pads/",
                R97 + "Specifications/Capacity%20Specifications/Oil/",
                R97 + "Transmission%20and%20Drivetrain/Transfer%20Case/TC1/",
                R97 + "Transmission%20and%20Drivetrain/Differential%20Assembly/D1/",
                R97 + "Transmission%20and%20Drivetrain/Automatic%20Transmission%2FTransaxle/AT1/",
                R97 + "Sensors%20and%20Switches/Sensors%20and%20Switches%20-%20Engine/S1/",
                R97 + pt + "Computers%20and%20Control%20Systems/PCM97/",
                R98 + pt + "Computers%20and%20Control%20Systems/PCM98/",
                R98 + pt + "Ignition%20System/IGN98/",
                R98 + pt + "Fuel%20Delivery%20and%20Air%20Induction/FUEL98/",
                R97 + pt + "Fuel%20Delivery%20and%20Air%20Induction/FUEL97/",
                R98 + pt + "Emission%20Control%20Systems/EMI98/",
                R97 + eng + "Cooling%20System/COOL97/",
                R97 + eng + "Engine/ENG97/",
                R98 + eng + "Cooling%20System/COOL98/",
                R98 + eng + "Engine/ENG98/",
        };
        CharmCrawl.Queue q = new CharmCrawl.Queue();
        for (String u : urls) T.ok(q.add(u), "added");
        T.ok(!q.add(urls[0]), "once");
        List<String> got = drain(q);
        String[] want = {"ENG98", "ENG97", "COOL98", "COOL97", "FUEL98", "FUEL97", "IGN98", "PCM98", "PCM97", "EMI98", "S1",
                "AT1", "TC1", "D1", "Oil", "Pads", "W1", "Pads"};
        T.eq(want.length, got.size(), "all pages");
        for (int i = 0; i < want.length; i++) {
            String g = got.get(i);
            String last = g.replaceAll(".*/([^/]+)/$", "$1");
            T.ok(last.equals(want[i]), "position " + i + " wants " + want[i] + " got " + last);
        }
        T.ok(got.get(16).contains("Diagrams") && got.get(17).contains("Parts%20and%20Labor"), "diagrams then parts and labor");
    }

    public static void subPagesGoToFrontOfParentsBand() throws InterruptedException {
        String eng = R98 + "Engine%2C%20Cooling%20and%20Exhaust/Engine/";
        CharmCrawl.Queue q = new CharmCrawl.Queue();
        q.add(eng + "A/");
        q.add(eng + "B/");
        q.add(R98 + "Powertrain%20Management/Ignition%20System/C/");
        q.add(R97 + "Brakes%20and%20Traction%20Control/Z/");
        String first = q.take();
        T.eq(eng + "A/", first, "A first");
        T.ok(q.addChild(eng + "A/Proc1/", first) && q.addChild(eng + "A/Proc2/", first), "children added");
        T.ok(!q.addChild(eng + "A/Proc1/", first), "child once");
        q.finish(first);
        List<String> rest = drain(q);
        T.eq(eng + "A/Proc2/", rest.get(0), "newest child at the very front");
        T.eq(eng + "A/Proc1/", rest.get(1), "then the earlier child");
        T.eq(eng + "B/", rest.get(2), "then the band's other pages");
        T.ok(rest.get(3).contains("Ignition") && rest.get(4).contains("Brakes"), "later bands after");
        // a child of a late-band page stays in its own band
        CharmCrawl.Queue q2 = new CharmCrawl.Queue();
        q2.add(R97 + "Brakes%20and%20Traction%20Control/Z/");
        q2.add(R97 + "Transmission%20and%20Drivetrain/Transfer%20Case/T/");
        String z = q2.take();
        T.ok(z.contains("Transfer"), "transfer case first");
        q2.addChild(R97 + "Transmission%20and%20Drivetrain/Transfer%20Case/T/Fluid/", z);
        q2.finish(z);
        List<String> r2 = drain(q2);
        T.ok(r2.get(0).endsWith("/Fluid/") && r2.get(1).contains("Brakes"), "child before the later band");
    }

    public static void queueSurvivesRestart() throws InterruptedException {
        String eng = R98 + "Engine%2C%20Cooling%20and%20Exhaust/Engine/";
        CharmCrawl.Queue q = new CharmCrawl.Queue();
        q.add(R97 + "Brakes%20and%20Traction%20Control/Z/");
        q.add(eng + "A/");
        q.add(eng + "B/");
        String a = q.take();
        q.addChild(eng + "A/Kid/", a);
        q.finish(a);
        List<String> saved = q.snapshot();
        T.eq(4, saved.size(), "all known pages kept");
        T.eq(eng + "A/Kid/", saved.get(0), "child at the front of the saved order");
        CharmCrawl.Queue again = new CharmCrawl.Queue();
        for (String u : saved) again.add(u);
        again.addDone(a);
        T.eq(3, again.pending(), "done page is not queued again");
        List<String> rest = drain(again);
        T.eq(eng + "A/Kid/", rest.get(0), "same order after a restart");
        T.eq(eng + "B/", rest.get(1), "then B");
        T.eq(-1, again.currentBand(), "nothing left");
    }

    public static void queueIsThreadSafe() throws Exception {
        CharmCrawl.Queue q = new CharmCrawl.Queue();
        for (int i = 0; i < 300; i++) q.add(R97 + "Brakes%20and%20Traction%20Control/P" + i + "/");
        final java.util.concurrent.ConcurrentHashMap<String, Boolean> seen = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.atomic.AtomicInteger dup = new java.util.concurrent.atomic.AtomicInteger();
        Thread[] ts = new Thread[2];
        for (int t = 0; t < ts.length; t++) {
            ts[t] = new Thread(() -> {
                try {
                    for (String u = q.take(); u != null; u = q.take()) {
                        if (seen.put(u, true) != null) dup.incrementAndGet();
                        if (u.endsWith("/P7/")) q.addChild(R97 + "Brakes%20and%20Traction%20Control/P7/Kid/", u);
                        q.finish(u);
                    }
                } catch (InterruptedException e) { /* ends */ }
            });
            ts[t].start();
        }
        for (Thread t : ts) t.join(10_000);
        T.eq(0, dup.get(), "no page taken twice");
        T.eq(301, seen.size(), "every page and the discovered one, once");
    }
}
