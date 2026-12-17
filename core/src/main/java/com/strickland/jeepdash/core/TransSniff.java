package com.strickland.jeepdash.core;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * The trans sniff drive (Lab, Jeep only, reads only): a recording that keeps asking the engine computer for the few values that
 * may carry transmission state while the owner drives, with engine speed, road speed and throttle beside each answer, so
 * {@link TransSniffReport} can match bits against shifts and converter lockup afterwards. The 1998 5.9 computer runs the
 * transmission itself and exports no gear number (docs/sci-decode-2.md), so the two bit fields it does export are read most often:
 * F4 d4 ($605, shift and solenoid flags) and F4 d6 ($3D3, lockup flags). The rest take turns in the third slot. Every source is a
 * {@link LabSource}, so every frame is one {@link Protocols#allowedLab} accepts: no write, no test, no override.
 * Unlike the Lab's watch list it does not need the screen: it runs until Stop, {@link #MAX_MS}, or {@link #SILENT_MS} without an
 * answer (key off). Fed by the link thread, read by the screen: every method is synchronized.
 */
public final class TransSniff {
    /** One read about every 0.45 s, in between the normal live-data reads: d4 and d6 each about every 1.4 s. */
    public static final long GAP_MS = 450, MAX_MS = 90 * 60_000L, SILENT_MS = 5 * 60_000L;
    public static final int MAX_ROWS = 15000;

    /** Read every round: the two transmission bit fields. */
    static final String[] EVERY = {"F4:D4", "F4:D6"};
    /** One of these per round, in turn. */
    static final String[] ROTATE = {"F4:26", "14:52", "F4:0E", "14:53", "F4:3C", "14:54", "F4:E6", "F4:3B", "F4:21"};

    /** What each source is thought to be, from the flash decode (docs/sci-decode-2.md, sci-decode-3.md); written to the file. */
    public static String what(String key) {
        switch (key) {
            case "F4:D4": return "trans shift and solenoid flags ($605)";
            case "F4:D6": return "lockup and running flags ($3D3)";
            case "F4:26": return "governor pressure sensor raw ($4A)";
            case "14:52": return "governor pressure target ($81F)";
            case "14:53": return "governor pressure actual ($48B)";
            case "14:54": return "governor pressure error ($48A)";
            case "F4:0E": return "switches 1: park/neutral and brake ($110)";
            case "F4:3C": return "switches 2 ($10C)";
            case "F4:E6": return "input bits ($40)";
            case "F4:3B": return "cruise set speed or governor duty ($5E9)";
            case "F4:21": return "cruise switch volts or trans input ($44)";
            default: return "";
        }
    }

    /** Every source the recording may read, the two bit fields first. */
    public static List<LabSource> sources() {
        List<LabSource> l = new ArrayList<>();
        for (String k : EVERY) l.add(LabSource.parse(k));
        for (String k : ROTATE) l.add(LabSource.parse(k));
        return l;
    }

    /** Engine speed, road speed, throttle and manifold pressure are read all through a recording, whichever screen is in front. */
    public static Set<String> withInputs(Set<String> ids, boolean running) {
        if (!running) return ids;
        Set<String> out = new LinkedHashSet<>(ids);
        out.add("rpm");
        out.add("speed");
        out.add("throttle");
        out.add("map_kpa");
        return out;
    }

    /** One answer with the readings beside it (null = not read lately). */
    public static final class Row {
        public final long tMs;
        public final LabSource source;
        public final byte[] data;
        public final Double rpm, mph, throttle, mapKpa;
        Row(long tMs, LabSource source, byte[] data, Double rpm, Double mph, Double throttle, Double mapKpa) {
            this.tMs = tMs; this.source = source; this.data = data; this.rpm = rpm; this.mph = mph; this.throttle = throttle; this.mapKpa = mapKpa;
        }
    }

    private final List<LabSource> every = new ArrayList<>(), rotate = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private boolean running;
    private long startMs, startWall, nextAt, lastAnswerMs, endMs;
    private double topRpmPerMph;
    private int slot, turn, asked;
    private String ended = "";

    public TransSniff() {
        for (String k : EVERY) every.add(LabSource.parse(k));
        for (String k : ROTATE) rotate.add(LabSource.parse(k));
    }

    /** Starts a fresh recording. {@code learnedTop} = the car's own engine rpm per mph in top gear with the converter locked, or 0 when not learned yet. */
    public synchronized void start(long now, long wallMs, double learnedTop) {
        rows.clear();
        running = true;
        startMs = now;
        startWall = wallMs;
        nextAt = now;
        lastAnswerMs = now;
        topRpmPerMph = learnedTop;
        slot = 0;
        turn = 0;
        asked = 0;
        ended = "";
    }

    public synchronized boolean running() { return running; }

    /** Why it must end now, or null to carry on: the time limit, the row limit, or the engine computer silent (key off). */
    public synchronized String due(long now) {
        if (!running) return null;
        if (now - startMs >= MAX_MS) return "90 minute limit";
        if (rows.size() >= MAX_ROWS) return "recording full";
        if (now - lastAnswerMs >= SILENT_MS) return "engine computer silent for 5 minutes";
        return null;
    }

    /** The source to read now, or null. Nothing while live data is on the generic line (it does not carry these). */
    public synchronized LabSource next(long now, boolean onSci) {
        if (!running || !onSci || now < nextAt) return null;
        nextAt = now + GAP_MS;
        asked++;
        int s = slot++ % (every.size() + 1);
        return s < every.size() ? every.get(s) : rotate.get(turn++ % rotate.size());
    }

    /** Takes an answer ({@code data} null = none came back) with the latest readings. */
    public synchronized void record(LabSource s, byte[] data, long now, Double rpm, Double mph, Double throttle, Double mapKpa) {
        if (!running || data == null || data.length == 0) return;
        lastAnswerMs = now;
        rows.add(new Row(now - startMs, s, data, rpm, mph, throttle, mapKpa));
    }

    /** Ends the recording; the rows stay until the next start. */
    public synchronized void stop(long now, String why) {
        if (!running) return;
        running = false;
        endMs = now;
        ended = why == null ? "" : why;
    }

    public synchronized int size() { return rows.size(); }
    public synchronized long startWall() { return startWall; }
    public synchronized String ended() { return ended; }

    /** "Recording 12:40 · 1,430 answers of 1,502 asked", or how the last one ended. */
    public synchronized String status(long now) {
        long ms = (running ? now : endMs) - startMs;
        String t = String.format(Locale.US, "%d:%02d", ms / 60000, ms / 1000 % 60);
        if (running) return String.format(Locale.US, "Recording %s · %,d answers of %,d asked", t, rows.size(), asked);
        if (startMs == 0 && rows.isEmpty()) return "Not recording";
        return String.format(Locale.US, "Stopped after %s (%s) · %,d answers", t, ended.isEmpty() ? "Stop" : ended, rows.size());
    }

    public static String fileName(Vehicle v, long wallMs, TimeZone tz, String ext) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
        f.setTimeZone(tz);
        return LogNames.named(v, "trans-sniff-" + f.format(new Date(wallMs)) + "." + ext);
    }

    public static final String HEADER = "time_ms,source,what,hex,value,rpm,speed,throttle,map_kpa,top_rpm_per_mph,vehicle";

    /** One line per answer. {@code value} is the first data byte; {@code top_rpm_per_mph} is the learned gearing the report works the gear out with (blank = not learned). */
    public synchronized String csv(Vehicle v) {
        StringBuilder sb = new StringBuilder(rows.size() * 64 + 128).append(HEADER).append('\n');
        String top = topRpmPerMph > 0 ? String.format(Locale.US, "%.3f", topRpmPerMph) : "";
        String tag = (v == null ? Vehicle.JEEP : v).logTag();
        for (Row r : rows) {
            String key = r.source.key();
            sb.append(r.tMs).append(',').append(key).append(',').append(what(key)).append(',')
                    .append(Hex.str(r.data).toUpperCase(Locale.US)).append(',').append(r.data[0] & 0xff).append(',')
                    .append(num(r.rpm, 1)).append(',').append(num(r.mph, 2)).append(',').append(num(r.throttle, 1)).append(',')
                    .append(num(r.mapKpa, 1)).append(',').append(top).append(',').append(tag).append('\n');
        }
        return sb.toString();
    }

    private static String num(Double d, int places) { return d == null ? "" : String.format(Locale.US, "%." + places + "f", d); }
}
