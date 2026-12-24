package com.strickland.jeepdash.core;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The Jeep's maintenance tracker: an odometer the owner sets once (the dash cannot read the cluster) plus miles
 * counted from road speed, the factory 1997 Grand Cherokee 4WD 5.2 SEVERE schedule (the original body; the 1998 5.9 schedule is the same), service records, snoozes
 * and open issues. Nothing is mandatory: an item never logged shows "not logged yet". Kept as text lines
 * (tab separated, escaped) so one preference string holds it all.
 */
public final class MaintSchedule {
    public static final int SNOOZE_MILES = 500;
    static final double YELLOW_FRACTION = 0.15;
    static final int YELLOW_DAYS = 14;
    public static final String OIL = "oil";
    static final String CHARM = "https://charm.li/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/"
            + "Maintenance/Service%20Intervals/Severe%20Service/";

    static final String TCASE_FLUID = "https://charm.li/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/"
            + "Transmission%20and%20Drivetrain/Transfer%20Case/Fluid%20-%20Transfer%20Case/Specifications/Capacity%20Specifications/";

    public enum Status { NOT_LOGGED, GREEN, YELLOW, RED }

    public static final class Item {
        public String id, name, note = "", howTo = "";
        public int miles, months;               // months 0 = none
        public boolean hidden, custom, alerted;
        public double snoozeTo;                 // odometer the snooze lasts to; 0 = none
        Item(String id, String name, int miles, int months, String note, String howTo) {
            this.id = id; this.name = name; this.miles = miles; this.months = months; this.note = note; this.howTo = howTo;
        }
    }

    public static final class Record {
        public String id, itemId = "", date = "", notes = "";
        public double miles;
        public double cost = -1;                // -1 = none
    }

    public static final class Issue {
        public String id, title = "", notes = "", date = "", logs = "", codes = "";
        public boolean open = true;
    }

    /** One item's state today. */
    public static final class Due {
        public Status status = Status.NOT_LOGGED;
        public Double milesLeft;                // negative when over
        public Integer daysLeft;                // null when the item has no months or was not logged
        public double fraction;                 // how much of the interval is used, 0..1 (bar)
        public Record last;
        public boolean snoozed;
        public String label = "not logged yet";
    }

    private double base, counted;
    private String baseDate = "";
    private boolean odoSet;
    public final List<Item> items = new ArrayList<>();
    public final List<Record> records = new ArrayList<>();
    public final List<Issue> issues = new ArrayList<>();
    private int nextId = 1;

    private final Vehicle vehicle;

    public MaintSchedule() { this(Vehicle.JEEP); }

    /** The Jeep starts with the factory severe schedule; any other car starts with oil only and the owner adds the rest (no factory numbers are assumed for it). */
    public MaintSchedule(Vehicle v) {
        vehicle = v == null ? Vehicle.JEEP : v;
        items.addAll(defaults(vehicle));
    }

    static List<Item> defaults(Vehicle v) {
        if (v == null || v == Vehicle.JEEP) return defaults();
        List<Item> d = new ArrayList<>();
        d.add(new Item(OIL, "Oil and filter", ServiceCountdown.INTERVALS[1], 0, "", ""));     // the dash's own default oil interval (5,000 mi); change it with Edit
        return d;
    }

    static String link(String bucket) { return CHARM + bucket.replace(" ", "%20") + "/"; }

    static final String R_D = "https://charm.li/Jeep/1997/Grand%20Cherokee%204WD%20V8-5.2L%20VIN%20Y/Repair%20and%20Diagnosis/";

    /** The factory procedure page for a service item (the job itself, not the schedule page). */
    static String howTo(String path) { return R_D + path.replace(" ", "%20") + "/"; }

