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
        return t;
    }

    static ManualContents.Chapter chapter(List<ManualContents.Source> ss, int src, String name) {
        for (ManualContents.Chapter c : ss.get(src).chapters) if (c.name.equals(name)) return c;
        return null;
    }

    public static void charmTree() {
        List<ManualContents.Source> ss = ManualContents.charm(sample());
        T.eq(2, ss.size(), "97 and 98 apart");
        T.eq("charm.li 97 5.2", ss.get(0).name, "name 97");
        T.eq("charm.li 98 5.9", ss.get(1).name, "name 98");
        ManualContents.Chapter tr = chapter(ss, 0, "Transmission and Drivetrain");
        T.eq(2, tr.count(), "Bands once, plus the fluid page");
        T.eq("Automatic Transmission/Transaxle", tr.groups.get(0).name, "sub-chapter");
        ManualContents.Topic f = null;
        for (ManualContents.Topic x : tr.groups.get(0).topics) if (x.title.equals("Fluid - A/T")) f = x;
        T.eq("Service and Repair · Specifications", f.sub, "rest of the path");
        T.ok(f.url.endsWith("Fluid%20-%20A%2FT/"), "address kept");
        T.eq(1, chapter(ss, 1, "Transmission and Drivetrain").count(), "98 has its own");
        T.ok(chapter(ss, 0, "Maintenance").count() == 1, "chapter folder page is not a topic");
    }

    public static void charmOrder() {
        List<ManualContents.Source> ss = ManualContents.charm(sample());
        List<String> names = new ArrayList<>();
        for (ManualContents.Chapter c : ss.get(0).chapters) names.add(c.name);
        T.eq(Arrays.asList("Maintenance", "Engine, Cooling and Exhaust", "Transmission and Drivetrain", "Diagrams",
                "Apple", "Zebra", "Parts and Labor"), names, "sensible order, Parts and Labor last");
    }

    public static void partsAndLabor() {
        ManualContents.Chapter pl = chapter(ManualContents.charm(sample()), 0, "Parts and Labor");
        T.eq(2, pl.count(), "two parts");
        T.eq(2, pl.groups.size(), "sub-folders are sub-chapters");
        T.eq("Engine, Cooling and Exhaust", pl.groups.get(0).name, "first sub-chapter");
        T.eq("Engine", pl.groups.get(0).topics.get(0).sub, "path under it");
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
        ManualContents.Chapter c = s.chapters.get(0);
        T.eq("", c.groups.get(0).name, "loose child first");
        T.eq("Notes", c.groups.get(0).topics.get(0).title, "loose");
        T.eq("Removal", c.groups.get(1).name, "sub-chapter");
        T.eq(5, c.groups.get(1).topics.get(1).page, "page of a deeper bookmark");
        T.eq(3, c.count(), "notes + removal + flywheel");
        T.eq(80, s.chapters.get(1).groups.get(0).topics.get(0).page, "leaf chapter is its own topic");
        T.ok(!s.thumbs, "no thumbnails with an outline");
    }

    public static void pdfNoOutline() {
        List<String> pages = new ArrayList<>();
        for (int i = 1; i <= 60; i++) pages.add(i == 2 ? "Wheel Bearing Torque\nmore" : "");
        ManualContents.Source s = ManualContents.pdfPages("m2", "x.pdf", pages);
        T.eq(3, s.chapters.size(), "60 pages, three chapters");
        T.eq("Pages 1-25", s.chapters.get(0).name, "first");
        T.eq("Pages 26-50", s.chapters.get(1).name, "second");
        T.eq("Pages 51-60", s.chapters.get(2).name, "last is short");
        T.eq("Wheel Bearing Torque", s.chapters.get(0).groups.get(0).topics.get(1).title, "first text line");
        T.eq("Page 1", s.chapters.get(0).groups.get(0).topics.get(0).title, "blank page falls back");
        T.eq(26, s.chapters.get(1).groups.get(0).topics.get(0).page, "page number");
        T.ok(s.thumbs, "page pictures");
    }

    public static void filter() {
        List<ManualContents.Source> ss = ManualContents.charm(sample());
        ss.add(pdf());
        T.eq(10, ManualContents.filter(ss, null, "").size(), "empty query keeps every chapter");
        T.eq(3, ManualContents.filter(ss, null, "fluid").size(), "fluid: two A/T chapters and the Fluids sub-chapter");
        T.eq(1, ManualContents.filter(ss, ss.get(1).id, "fluid").size(), "one source only");
        List<ManualContents.Chapter> r = ManualContents.filter(ss, ss.get(0).id, "FLUID a/t");
        T.eq(1, r.size(), "all words, any case");
        T.eq(1, r.get(0).count(), "only the matching topic is kept");
        T.eq(1, ManualContents.filter(ss, null, "transmission bands").get(0).count(), "chapter name and title words together");
        T.eq(0, ManualContents.filter(ss, null, "zzz").size(), "no match");
        T.eq(1, ManualContents.filter(ss, null, "flywheel").size(), "pdf topic");
        T.eq(1, ManualContents.filter(ss, null, "flywheel").get(0).groups.size(), "pdf sub-chapter kept");
        T.eq("Removal", ManualContents.filter(ss, null, "flywheel").get(0).groups.get(0).name, "its heading");
        T.eq(10, ManualContents.filter(ss, null, "  ").size(), "blank is empty");
    }

    public static void filterIsFast() {
        List<CharmTopics.Topic> t = new ArrayList<>();
        for (int i = 0; i < 5400; i++)
            t.add(top("Topic " + i, V97 + "Repair%20and%20Diagnosis/Chapter%20" + (i % 22) + "/Sub%20" + (i % 7) + "/Topic%20" + i + "/"));
        List<ManualContents.Source> ss = ManualContents.charm(t);
        long t0 = System.nanoTime();
        for (int k = 0; k < 20; k++) ManualContents.filter(ss, null, "chapter 3 topic");
        T.ok((System.nanoTime() - t0) / 20 / 1e6 < 50, "one filter of 5,400 topics under 50 ms");
        T.eq(22, ss.get(0).chapters.size(), "chapters");
    }

    public static void marks() {
        T.eq(Arrays.toString(new int[]{0, 5, 9, 14}), Arrays.toString(ManualContents.marks("Fluid in Fluid.", Arrays.asList("fluid", "fl"))), "case-insensitive");
        T.eq(Arrays.toString(new int[]{0, 5}), Arrays.toString(ManualContents.marks("Fluid", Arrays.asList("flu", "uid"))), "overlaps merge");
        T.eq(0, ManualContents.marks("Fluid", Arrays.asList("zz")).length, "none");
    }
}
