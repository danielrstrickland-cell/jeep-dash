package com.strickland.jeepdash.core;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class MaintScheduleTest {
    private MaintScheduleTest() { }

    static final LocalDate DAY = LocalDate.of(2026, 12, 15);

    static MaintSchedule withOdo() {
        MaintSchedule m = new MaintSchedule();
        m.setOdometer(170004, DAY);
        return m;
    }

    public static void cayenneStartsWithOilOnlyAndKeepsItsOwnText() {
        MaintSchedule m = new MaintSchedule(Vehicle.PORSCHE);
        T.eq(1, m.visible().size(), "the Cayenne starts with oil only");
        T.eq(5000, m.item("oil").miles, "the dash's default oil interval");
        T.ok(m.item("oil").howTo.isEmpty(), "no Jeep manual link on a Cayenne item");
        m.addItem("Brake fluid", 20000, 24);
        m.setOdometer(81000, DAY);
        MaintSchedule back = MaintSchedule.parse(m.format(), Vehicle.PORSCHE);
        T.eq(2, back.visible().size(), "the added item survives a save");
        T.ok(back.item("oil").howTo.isEmpty(), "a reload does not bring the Jeep how-to back");
        T.eq(81000.0, back.odometer(), "odometer kept");
    }

    public static void factoryItems() {
        MaintSchedule m = new MaintSchedule();
        T.eq(12, m.visible().size(), "twelve factory items");
        T.eq(3000, m.item("oil").miles, "oil 3,000");
        T.eq(3, m.item("oil").months, "oil 3 months");
        T.eq(24, m.item("coolant").months, "coolant 24 months");
        T.eq(60000, m.item("wires").miles, "wires 60,000");
        T.ok(m.item("tcase").note.contains("NV249"), "transfer case note");
        T.ok(m.item("oil").howTo.contains("Engine%20Oil/Service%20and%20Repair"), "oil how-to");
        T.eq("Every 3,000 mi or 3 months", MaintSchedule.every(m.item("oil")), "every");
    }

    public static void odometerAdds() {
        MaintSchedule m = withOdo();
        T.near(170004, m.odometer(), 1e-6, "start");
        int saves = 0;
        for (int i = 0; i < 3600; i++) if (m.add(60, 1)) saves++;      // an hour at 60 mph = 60 miles
        T.near(170064, m.odometer(), 0.01, "60 miles counted");
        T.ok(saves >= 599 && saves <= 601, "a save per tenth: " + saves);
        T.ok(!m.add(0.2, 1), "standing still adds nothing");
        T.ok(!m.add(60, 30), "a long gap adds nothing");
        m.setOdometer(170100, DAY);
        T.near(170100, m.odometer(), 1e-6, "correct it resets the base");
        T.near(0, m.counted(), 1e-9, "counted starts again");
        MaintSchedule none = new MaintSchedule();
        T.ok(!none.add(60, 1) && none.odometer() == 0, "no count before the odometer is set");
    }

    public static void notLogged() {
        MaintSchedule m = withOdo();
        MaintSchedule.Due d = m.due(m.item("oil"), DAY);
        T.eq(MaintSchedule.Status.NOT_LOGGED, d.status, "status");
        T.eq("not logged yet", d.label, "label");
        T.ok(m.oilMilesLeft(DAY) == null, "no oil gauge until logged");
        T.eq(0, m.takeAlerts(DAY).size(), "no reminder for what was never logged");
    }

    public static void greenYellowRed() {
        MaintSchedule m = withOdo();
        m.log("oil", DAY.minusDays(20), 167802, "Mobil 1", 42);
        // due at 170802: 798 left, 3 months from Nov 25 is Feb 25
        MaintSchedule.Due d = m.due(m.item("oil"), DAY);
        T.eq(MaintSchedule.Status.GREEN, d.status, "green");
        T.near(798, d.milesLeft, 1e-6, "left");
        T.eq("798 mi", d.label, "label");
        m.setOdometer(170500, DAY);                      // 302 left, under 15% of 3,000 (450)
        d = m.due(m.item("oil"), DAY);
        T.eq(MaintSchedule.Status.YELLOW, d.status, "yellow");
        T.near(302, d.milesLeft, 1e-6, "left");
        m.setOdometer(170900, DAY);
        d = m.due(m.item("oil"), DAY);
        T.eq(MaintSchedule.Status.RED, d.status, "red");
        T.eq("98 mi over", d.label, "over label");
        T.near(-98, m.oilMilesLeft(DAY), 1e-6, "gauge");
    }

    public static void months() {
        MaintSchedule m = withOdo();
        m.log("coolant", LocalDate.of(2024, 12, 20), 160000, "", -1);    // 30,000 mi not reached, 24 months ends Dec 20
        MaintSchedule.Due d = m.due(m.item("coolant"), DAY);
        T.eq(5, d.daysLeft, "days left");
        T.eq(MaintSchedule.Status.YELLOW, d.status, "two weeks warns");
        m.log("coolant", LocalDate.of(2024, 12, 1), 169000, "", -1);
        T.eq(MaintSchedule.Status.RED, m.due(m.item("coolant"), DAY).status, "latest record counts by miles: still on 24 months from Dec 1");
        T.eq("14 days over", m.due(m.item("coolant"), DAY).label, "days over");
        m.item("coolant").months = 0;
        T.eq(MaintSchedule.Status.GREEN, m.due(m.item("coolant"), DAY).status, "months off: miles only");
    }

    public static void snoozeAndAlerts() {
        MaintSchedule m = withOdo();
        m.log("oil", DAY.minusDays(60), 166900, "", -1);          // due 169900: 104 over
        T.eq(MaintSchedule.Status.RED, m.due(m.item("oil"), DAY).status, "red");
        List<String> a = m.takeAlerts(DAY);
        T.eq(Arrays.asList("Oil and filter"), a, "one reminder");
        T.eq(0, m.takeAlerts(DAY).size(), "then quiet");
        m.snooze("oil");
        MaintSchedule.Due d = m.due(m.item("oil"), DAY);
        T.ok(d.snoozed, "snoozed");
        T.near(500, d.milesLeft, 1e-6, "500 mi from now");
        T.ok(d.status != MaintSchedule.Status.RED, "not red while snoozed");
        m.setOdometer(170600, DAY);
        T.eq(MaintSchedule.Status.RED, m.due(m.item("oil"), DAY).status, "red again after the snooze");
        T.eq(1, m.takeAlerts(DAY).size(), "one more note after the snooze ends");
        m.log("oil", DAY, 170600, "", -1);
        T.eq(0, m.takeAlerts(DAY).size(), "logging clears it");
        T.near(3000, m.oilMilesLeft(DAY), 1e-6, "3,000 left");
    }

    public static void hideAndCustom() {
        MaintSchedule m = withOdo();
        m.removeItem("wires");
        T.eq(11, m.visible().size(), "hidden");
        MaintSchedule.Item c = m.addItem("Wiper blades", 12000, 12);
        T.eq(12, m.visible().size(), "custom added");
        m.removeItem(c.id);
        T.eq(11, m.visible().size(), "custom removed");
        m.log("wires", DAY.minusYears(5), 100000, "", -1);
        T.eq(0, m.takeAlerts(DAY).size(), "hidden items never remind");
    }

    public static void roundTrip() {
        MaintSchedule m = withOdo();
        m.add(60, 3);
        m.log("oil", DAY, 170004, "Mobil 1 5W-30,\tWix\n51515", 42.5);
        m.log("trans", DAY.minusDays(3), 169000, "", -1);
        m.snooze("steering");
        m.item("tires").miles = 5000;
        m.removeItem("wires");
        MaintSchedule.Item c = m.addItem("Wipers", 9000, 12);
        MaintSchedule.Issue s = m.addIssue("Rich at warm idle", "trims -8 to -12", DAY, "a.csv|b.csv", "P0320");
        s.open = false;
        MaintSchedule b = MaintSchedule.parse(m.format());
        T.near(m.odometer(), b.odometer(), 0.001, "odometer");
        T.eq(DAY.toString(), b.baseDate(), "date");
        T.eq(2, b.records.size(), "records");
        T.eq("Mobil 1 5W-30,\tWix\n51515", b.lastRecord("oil").notes, "escapes");
        T.near(42.5, b.lastRecord("oil").cost, 1e-6, "cost");
        T.eq(5000, b.item("tires").miles, "edited interval");
        T.ok(b.item("wires").hidden, "hidden");
        T.eq("Wipers", b.item(c.id).name, "custom item");
        T.near(500, b.item("steering").snoozeTo - b.odometer(), 0.01, "snooze kept");
        T.eq(1, b.issues.size(), "issue");
        T.ok(!b.issues.get(0).open, "closed");
        T.eq("P0320", b.issues.get(0).codes, "codes");
        T.eq(m.format(), b.format(), "stable");
        T.eq(12 + 1, b.items.size(), "items");
        T.eq(12, MaintSchedule.parse(null).visible().size(), "null starts fresh");
        T.eq(12, MaintSchedule.parse("junk").visible().size(), "junk starts fresh");
    }

    public static void csvExport() {
        MaintSchedule m = withOdo();
        m.log("oil", LocalDate.of(2026, 10, 2), 167802, "Mobil 1, Wix 51515", 42);
        m.log("", LocalDate.of(2026, 11, 1), 168500, "wash \"mud\"", -1);
        String[] lines = m.csv().split("\n");
        T.eq("date,odometer_mi,item,parts_notes,cost", lines[0], "header");
        T.eq("2026-11-01,168500,Other,\"wash \"\"mud\"\"\",", lines[1], "newest first");
        T.eq("2026-10-02,167802,Oil and filter,\"Mobil 1, Wix 51515\",42.00", lines[2], "second");
    }

    public static void search() {
        List<String> pages = new ArrayList<>(Arrays.asList(
                "Transmission Specifications\nTorque converter to drive plate bolts 31 N.m. The torque for the cover is below.",
                "Brakes\nCaliper bolts torque 100 N.m",
                "Torque converter removal\nRemove the converter. Torque converter bolts: tighten the torque converter bolts in sequence.",
                "Wiring\nNothing here"));
        ManualSearch.Source s = new ManualSearch.Source("m1", "ZJ manual", false, pages, null);
        List<ManualSearch.Hit> h = ManualSearch.search("Torque Converter bolts", java.util.Collections.singletonList(s), 10);
        T.eq(2, h.size(), "all words must appear: pages 1 and 3");
        T.eq(3, h.get(0).page, "most matches and the phrase first");
        T.eq("Torque converter removal", h.get(0).title, "title line");
        T.ok(h.get(0).snippet.toLowerCase().contains("torque converter"), "snippet");
        T.ok(h.get(0).marks.length >= 4 && h.get(0).marks.length % 2 == 0, "marks in pairs");
        String sn = h.get(0).snippet;
        T.eq("torque", sn.substring(h.get(0).marks[0], h.get(0).marks[1]).toLowerCase().substring(0, 6), "first mark is a word");
        T.eq(2, ManualSearch.search("caliper", java.util.Collections.singletonList(s), 10).get(0).page, "caliper on page 2");
        T.eq(0, ManualSearch.search("torque zebra", java.util.Collections.singletonList(s), 10).size(), "missing word");
        T.eq(0, ManualSearch.search("  ", java.util.Collections.singletonList(s), 10).size(), "empty query");
    }

    public static void pageStore() {
        List<String> p = Arrays.asList("one\ntwo", "", "three");
        T.eq(p, ManualSearch.decode(ManualSearch.encode(p)), "round trip");
        T.ok(ManualSearch.noText(Arrays.asList("", " ", "")), "scanned has no text");
        T.ok(!ManualSearch.noText(Arrays.asList("a page with a decent amount of text on it, enough", "x")), "text found");
        T.eq("Name", ManualSearch.titleLine("\n\n", "Name"), "fallback title");
    }

    public static void charmLinks() {
        String html = "<html><body><a href=\"/\">Home</a>"
                + "<a href=\"/Jeep/1998/Grand%20Cherokee%204WD%20V8-5.9L%20VIN%20Z/Repair%20and%20Diagnosis/Transmission%20and%20Drivetrain/Automatic%20Transmission/Torque%20Converter/\">Torque Converter</a>\n"
                + "<a class=\"x\" href='/Jeep/1998/Grand%20Cherokee%204WD%20V8-5.9L%20VIN%20Z/Repair%20and%20Diagnosis/Maintenance/'>Maint &amp; Service</a>"
                + "<a href=\"https://example.com/Jeep/x/\">Other site</a><a href=\"#top\">Top</a>"
                + "<a href=\"/Jeep%20Truck/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/\">Itself</a>"
                + "<a href=\"/Jeep/1998/Grand%20Cherokee%204WD%20V8-5.9L%20VIN%20Z/Repair%20and%20Diagnosis/Maintenance/\">dupe</a></body></html>";
        List<CharmTopics.Topic> t = CharmTopics.parse(html, CharmTopics.LIST_URL);
        T.eq(2, t.size(), "two topic links: " + t.size());
        T.eq("Torque Converter", t.get(0).title, "title");
        T.eq("Transmission and Drivetrain › Automatic Transmission › Torque Converter", t.get(0).path, "path");
        T.eq("Maint & Service", t.get(1).title, "entities");
        T.ok(t.get(0).url.startsWith("https://charm.li/Jeep/1998/"), "url");
        List<CharmTopics.Topic> back = CharmTopics.decode(CharmTopics.encode(t));
        T.eq(2, back.size(), "stored form");
        T.eq(t.get(0).path, back.get(0).path, "stored path");
        T.eq(1, CharmTopics.search("converter automatic", t, 10).size(), "path words match");
        T.eq(0, CharmTopics.search("zebra", t, 10).size(), "no match");
        T.ok(CharmTopics.isCharm("https://charm.li/x") && !CharmTopics.isCharm("https://example.com/"), "host");
        savedPages();
        howToLinks();
    }

    /** Service items open the job's procedure page; a schedule page saved by an older build is replaced. */
    static void howToLinks() {
        MaintSchedule m = new MaintSchedule();
        T.ok(m.item(MaintSchedule.OIL).howTo.endsWith("Maintenance/Fluids/Engine%20Oil/Service%20and%20Repair/"), "oil how-to is the oil change");
        String old = m.format().replace("Maintenance/Fluids/Engine%20Oil/Service%20and%20Repair/",
                "Maintenance/Service%20Intervals/Severe%20Service/3000%20MI%20or%204800%20KM/");
        T.ok(old.contains("Severe%20Service"), "old link in stored form");
        T.ok(MaintSchedule.parse(old).item(MaintSchedule.OIL).howTo.contains("Engine%20Oil/Service"), "old schedule link replaced");
    }

    /** A page saved by Chrome as .mhtml (made-up, same shape as a real save), quoted-printable and binary. */
    static void savedPages() {
        String b = "----MultipartBoundary--abc----";
        String loc = "https://charm.li/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/";
        String qp = "From: <Saved by Blink>\r\nSnapshot-Content-Location: " + loc + "\r\nMIME-Version: 1.0\r\n"
                + "Content-Type: multipart/related;\r\n\ttype=\"text/html\";\r\n\tboundary=\"" + b + "\"\r\n\r\n\r\n--" + b + "\r\n"
                + "Content-Type: text/html\r\nContent-Transfer-Encoding: quoted-printable\r\nContent-Location: " + loc + "\r\n\r\n"
                + "<html><body><a href=3D\"" + loc + "Maintenance/Service%20Intervals/Routine%20Service/\">Routine Se=\r\nrvice</a>"
                + "<p>Caf=C3=A9</p></body></html>\r\n--" + b + "\r\nContent-Type: image/svg+xml\r\n\r\n<svg/>\r\n--" + b + "--\r\n";
        CharmTopics.SavedPage p = CharmTopics.readSaved(qp);
        T.ok(p != null, "mhtml read");
        T.eq(loc, p.location, "saved-from address");
        List<CharmTopics.Topic> t = CharmTopics.parse(p.html, p.location);
        T.eq(1, t.size(), "one topic from the saved page");
        T.eq("Routine Service", t.get(0).title, "soft line break joined");
        T.ok(CharmTopics.pageText(p.html).contains("Caf\u00e9"), "utf-8 bytes decoded");
        String bin = qp.replace("quoted-printable", "binary").replace("=3D", "=").replace("=\r\n", "").replace("Caf=C3=A9", "Caf\u00e9");
        T.eq(1, CharmTopics.parse(CharmTopics.readSaved(bin).html, loc).size(), "binary part");
        T.ok(CharmTopics.readSaved("hello") == null, "not a page");
        T.eq(loc, CharmTopics.canonical(loc.replace("/Jeep/", "/Jeep%20Truck/")), "one spelling of the address");
        T.eq(2, CharmTopics.merge(t, CharmTopics.parse(p.html, loc)).size() + 1, "merge keeps each address once");
    }
}
