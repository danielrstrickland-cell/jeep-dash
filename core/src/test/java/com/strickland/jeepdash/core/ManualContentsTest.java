package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ManualContentsTest {
    private ManualContentsTest() { }

    static final String V97 = "https://charm.li/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/";
    static final String V98 = "https://charm.li/Jeep/1998/Grand%20Cherokee%204WD%20V8-5.9L%20VIN%20Z/";

    static CharmTopics.Topic top(String title, String url) {
        return CharmTopics.decode(title + "\t" + url + "\n").get(0);
    }

    static List<CharmTopics.Topic> sample() {
        String rd = "Repair%20and%20Diagnosis/", pl = "Parts%20and%20Labor/";
        List<CharmTopics.Topic> t = new ArrayList<>();
        t.add(top("Fluid - A/T", V97 + rd + "Transmission%20and%20Drivetrain/Automatic%20Transmission%2FTransaxle/Service%20and%20Repair/Specifications/Fluid%20-%20A%2FT/"));
        t.add(top("Bands", V97 + rd + "Transmission%20and%20Drivetrain/Automatic%20Transmission%2FTransaxle/Bands/"));
        t.add(top("Bands", V97 + rd + "Transmission%20and%20Drivetrain/Automatic%20Transmission%2FTransaxle/Bands/"));   // same again
        t.add(top("Oil Change", V97 + rd + "Maintenance/Fluids/Oil%20Change/"));
        t.add(top("Sheet 8W-10", V97 + rd + "Diagrams/Sheet%208W-10/"));
        t.add(top("Zebra Stripes", V97 + rd + "Zebra/Stripes/Zebra%20Stripes/"));
        t.add(top("Apple Core", V97 + rd + "Apple/Core/Apple%20Core/"));
        t.add(top("Fan Clutch", V97 + rd + "Engine%2C%20Cooling%20and%20Exhaust/Cooling%20System/Fan%20Clutch/"));
        t.add(top("Idler Pulley", V97 + pl + "Engine%2C%20Cooling%20and%20Exhaust/Engine/Idler%20Pulley/"));
        t.add(top("Bolt", V97 + pl + "Transmission%20and%20Drivetrain/Planetary%20Gears/Bolt/"));
        t.add(top("Fluid - A/T", V98 + rd + "Transmission%20and%20Drivetrain/Automatic%20Transmission%2FTransaxle/Service%20and%20Repair/Fluid%20-%20A%2FT/"));
        t.add(top("Jeep", "https://charm.li/Jeep/"));
        t.add(top("Maintenance", V97 + rd + "Maintenance/"));   // a chapter folder page
        t.add(top("Spark Plug", V97 + rd + "Maintenance/Tune-up%20and%20Engine%20Performance%20Checks/Spark%20Plug/"));
        t.add(top("Plug Removal", V97 + rd + "Maintenance/Tune-up%20and%20Engine%20Performance%20Checks/Spark%20Plug/Service%20and%20Repair/Removal%20and%20Replacement/Plug%20Removal/"));
        t.add(top("Plug Gap", V97 + rd + "Maintenance/Tune-up%20and%20Engine%20Performance%20Checks/Spark%20Plug/Specifications/Plug%20Gap/"));
        return t;
    }

    static ManualContents.Entry chapter(List<ManualContents.Source> ss, int src, String name) {
        for (ManualContents.Entry c : ss.get(src).chapters) if (c.name.equals(name)) return c;
        return null;
    }

    static ManualContents.Entry kid(ManualContents.Entry e, String name) {
        for (ManualContents.Entry k : e.kids) if (k.name.equals(name)) return k;
        return null;
    }

    public static void charmTree() {
        List<ManualContents.Source> ss = ManualContents.charm(sample());
        T.eq(2, ss.size(), "97 and 98 apart");
        T.eq("charm.li 97 5.2", ss.get(0).name, "name 97");
        T.eq("charm.li 98 5.9", ss.get(1).name, "name 98");
        ManualContents.Entry tr = chapter(ss, 0, "Transmission and Drivetrain");
        T.eq(2, tr.count(), "Bands once, plus the fluid page");
        ManualContents.Entry at = kid(tr, "Automatic Transmission/Transaxle");
        T.eq(2, at.kids.size(), "Bands and Service and Repair");
        ManualContents.Entry f = kid(kid(kid(at, "Service and Repair"), "Specifications"), "Fluid - A/T");
        T.ok(f != null && !f.folder() && f.url.endsWith("Fluid%20-%20A%2FT/"), "leaf at the end of its folders, address kept");
        T.eq("Transmission and Drivetrain \u203a Automatic Transmission/Transaxle \u203a Service and Repair \u203a Specifications \u203a Fluid - A/T",
                f.pathText(false), "breadcrumb");
        T.eq("Transmission and Drivetrain", f.chapter.name, "chapter");
        T.eq(1, chapter(ss, 1, "Transmission and Drivetrain").count(), "98 has its own");
        ManualContents.Entry mt = chapter(ss, 0, "Maintenance");
        T.ok(mt.url != null && mt.folder(), "chapter folder page is a folder that is also a page");
    }

    public static void deepPathAndFolderThatIsAPage() {
        ManualContents.Source s = ManualContents.charm(sample()).get(0);
        ManualContents.Entry m = chapter(Arrays.asList(s), 0, "Maintenance");
        ManualContents.Entry tune = kid(m, "Tune-up and Engine Performance Checks");
        T.ok(tune != null && tune.url == null && tune.folder(), "folder with no page of its own");
        ManualContents.Entry plug = kid(tune, "Spark Plug");
        T.ok(plug.url != null && plug.folder(), "Spark Plug is a page and a folder");
        ManualContents.Entry rem = kid(kid(kid(kid(plug, "Service and Repair"), "Removal and Replacement"), "Plug Removal"), "Plug Removal");
        T.eq(null, rem, "no repeated name");
        ManualContents.Entry pr = kid(kid(kid(plug, "Service and Repair"), "Removal and Replacement"), "Plug Removal");
        T.ok(pr != null && pr.url.endsWith("/Plug%20Removal/") && !pr.folder(), "six levels down is a leaf");
        T.eq(6, pr.depth(), "Maintenance > Tune-up > Spark Plug > Service and Repair > Removal and Replacement > Plug Removal");
        T.eq(2, plug.count(), "leaves below the page-folder");
        T.eq(6, s.maxDepth(), "max depth");
    }

    public static void charmOrder() {
        List<ManualContents.Source> ss = ManualContents.charm(sample());
        List<String> names = new ArrayList<>();
        for (ManualContents.Entry c : ss.get(0).chapters) names.add(c.name);
        T.eq(Arrays.asList("Maintenance", "Engine, Cooling and Exhaust", "Transmission and Drivetrain", "Diagrams",
                "Apple", "Zebra", "Parts and Labor"), names, "sensible order, Parts and Labor last");
    }

    public static void discoveredPagesDeepenTheTree() {
        List<CharmTopics.Topic> t = sample();
        String oil = V97 + "Repair%20and%20Diagnosis/Maintenance/Fluids/Oil%20Change/";
        ManualContents.Entry before = kid(kid(chapter(ManualContents.charm(t), 0, "Maintenance"), "Fluids"), "Oil Change");
        T.ok(!before.folder(), "a leaf before");
        t.add(CharmTopics.Topic.of("Service and Repair", oil + "Service%20and%20Repair/"));
        t.add(CharmTopics.Topic.of("Capacity Specifications", oil + "Specifications/Capacity%20Specifications/"));
        ManualContents.Entry after = kid(kid(chapter(ManualContents.charm(t), 0, "Maintenance"), "Fluids"), "Oil Change");
        T.ok(after.folder() && after.url != null, "now a folder that is also a page");
        T.eq(2, after.kids.size(), "two sub-pages");
        T.eq(2, kid(after, "Specifications").kids.get(0).depth() - 3, "specifications folder holds the leaf");
    }

    public static void partsAndLabor() {
        ManualContents.Entry pl = chapter(ManualContents.charm(sample()), 0, "Parts and Labor");
        T.eq(2, pl.count(), "two parts");
        T.eq(2, pl.kids.size(), "folders under it");
        T.eq("Engine, Cooling and Exhaust", pl.kids.get(0).name, "first folder");
        T.eq("Idler Pulley", kid(pl.kids.get(0), "Engine").kids.get(0).name, "path under it");
    }

    static ManualContents.Source pdf() {
        List<ManualContents.Node> o = new ArrayList<>();
        o.add(new ManualContents.Node("Clutch", 3).add(new ManualContents.Node("Removal", 4)
                .add(new ManualContents.Node("Flywheel", 5))).add(new ManualContents.Node("Notes", 9)));
        o.add(new ManualContents.Node("Index", 80));
        return ManualContents.pdfOutline("m1", "46RE rebuild.pdf", o);
    }

    public static void pdfOutline() {
        ManualContents.Source s = pdf();
        T.eq(2, s.chapters.size(), "two chapters");
        ManualContents.Entry c = s.chapters.get(0);
        T.eq(3, c.page, "chapter keeps its own page, so it is a folder that is also a page");
        T.eq("Removal", c.kids.get(0).name, "outline order kept");
        T.eq(5, c.kids.get(0).kids.get(0).page, "page of a deeper bookmark");
        T.eq(2, c.count(), "flywheel + notes");
        T.eq(80, s.chapters.get(1).page, "leaf chapter opens its own page");
        T.ok(!s.chapters.get(1).folder(), "leaf chapter");
        T.ok(!s.thumbs, "no thumbnails with an outline");
        List<ManualContents.Node> deep = new ArrayList<>();
        ManualContents.Node n = new ManualContents.Node("L0", 1);
        deep.add(n);
        for (int i = 1; i < 9; i++) { ManualContents.Node k = new ManualContents.Node("L" + i, i + 1); n.add(k); n = k; }
        T.eq(9, ManualContents.pdfOutline("m3", "deep.pdf", deep).maxDepth(), "nine levels of bookmarks");
    }

    public static void pdfNoOutline() {
        List<String> pages = new ArrayList<>();
        for (int i = 1; i <= 60; i++) pages.add(i == 2 ? "Wheel Bearing Torque\nmore" : "");
        ManualContents.Source s = ManualContents.pdfPages("m2", "x.pdf", pages);
        T.eq(3, s.chapters.size(), "60 pages, three chapters");
        T.eq("Pages 1-25", s.chapters.get(0).name, "first");
        T.eq("Pages 26-50", s.chapters.get(1).name, "second");
        T.eq("Pages 51-60", s.chapters.get(2).name, "last is short");
        T.eq("Wheel Bearing Torque", s.chapters.get(0).kids.get(1).name, "first text line");
        T.eq("Page 1", s.chapters.get(0).kids.get(0).name, "blank page falls back");
        T.eq(26, s.chapters.get(1).kids.get(0).page, "page number");
        T.ok(s.thumbs, "page pictures");
    }

    static int total(List<ManualContents.Hits> h) { int n = 0; for (ManualContents.Hits x : h) n += x.hits.size(); return n; }

    public static void search() {
        List<ManualContents.Source> ss = ManualContents.charm(sample());
        ss.add(pdf());
        T.eq(0, ManualContents.search(ss, null, "").size(), "empty query: browse, no hits");
        T.eq(0, ManualContents.search(ss, null, "  ").size(), "blank is empty");
        List<ManualContents.Hits> r = ManualContents.search(ss, null, "fluid");
        T.eq(3, r.size(), "two A/T chapters and the Maintenance chapter (Fluids folder)");
        T.eq(1, ManualContents.search(ss, ss.get(1).id, "fluid").size(), "one source only");
        r = ManualContents.search(ss, ss.get(0).id, "FLUID a/t");
        T.eq(1, total(r), "all words, any case, own name must hold one");
        T.eq("Fluid - A/T", r.get(0).hits.get(0).name, "the leaf");
        r = ManualContents.search(ss, null, "transmission bands");
        T.eq(1, total(r), "chapter name and leaf name together");
        T.eq("Bands", r.get(0).hits.get(0).name, "only the leaf, not every child of a folder");
        T.eq(0, ManualContents.search(ss, null, "zzz").size(), "no match");
        T.eq(1, total(ManualContents.search(ss, null, "flywheel")), "pdf entry at depth 3");
        T.eq("Clutch", ManualContents.search(ss, null, "flywheel").get(0).chapter.name, "its chapter");
        r = ManualContents.search(ss, ss.get(0).id, "removal");
        T.eq(2, total(r), "a folder at depth 5 and a leaf under it are both found");
        r = ManualContents.search(ss, ss.get(0).id, "tune-up plug");
        T.ok(total(r) >= 2, "folder names at any depth, words from different levels");
        T.eq("Maintenance \u203a Tune-up and Engine Performance Checks \u203a Spark Plug", r.get(0).hits.get(0).pathText(false), "full breadcrumb of a hit");
    }

    public static void searchIsFast() {
        List<CharmTopics.Topic> t = new ArrayList<>();
        for (int i = 0; i < 25000; i++)
            t.add(top("Topic " + i, V97 + "Repair%20and%20Diagnosis/Chapter%20" + (i % 22) + "/Sub%20" + (i % 7) + "/Part%20" + (i % 31) + "/Group%20" + (i % 5) + "/Topic%20" + i + "/"));
        long t0 = System.nanoTime();
        List<ManualContents.Source> ss = ManualContents.charm(t);
        double build = (System.nanoTime() - t0) / 1e6;
        ManualContents.search(ss, null, "warm");               // builds the flat index once
        t0 = System.nanoTime();
        int hits = 0;
        for (int k = 0; k < 20; k++) hits = total(ManualContents.search(ss, null, "chapter 3 topic"));
        double ms = (System.nanoTime() - t0) / 20 / 1e6;
        System.out.println(String.format("  contents: %,d nodes built in %.0f ms, one search %.1f ms (%,d hits)", ss.get(0).nodeCount(), build, ms, hits));
        T.ok(ms < 100, "one search over 25,000 topics under 100 ms, was " + ms);
        T.eq(22, ss.get(0).chapters.size(), "chapters");
        T.ok(ss.get(0).nodeCount() > 25000, "folders counted too");
    }

    public static void marks() {
        T.eq(Arrays.toString(new int[]{0, 5, 9, 14}), Arrays.toString(ManualContents.marks("Fluid in Fluid.", Arrays.asList("fluid", "fl"))), "case-insensitive");
        T.eq(Arrays.toString(new int[]{0, 5}), Arrays.toString(ManualContents.marks("Fluid", Arrays.asList("flu", "uid"))), "overlaps merge");
        T.eq(0, ManualContents.marks("Fluid", Arrays.asList("zz")).length, "none");
    }
}