    static List<Item> defaults() {
        List<Item> d = new ArrayList<>();
        d.add(new Item(OIL, "Oil and filter", 3000, 3, "", howTo("Maintenance/Fluids/Engine Oil/Service and Repair")));
        d.add(new Item("steering", "Steering linkage and ball joints", 3000, 0, "grease",
                howTo("Steering and Suspension/Suspension/Ball Joint")));
        d.add(new Item("hoses", "Exhaust and coolant hoses", 6000, 0, "inspect", howTo("Maintenance/Hoses/Radiator Hose")));
        d.add(new Item("tires", "Rotate tires", 6000, 0, "", howTo("Maintenance/Wheels and Tires/Tires/Service and Repair/Rotation")));
        d.add(new Item("trans", "46RE fluid, filter, bands", 12000, 0, "",
                howTo("Transmission and Drivetrain/Automatic Transmission/Transaxle/Fluid - A/T")));
        d.add(new Item("axles", "Front and rear axle fluid", 12000, 0, "",
                howTo("Transmission and Drivetrain/Differential Assembly/Service and Repair/Rear Differential/Fluid Change")));
        d.add(new Item("brakes", "Brake linings", 12000, 0, "inspect", howTo("Brakes and Traction Control/Disc Brake System/Brake Pad")));
        d.add(new Item("airfilter", "Air filter", 15000, 0, "inspect at 15,000, replace at 30,000",
                howTo("Maintenance/Filters/Air Cleaner Housing/Service and Repair")));
        d.add(new Item("plugs", "Spark plugs, PCV, belt check", 30000, 0, "",
                howTo("Maintenance/Tune-up and Engine Performance Checks/Spark Plug/Service and Repair/Procedures")));
        d.add(new Item("tcase", "Transfer case fluid", 30000, 0,
                "NV249: 2.5 pt (1.2 L), fill to the bottom of the fill hole; factory info lists ATF+ type 9602",
                howTo("Transmission and Drivetrain/Transfer Case/Fluid - Transfer Case")));
        d.add(new Item("coolant", "Coolant flush", 30000, 24, "", howTo("Maintenance/Fluids/Coolant/Service and Repair")));
        d.add(new Item("wires", "Plug wires", 60000, 0, "", howTo("Maintenance/Tune-up and Engine Performance Checks/Ignition Cable")));
        return d;
    }

    /** Schedule pages (or empty) that older builds stored as an item's how-to: they now point at the job itself. */
    static boolean oldHowTo(String url) {
        return url == null || url.isEmpty() || url.contains("Service%20Intervals/Severe%20Service") || url.contains("Capacity%20Specifications");
    }

    // ---------------- odometer ----------------

    public synchronized boolean odometerSet() { return odoSet; }

    public synchronized double odometer() { return base + counted; }

    public synchronized double counted() { return counted; }

    public synchronized double baseMiles() { return base; }

    public synchronized String baseDate() { return baseDate; }

    /** The owner's reading (and the day it was true); the counted miles start again. */
    public synchronized void setOdometer(double miles, LocalDate on) {
        if (miles < 0 || miles > 9_999_999) return;
        base = miles; counted = 0; baseDate = on.toString(); odoSet = true;
    }

    /** Adds the distance covered at mph for dtSec (same sums as ServiceCountdown); true when a tenth of a mile has gone by. */
    public synchronized boolean add(double mph, double dtSec) {
        if (!odoSet || !(mph > 0.5) || !(dtSec > 0) || dtSec > 5 || mph > 250) return false;
        double before = counted;
        counted += mph * dtSec / 3600.0;
        return Math.floor(before * 10) != Math.floor(counted * 10);
    }

    // ---------------- items and status ----------------

    public synchronized Item item(String id) {
        for (Item i : items) if (i.id.equals(id)) return i;
        return null;
    }

    public synchronized Item addItem(String name, int miles, int months) {
        Item i = new Item("c" + (nextId++), name, miles, months, "", "");
        i.custom = true;
        items.add(i);
        return i;
    }

    public synchronized void removeItem(String id) {
        Item i = item(id);
        if (i == null) return;
        if (i.custom) items.remove(i); else i.hidden = true;
    }

    /** Items not hidden, in schedule order. */
    public synchronized List<Item> visible() {
        List<Item> out = new ArrayList<>();
        for (Item i : items) if (!i.hidden) out.add(i);
        return out;
    }

    public synchronized Record lastRecord(String itemId) {
        Record best = null;
        for (Record r : records)
            if (r.itemId.equals(itemId) && (best == null || r.miles > best.miles
                    || (r.miles == best.miles && r.date.compareTo(best.date) > 0))) best = r;
        return best;
    }

