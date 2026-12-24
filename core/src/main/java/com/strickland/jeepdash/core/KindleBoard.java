package com.strickland.jeepdash.core;

import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * The Kindle status board (the built-in web page for the 2012 Paperwhite's old browser, and the same board as a PNG).
 * One data model ({@link Data}) holds only readings and records the app really has; anything it does not have stays
 * null and is shown as "—", never worked out or guessed. {@link #board} turns the data into the board's words, and
 * {@link #html}, {@link #json} and the PNG painter in the app all draw from those same words. No Android here.
 */
public final class KindleBoard {
    private KindleBoard() { }

    public static final String DASH = "—";
    public static final String TITLE = "'97 GRAND CHEROKEE 5.9";
    public static final int PORT = 8080;
    public static final int RUNNING_REFRESH_S = 60, PARKED_REFRESH_S = 300, MIN_REFRESH_S = 15, MAX_REFRESH_S = 3600;
    /** Running volts under this (the alternator is not charging, see ParkedDrain.RUNNING_V) count as a warning on a drive. */
    public static final double LOW_RUN_V = ParkedDrain.RUNNING_V;
    /** The most open codes listed; the rest are counted. */
    public static final int MAX_CODES = 4;

    /** One open code as the board shows it. */
    public static final class OpenCode {
        public final String label, text;
        public final int reads;
        public OpenCode(String label, String text, int reads) { this.label = label; this.text = text; this.reads = reads; }
    }

    /** One maintenance item coming due. */
    public static final class Next {
        public final String name, label;
        public Next(String name, String label) { this.name = name; this.label = label; }
    }

    /** What the app knows right now. A null (or NaN) field is something it does not have. */
    public static final class Data {
        public String title = TITLE;
        public boolean connected, running;
        public long nowMs;
        public TimeZone tz = TimeZone.getDefault();
        /** When the engine last stopped (end of the newest stored drive); null when no drive is stored. */
        public Long parkedSinceMs;
        public Double liveVolts;
        public Double parkedVolts;
        public Long parkedVoltsAtMs;
        public Double oilMilesLeft, oilDueAt, odometer;
        /** Why the oil line has no number ("Not logged yet", "Odometer not set"); null when it has one. */
        public String oilNote;
        /** null = the codes were never read; empty = read, none stored. */
        public List<OpenCode> codes;
        public Long codesReadAtMs;
        public JeepDriveReport lastDrive;
        /** Not stored per drive today: stay null (shown as the dash) until a real source exists. */
        public Double lastDriveMaxCoolantF, lastDriveIdleStft;
        public List<Next> next = new ArrayList<>();
        /** A stall (or a stop that was not plainly the key) in the last 12 hours, as board lines; null = none. Shown in place of Next up. */
        public List<String> stallAlert;
        public int refreshSeconds = PARKED_REFRESH_S;
    }

    /** The board's words, section by section; the HTML, the PNG and the JSON all use these. */
    public static final class Board {
        public String title, sub;
        public String batteryLabel, batteryNote, batteryValue;
        public String oilNote, oilValue, odoValue;
        public String codesLabel;
        public List<String> codeLines = new ArrayList<>();
        public String driveLabel;
        public List<String> driveLines = new ArrayList<>();
        public List<String> nextLines = new ArrayList<>();
        /** Non-empty = the box under the drive says STALL CAUGHT and these lines, and Next up gives way to it. */
        public List<String> alertLines = new ArrayList<>();
        public String footerLeft, footerRight;
    }

    // ---------------- filling the model from stored data ----------------

    /** Odometer, oil change and the next two items, from the maintenance tracker. */
    public static void fillMaint(Data d, MaintSchedule m, LocalDate today) {
        if (m.odometerSet()) d.odometer = m.odometer();
        MaintSchedule.Item oil = m.item(MaintSchedule.OIL);
        if (oil == null || oil.hidden) {
            d.oilNote = "Not tracked";
        } else if (!m.odometerSet()) {
            d.oilNote = "Odometer not set";
        } else {
            MaintSchedule.Due due = m.due(oil, today);
            if (due.milesLeft == null) {
                d.oilNote = due.last == null ? "Not logged yet" : "No interval";
            } else {
                d.oilMilesLeft = due.milesLeft;
                d.oilDueAt = m.odometer() + due.milesLeft;
            }
        }
        List<Object[]> known = new ArrayList<>();
        for (MaintSchedule.Item it : m.visible()) {
            if (it.id.equals(MaintSchedule.OIL) || !m.odometerSet()) continue;
            MaintSchedule.Due due = m.due(it, today);
            if (due.milesLeft != null) known.add(new Object[]{it, due});
        }
        known.sort((a, b) -> Double.compare(((MaintSchedule.Due) a[1]).milesLeft, ((MaintSchedule.Due) b[1]).milesLeft));
        for (int i = 0; i < Math.min(2, known.size()); i++)
            d.next.add(new Next(((MaintSchedule.Item) known.get(i)[0]).name, ((MaintSchedule.Due) known.get(i)[1]).label));
    }

    /**
     * The codes standing now: the list from the newest read ({@code lastRead}, see {@link #lastReadText}); null or
     * unreadable text means the codes were never read. {@code history} supplies how many reads each code has been in.
     */
    public static void fillCodes(Data d, CodeHistory history, String lastRead) {
        long[] at = new long[1];
        List<Integer> open = parseLastRead(lastRead, at);
        if (open == null) return;
        d.codesReadAtMs = at[0];
        d.codes = new ArrayList<>();
        for (int raw : open) {
            SciCodes.Code c = SciCodes.describe(raw);
            int reads = 0;
            if (history != null) for (CodeHistory.Entry e : history.entries()) if (e.code == raw) reads = e.reads;
            d.codes.add(new OpenCode(c.label(), c.text, reads));
        }
    }

    /** What the app stores after each code read: "wallMs code,code" (nothing after the time when none were stored). */
    public static String lastReadText(long wallMs, List<Integer> codes) {
        StringBuilder sb = new StringBuilder().append(wallMs).append(' ');
        boolean first = true;
        for (int c : new java.util.LinkedHashSet<>(codes)) {
            if (!first) sb.append(',');
            first = false;
            sb.append(c);
        }
        return sb.toString();
    }

    /** The codes in {@link #lastReadText}, with its time in {@code at[0]}; null when the text is missing or damaged. */
    public static List<Integer> parseLastRead(String text, long[] at) {
        if (text == null) return null;
        try {
            String t = text.trim();
            int sp = t.indexOf(' ');
            String time = sp < 0 ? t : t.substring(0, sp);
            at[0] = Long.parseLong(time);
            List<Integer> out = new ArrayList<>();
            if (sp >= 0) for (String p : t.substring(sp + 1).trim().split(",")) if (!p.isEmpty()) out.add(Integer.parseInt(p.trim()));
            return out;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The newest stored drive and when it ended (parked since then). */
    public static void fillDrive(Data d, List<JeepDriveReport> newestFirst) {
        if (newestFirst == null || newestFirst.isEmpty()) return;
        d.lastDrive = newestFirst.get(0);
        JeepDriveReport r = d.lastDrive;
        if (!Double.isNaN(r.maxCoolantF)) d.lastDriveMaxCoolantF = r.maxCoolantF;
        if (!Double.isNaN(r.idleStft)) d.lastDriveIdleStft = r.idleStft;
        if (!Double.isNaN(r.minutes)) d.parkedSinceMs = r.startMs + Math.round(r.minutes * 60_000.0);
    }

    // ---------------- choices ----------------

    /** Seconds between page refreshes: the running setting while the engine runs or the link is live, else the parked one. */
    public static int refreshSeconds(boolean runningOrConnected, int runningSetting, int parkedSetting) {
        return clampRefresh(runningOrConnected ? runningSetting : parkedSetting, runningOrConnected ? RUNNING_REFRESH_S : PARKED_REFRESH_S);
    }

    static int clampRefresh(int s, int dflt) {
        if (s <= 0) return dflt;
        return Math.max(MIN_REFRESH_S, Math.min(MAX_REFRESH_S, s));
    }

    /** "Parked 2 h 14 m", or "Parked" with no time known. */
    public static String parkedText(Long sinceMs, long nowMs) {
        if (sinceMs == null || nowMs < sinceMs) return "Parked " + DASH;
        long m = (nowMs - sinceMs) / 60_000L;
        return "Parked " + (m / 60) + " h " + (m % 60) + " m";
    }

    static String every(int s) {
        if (s % 60 == 0) return s / 60 + " min";
        if (s < 60) return s + " s";
        return String.format(Locale.US, "%d min %d s", s / 60, s % 60);
    }

    private static String volts(Double v) { return v == null || v.isNaN() ? DASH : String.format(Locale.US, "%.2f V", v); }

    private static String miles(Double v) { return v == null || v.isNaN() ? DASH : String.format(Locale.US, "%,d", Math.round(v)); }

    private static String clock(long ms, TimeZone tz) {
        SimpleDateFormat f = new SimpleDateFormat("h:mm a", Locale.US);
        f.setTimeZone(tz);
        return f.format(new Date(ms));
    }

    private static String dayClock(long ms, TimeZone tz) {
        SimpleDateFormat f = new SimpleDateFormat("MMM d, h:mm a", Locale.US);
        f.setTimeZone(tz);
        return f.format(new Date(ms));
    }

    /** A percent with a real minus sign, e.g. "+6.0%" or "−4.1%". */
    private static String pct(double v) {
        String s = String.format(Locale.US, "%+.1f%%", v);
        return s.replace('-', '−');
    }

    // ---------------- the board's words ----------------

    public static Board board(Data d) {
        Board b = new Board();
        b.title = d.title;
        b.sub = d.running ? "Running" : parkedText(d.parkedSinceMs, d.nowMs);

        if (d.connected && d.liveVolts != null) {
            b.batteryLabel = "Battery";
            b.batteryNote = d.running ? "Live, engine running" : "Live";
            b.batteryValue = volts(d.liveVolts);
        } else {
            b.batteryLabel = "Battery (parked)";
            b.batteryNote = d.parkedVolts != null && d.parkedVoltsAtMs != null
                    ? "Ignition-off reading, " + dayClock(d.parkedVoltsAtMs, d.tz) : "No ignition-off reading yet";
            b.batteryValue = volts(d.parkedVolts);
        }

        if (d.oilMilesLeft != null) {
            long left = Math.round(d.oilMilesLeft);
            b.oilValue = left >= 0 ? String.format(Locale.US, "%,d mi", left) : String.format(Locale.US, "%,d mi over", -left);
            b.oilNote = "Due at " + miles(d.oilDueAt) + " mi";
        } else {
            b.oilValue = DASH;
            b.oilNote = d.oilNote == null ? "Not known" : d.oilNote;
        }
        b.odoValue = miles(d.odometer);

        if (d.codes == null) {
            b.codesLabel = "OPEN CODES";
            b.codeLines.add(DASH);
        } else if (d.codes.isEmpty()) {
            b.codesLabel = "OPEN CODES";
            b.codeLines.add("No open codes");
        } else {
            b.codesLabel = d.codes.size() + (d.codes.size() == 1 ? " OPEN CODE" : " OPEN CODES");
            for (int i = 0; i < Math.min(MAX_CODES, d.codes.size()); i++) {
                OpenCode c = d.codes.get(i);
                b.codeLines.add(c.label + "  " + c.text + (c.reads > 0 ? " · in " + c.reads + (c.reads == 1 ? " read" : " reads") : ""));
            }
            if (d.codes.size() > MAX_CODES) b.codeLines.add("+ " + (d.codes.size() - MAX_CODES) + " more");
        }
        if (d.codesReadAtMs != null) b.codeLines.add("Last read " + dayClock(d.codesReadAtMs, d.tz));

        JeepDriveReport r = d.lastDrive;
        if (r == null) {
            b.driveLabel = "Last drive";
            b.driveLines.add(DASH);
        } else {
            b.driveLabel = "Last drive · " + dayClock(r.startMs, d.tz);
            String mi = Double.isNaN(r.miles) ? DASH : String.format(Locale.US, "%.1f mi", r.miles);
            String min = Double.isNaN(r.minutes) ? DASH : Math.round(r.minutes) + " min";
            String cool = d.lastDriveMaxCoolantF == null ? DASH : Math.round(d.lastDriveMaxCoolantF) + "°F";
            b.driveLines.add(mi + " · " + min + " · max coolant " + cool);
            String stft = d.lastDriveIdleStft == null ? DASH : pct(d.lastDriveIdleStft);
            String ltft = Double.isNaN(r.idleLtft) ? DASH : pct(r.idleLtft);
            String stalls = r.stalls == 0 ? "no stalls" : r.stalls + (r.stalls == 1 ? " stall" : " stalls");
            b.driveLines.add("Idle STFT " + stft + " · LTFT " + ltft + " · " + stalls);
            String warn;
            if (Double.isNaN(r.minVolts)) warn = "warnings " + DASH;
            else warn = r.minVolts < LOW_RUN_V ? "low charging volts" : "no warnings";
            b.driveLines.add("Min volts " + (Double.isNaN(r.minVolts) ? DASH : String.format(Locale.US, "%.1f", r.minVolts))
                    + " running · " + warn);
        }

        if (d.next.isEmpty()) b.nextLines.add(DASH);
        else for (Next n : d.next) b.nextLines.add(n.name + " · " + n.label);
        if (d.stallAlert != null) b.alertLines.addAll(d.stallAlert);

        b.footerLeft = "Updated " + clock(d.nowMs, d.tz);
        b.footerRight = "Refreshes every " + every(d.refreshSeconds);
        return b;
    }

    // ---------------- the page ----------------

    static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '&') b.append("&amp;"); else if (c == '<') b.append("&lt;"); else if (c == '>') b.append("&gt;");
            else if (c == '"') b.append("&quot;"); else b.append(c);
        }
        return b.toString();
    }

    private static final String CSS =
            "body{margin:0;background:#fff;color:#000;font-family:Helvetica,Arial,sans-serif}"
            + ".wrap{width:678px;padding:34px 40px 24px 40px}"
            + "h1{font:bold 40px Helvetica,Arial,sans-serif;margin:0;letter-spacing:1px}"
            + ".sub{font:22px Helvetica,Arial,sans-serif;margin-top:4px}"
            + "hr{border:0;border-top:4px solid #000;margin:20px 0 0 0;height:0}"
            + "table.row{width:100%;border-collapse:collapse;border-bottom:2px solid #000}"
            + "table.row td{padding:13px 0;vertical-align:middle}"
            + ".lab{font:bold 26px Helvetica,Arial,sans-serif}"
            + ".val{font:bold 48px Helvetica,Arial,sans-serif;text-align:right;white-space:nowrap}"
            + ".note{font:22px Helvetica,Arial,sans-serif;margin-top:4px}"
            + ".box{border:4px solid #000;padding:14px 18px;margin-top:16px}"
            + ".inv{background:#000;color:#fff;padding:2px 10px}"
            + ".txt{font:26px Helvetica,Arial,sans-serif;line-height:1.5;margin-top:8px}"
            + ".foot{width:678px;margin-top:16px;font:20px Helvetica,Arial,sans-serif}"
            + ".foot td{padding:0}";

    private static void row(StringBuilder h, String label, String note, String val) {
        h.append("<table class=\"row\"><tr><td><div class=\"lab\">").append(esc(label)).append("</div>");
        if (note != null) h.append("<div class=\"note\">").append(esc(note)).append("</div>");
        h.append("</td><td class=\"val\">").append(esc(val)).append("</td></tr></table>\n");
    }

    private static void lines(StringBuilder h, List<String> ls) {
        h.append("<div class=\"txt\">");
        for (int i = 0; i < ls.size(); i++) {
            if (i > 0) h.append("<br>");
            h.append(esc(ls.get(i)));
        }
        h.append("</div>");
    }

    /** The page: plain HTML with no script, tables for layout (the Paperwhite's browser predates flexbox), black on white. */
    public static String html(Data d) {
        Board b = board(d);
        StringBuilder h = new StringBuilder(4096);
        h.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta http-equiv=\"refresh\" content=\"")
                .append(d.refreshSeconds).append("\"><title>").append(esc(b.title)).append("</title><style>").append(CSS)
                .append("</style></head><body><div class=\"wrap\">\n");
        h.append("<h1>").append(esc(b.title)).append("</h1><div class=\"sub\">").append(esc(b.sub)).append("</div><hr>\n");
        row(h, b.batteryLabel, b.batteryNote, b.batteryValue);
        row(h, "Oil change", b.oilNote, b.oilValue);
        row(h, "Odometer", null, b.odoValue);
        h.append("<div class=\"box\"><div class=\"lab\"><span class=\"inv\">").append(esc(b.codesLabel)).append("</span></div>");
        lines(h, b.codeLines);
        h.append("</div>\n<div class=\"box\"><div class=\"lab\">").append(esc(b.driveLabel)).append("</div>");
        lines(h, b.driveLines);
        if (!b.alertLines.isEmpty()) {
            h.append("</div>\n<div class=\"box\"><div class=\"lab\"><span class=\"inv\">STALL CAUGHT</span></div>");
            lines(h, b.alertLines);
        }
        else {
            h.append("</div>\n<div class=\"box\"><div class=\"lab\">Next up</div>");
            lines(h, b.nextLines);
        }
        h.append("</div>\n<table class=\"foot\"><tr><td>").append(esc(b.footerLeft)).append("</td><td style=\"text-align:right\">")
                .append(esc(b.footerRight)).append("</td></tr></table>\n</div></body></html>\n");
        return h.toString();
    }

    // ---------------- the data as JSON ----------------

    private static Object num(Double v) { return v == null || v.isNaN() ? null : v; }

    public static String json(Data d) {
        Board b = board(d);
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("title", b.title);
        o.put("state", d.running ? "running" : "parked");
        o.put("connected", d.connected);
        o.put("parkedSinceMs", d.parkedSinceMs);
        o.put("updatedMs", d.nowMs);
        o.put("refreshSeconds", d.refreshSeconds);
        Map<String, Object> bat = new LinkedHashMap<>();
        boolean live = d.connected && d.liveVolts != null;
        bat.put("live", live);
        bat.put("volts", num(live ? d.liveVolts : d.parkedVolts));
        bat.put("readingAtMs", live ? null : d.parkedVoltsAtMs);
        o.put("battery", bat);
        Map<String, Object> oil = new LinkedHashMap<>();
        oil.put("milesLeft", num(d.oilMilesLeft));
        oil.put("dueAtOdometer", num(d.oilDueAt));
        oil.put("note", d.oilMilesLeft == null ? b.oilNote : null);
        o.put("oil", oil);
        o.put("odometer", num(d.odometer));
        Map<String, Object> codes = new LinkedHashMap<>();
        codes.put("read", d.codes != null);
        codes.put("readAtMs", d.codesReadAtMs);
        List<Object> cl = new ArrayList<>();
        if (d.codes != null) for (OpenCode c : d.codes) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", c.label);
            m.put("text", c.text);
            m.put("reads", c.reads);
            cl.add(m);
        }
        codes.put("open", d.codes == null ? null : cl);
        o.put("codes", codes);
        JeepDriveReport r = d.lastDrive;
        if (r == null) {
            o.put("lastDrive", null);
        } else {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("startMs", r.startMs);
            m.put("miles", num(r.miles));
            m.put("minutes", num(r.minutes));
            m.put("maxCoolantF", num(d.lastDriveMaxCoolantF));
            m.put("idleStftPct", num(d.lastDriveIdleStft));
            m.put("idleLtftPct", num(r.idleLtft));
            m.put("stalls", r.stalls);
            m.put("minRunningVolts", num(r.minVolts));
            o.put("lastDrive", m);
        }
        List<Object> nx = new ArrayList<>();
        for (Next n : d.next) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("item", n.name);
            m.put("left", n.label);
            nx.add(m);
        }
        o.put("nextUp", nx);
        if (d.stallAlert != null) o.put("stallAlert", d.stallAlert);
        return Json.write(o);
    }
}