    public synchronized Due due(Item it, LocalDate today) {
        Due d = new Due();
        Record last = lastRecord(it.id);
        d.last = last;
        if (last == null || it.miles <= 0) {
            d.label = last == null ? "not logged yet" : "no interval";
            return d;
        }
        double dueAt = last.miles + it.miles;
        d.snoozed = it.snoozeTo > odometer();
        if (d.snoozed) dueAt = Math.max(dueAt, it.snoozeTo);
        double left = dueAt - odometer();
        d.milesLeft = left;
        d.fraction = Math.max(0, Math.min(1, 1 - left / it.miles));
        boolean red = left < 0, yellow = left <= it.miles * YELLOW_FRACTION;
        if (it.months > 0 && last.date.length() > 0) {
            try {
                LocalDate due = LocalDate.parse(last.date).plusMonths(it.months);
                d.daysLeft = (int) ChronoUnit.DAYS.between(today, due);
                if (!d.snoozed) {
                    if (d.daysLeft < 0) red = true;
                    if (d.daysLeft <= YELLOW_DAYS) yellow = true;
                    double f = 1 - d.daysLeft / (it.months * 30.4);
                    d.fraction = Math.max(d.fraction, Math.max(0, Math.min(1, f)));
                }
            } catch (RuntimeException e) {
                // a bad date: months are ignored
            }
        }
        d.status = red ? Status.RED : yellow ? Status.YELLOW : Status.GREEN;
        if (red) {
            if (left < 0) d.label = String.format(Locale.US, "%,d mi over", Math.round(-left));
            else d.label = String.format(Locale.US, "%,d days over", -d.daysLeft);
        } else if (d.daysLeft != null && d.status == Status.YELLOW && d.daysLeft <= YELLOW_DAYS && left > it.miles * YELLOW_FRACTION) {
            d.label = d.daysLeft + " days";
        } else if (d.daysLeft != null && d.status == Status.YELLOW) {
            d.label = String.format(Locale.US, "%,d mi / %d days", Math.round(left), d.daysLeft);
        } else {
            d.label = String.format(Locale.US, "%,d mi", Math.round(left));
        }
        return d;
    }

    /** "Every 3,000 mi or 3 months". */
    public static String every(Item it) {
        String s = "Every " + String.format(Locale.US, "%,d", it.miles) + " mi";
        if (it.months > 0) s += " or " + it.months + " months";
        return s;
    }

    /** Miles left to the oil change, or null when it is hidden, not logged, or the odometer is not set. */
    public synchronized Double oilMilesLeft(LocalDate today) {
        Item it = item(OIL);
        if (it == null || it.hidden || !odoSet) return null;
        return due(it, today).milesLeft;
    }

    // ---------------- records, snooze, reminders ----------------

    /** Logs a job done; its reminder and snooze start again. */
    public synchronized Record log(String itemId, LocalDate date, double miles, String notes, double cost) {
        Record r = new Record();
        r.id = "r" + (nextId++);
        r.itemId = itemId == null ? "" : itemId; r.date = date.toString(); r.miles = miles;
        r.notes = notes == null ? "" : notes; r.cost = cost;
        records.add(r);
        Item it = item(r.itemId);
        if (it != null) { it.snoozeTo = 0; it.alerted = false; }
        return r;
    }

    public synchronized void deleteRecord(String id) { records.removeIf(r -> r.id.equals(id)); }

    public synchronized Record record(String id) {
        for (Record r : records) if (r.id.equals(id)) return r;
        return null;
    }

    /** Newest first (by date, then miles). */
    public synchronized List<Record> newestFirst() {
        List<Record> out = new ArrayList<>(records);
        out.sort(Comparator.comparing((Record r) -> r.date).thenComparingDouble(r -> r.miles).reversed());
        return out;
    }

    public synchronized void snooze(String itemId) {
        Item it = item(itemId);
        if (it == null) return;
        it.snoozeTo = odometer() + SNOOZE_MILES;
        it.alerted = false;
    }

    /** Names of items that are red now and have not been announced yet; each is marked announced (one note, then quiet). */
    public synchronized List<String> takeAlerts(LocalDate today) {
        List<String> out = new ArrayList<>();
        if (!odoSet) return out;
        for (Item it : items) {
            if (it.hidden || it.alerted) continue;
            if (due(it, today).status == Status.RED) { it.alerted = true; out.add(it.name); }
        }
        return out;
    }

    // ---------------- issues ----------------

    public synchronized Issue addIssue(String title, String notes, LocalDate date, String logs, String codes) {
        Issue s = new Issue();
        s.id = "s" + (nextId++);
        s.title = title; s.notes = notes; s.date = date.toString(); s.logs = logs; s.codes = codes;
        issues.add(s);
        return s;
    }

    public synchronized void deleteIssue(String id) { issues.removeIf(s -> s.id.equals(id)); }

    public synchronized Issue issue(String id) {
        for (Issue s : issues) if (s.id.equals(id)) return s;
        return null;
    }

    public synchronized int openIssues() {
        int n = 0;
        for (Issue s : issues) if (s.open) n++;
        return n;
    }

    // ---------------- text form ----------------

    static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : (s == null ? "" : s).toCharArray()) {
            if (c == '\\') b.append("\\\\"); else if (c == '\t') b.append("\\t"); else if (c == '\n') b.append("\\n");
            else if (c == '\r') { /* dropped */ } else b.append(c);
        }
        return b.toString();
    }

    static String unesc(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 't' ? '\t' : n == 'n' ? '\n' : n);
            } else b.append(c);
        }
        return b.toString();
    }

    private static String num(double d) { return String.format(Locale.US, "%.3f", d); }

    public synchronized String format() {
        StringBuilder b = new StringBuilder("v1\n");
        b.append("O\t").append(odoSet ? 1 : 0).append('\t').append(num(base)).append('\t').append(esc(baseDate)).append('\t')
                .append(num(counted)).append('\t').append(nextId).append('\n');
        for (Item i : items)
            b.append("I\t").append(esc(i.id)).append('\t').append(esc(i.name)).append('\t').append(i.miles).append('\t').append(i.months)
                    .append('\t').append(i.hidden ? 1 : 0).append('\t').append(esc(i.note)).append('\t').append(esc(i.howTo))
                    .append('\t').append(num(i.snoozeTo)).append('\t').append(i.alerted ? 1 : 0).append('\t').append(i.custom ? 1 : 0).append('\n');
        for (Record r : records)
            b.append("R\t").append(esc(r.id)).append('\t').append(esc(r.itemId)).append('\t').append(esc(r.date)).append('\t')
                    .append(num(r.miles)).append('\t').append(esc(r.notes)).append('\t').append(num(r.cost)).append('\n');
        for (Issue s : issues)
            b.append("S\t").append(esc(s.id)).append('\t').append(esc(s.title)).append('\t').append(esc(s.notes)).append('\t')
                    .append(esc(s.date)).append('\t').append(s.open ? 1 : 0).append('\t').append(esc(s.logs)).append('\t').append(esc(s.codes)).append('\n');
        return b.toString();
    }

    /** Reads the saved text; a damaged line is skipped, a damaged whole starts fresh with the factory items. */
    public static MaintSchedule parse(String text) { return parse(text, Vehicle.JEEP); }

    public static MaintSchedule parse(String text, Vehicle v) {
        MaintSchedule m = new MaintSchedule(v);
        if (text == null || !text.startsWith("v1\n")) return m;
        for (String line : text.split("\n")) {
            String[] f = line.split("\t", -1);
            try {
                switch (f[0]) {
                    case "O":
                        m.odoSet = "1".equals(f[1]); m.base = Double.parseDouble(f[2]); m.baseDate = unesc(f[3]);
                        m.counted = Double.parseDouble(f[4]); m.nextId = Math.max(1, Integer.parseInt(f[5]));
                        break;
                    case "I": {
                        String id = unesc(f[1]);
                        Item it = m.item(id);
                        if (it == null) { it = new Item(id, "", 0, 0, "", ""); m.items.add(it); }
                        it.name = unesc(f[2]); it.miles = Integer.parseInt(f[3]); it.months = Integer.parseInt(f[4]);
                        it.hidden = "1".equals(f[5]); it.note = unesc(f[6]); it.howTo = unesc(f[7]);
                        if (m.vehicle == Vehicle.JEEP && !"1".equals(f[10]) && oldHowTo(it.howTo))
                            for (Item def : defaults()) if (def.id.equals(id)) it.howTo = def.howTo;
                        it.snoozeTo = Double.parseDouble(f[8]); it.alerted = "1".equals(f[9]); it.custom = "1".equals(f[10]);
                        break;
                    }
                    case "R": {
                        Record r = new Record();
                        r.id = unesc(f[1]); r.itemId = unesc(f[2]); r.date = unesc(f[3]); r.miles = Double.parseDouble(f[4]);
                        r.notes = unesc(f[5]); r.cost = Double.parseDouble(f[6]);
                        m.records.add(r);
                        break;
                    }
                    case "S": {
                        Issue s = new Issue();
                        s.id = unesc(f[1]); s.title = unesc(f[2]); s.notes = unesc(f[3]); s.date = unesc(f[4]);
                        s.open = "1".equals(f[5]); s.logs = unesc(f[6]); s.codes = unesc(f[7]);
                        m.issues.add(s);
                        break;
                    }
                    default:
                        break;
                }
            } catch (RuntimeException e) {
                // skip the damaged line
            }
        }
        return m;
    }

    // ---------------- CSV for the Log tab ----------------

    static String csv(String s) {
        String t = s == null ? "" : s.replace("\r", "").replace("\n", " ");
        return t.contains(",") || t.contains("\"") ? "\"" + t.replace("\"", "\"\"") + "\"" : t;
    }

    /** All service records, newest first: date, odometer, item, notes, cost. */
    public synchronized String csv() {
        StringBuilder b = new StringBuilder("date,odometer_mi,item,parts_notes,cost\n");
        for (Record r : newestFirst()) {
            Item it = item(r.itemId);
            b.append(csv(r.date)).append(',').append(Math.round(r.miles)).append(',').append(csv(it == null ? "Other" : it.name))
                    .append(',').append(csv(r.notes)).append(',')
                    .append(r.cost >= 0 ? String.format(Locale.US, "%.2f", r.cost) : "").append('\n');
        }
        return b.toString();
    }
}
