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
 * A recording follows a {@link Plan}: the transmission plan above, the wide plan (every unmapped F4 id in turn, to find the ones that
 * change at all), or one section of what a wide drive saw change.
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
            default: {
                LabSource s = LabSource.parse(key);
                if (s == null || s.kind != LabSource.Kind.F4 || ram(s.addr) < 0) return "";
                String hint = traceHint(s.addr);
                return String.format(Locale.US, hint.isEmpty() ? "unmapped ($%X)" : "unmapped ($%X) flash trace: " + hint, ram(s.addr));
            }
        }
    }

    /** RAM address behind each F4 id 00 to EF, from the pointer table at 0xEE4D of the stock flash (docs/sci-decode-2.md); FFFF = none. */
    private static final String RAM = "FFFF0888088F0A1E0A1F0A200169016A016B016C005C005D013A013B01100174036103620036080300AF036600A80046009D080401340038003A036700A7004C004E004400460306030708AE004A02B802B902BA02BB0285028702B602B7044904D504D504D504D504D501210122069004D504D5036005E9010C035F081108E606EE0112017B09380293029402950296003C003E02A4009800990A1902DE082008210824082508280829082C082D083008310834083508C808C908CA08CB08CC08CD04D5090109020903090409050906090709080909090A090B090C090D090E09170918091908080889088A088B088C088D088E01380139091C091D091E091F0920092109220923092409250926092709280929093209330934010D041C041D0809080A04D504D502E102E2004802A603640363049F04A0080B091A0935090F0910092A092B06710672066F04D504D5091109120913091409150916092C092D092E092F0930093101BD00B501B306AE01B401B501B60822082308260827082A082B082E082F083208330836083701D401D501D601D701D801D901DA01DB01DC01DD083801E901EA06050A1803D308A008CE08CF08D008D108D208D306CE04CF05130652047008BA08390A1B004004D50A1A04D504D504D5017C0116005704D5";
    /** The placeholder byte ($4D5) the computer answers for ids it has no value behind: it only flips 0F and F0. */
    static final int DEAD_RAM = 0x4D5;
    /** The section sizes the owner can pick: 6 (each value about every 3 s) or 12 (about every 6 s, half the drives). */
    public static final int[] SECTION_SIZES = {6, 12};

    /**
     * What the trace of the stock flash already says about an F4 id (docs/sci-decode-2.md, sci-decode-3.md; "likely" there unless a
     * dash value confirms it): a hint for the report, to be confirmed by a recording. Not every id has one.
     */
    private static final String[] TRACE = {
            "0A=engine speed", "0C=vehicle speed", "0E=switch bits: run/crank and PN and brake and A/C request", "0F=battery voltage",
            "10=battery temp sensor volts (x5/255)", "11=batt/ambient temp", "12=throttle sensor V", "13=minimum throttle volts (x5/255)",
            "14=calculated throttle volts (x5/255)", "15=coolant sensor V", "16=coolant temp", "17=map sensor V",
            "18=map kpa", "19=baro kpa", "1B=o2 upstream V", "1D=intake air sensor volts (x5/255)",
            "1E=iat temp", "1F=knock sensor V", "21=cruise switch volts (x5/255)", "27=injector pw",
            "29=injector pulse word 2 (/256 ms)", "2B=ltft", "2D=adaptive fuel word", "2F=spark advance",
            "35=target idle", "37=target iac steps", "38=front O2 volts", "3A=charging voltage target",
            "3B=cruise set speed (x0.5 mph)", "3C=sensor-fault and loop flags", "3D=composite input/output state", "3E=actual iac steps",
            "3F=rear O2 volts", "40=output driver bits: ASD and fuel pump relays", "41=bit field", "42=bit field",
            "43=adaptive cell id", "44=stft", "48=rear O2 volts", "4A=closed loop timer",
            "4B=time from start", "4E=bit field", "4F=raw crank/cam timer capture", "50=raw crank/cam timer capture",
            "51=raw crank/cam timer capture", "52=raw crank/cam timer capture", "53=raw crank/cam timer capture", "54=raw crank/cam timer capture",
            "55=raw crank/cam timer capture", "56=raw crank/cam timer capture", "57=raw crank/cam timer capture", "58=raw crank/cam timer capture",
            "59=raw crank/cam timer capture", "5A=raw crank/cam timer capture", "60=raw crank/cam timer capture", "7A=counter word",
            "8D=bit field", "8E=counter word", "96=rear O2 volts (x5/255)", "9A=coolant-derived temperature model (A-64 C)",
            "9B=trans temp MODELED", "A3=bit field", "A4=bit field", "B4=knock system working byte",
            "B5=knock bit field", "BB=raw crank/cam timer capture", "BC=raw crank/cam timer capture", "BD=raw crank/cam timer capture",
            "BE=raw crank/cam timer capture", "BF=raw crank/cam timer capture", "C0=raw crank/cam timer capture", "C1=raw crank/cam timer capture",
            "C2=raw crank/cam timer capture", "C3=raw crank/cam timer capture", "C4=raw crank/cam timer capture", "C5=raw crank/cam timer capture",
            "C6=raw crank/cam timer capture", "D4=trans shift and solenoid flags", "D5=run-state bit field", "D6=lockup and running flags",
            "D7=bit field", "DE=fuel level sender V", "DF=fuel level working byte", "E0=fuel working byte",
            "E2=word: A/D or idle motor related", "E3=engine load", "E6=input bits", "E8=bit field",
            "EE=word 57",
    };

    /** The flash trace's hint for an F4 id, or "". */
    public static String traceHint(int f4Id) {
        String k = String.format(Locale.US, "%02X=", f4Id);
        for (String t : TRACE) if (t.startsWith(k)) return t.substring(3);
        return "";
    }

    /** The RAM address an F4 id reads, or -1. */
    public static int ram(int f4Id) {
        if (f4Id < 0 || f4Id * 4 + 4 > RAM.length()) return -1;
        int a = Integer.parseInt(RAM.substring(f4Id * 4, f4Id * 4 + 4), 16);
        return a == 0xFFFF ? -1 : a;
    }

    /**
     * The dash value that sits closest in the computer's memory to this F4 id, within {@code within} bytes: "Engine RPM, 2 bytes away",
     * or "" when none is near. A hint only: neighbours in memory often belong to one system.
     */
    public static String neighbour(int f4Id, int within) {
        int at = ram(f4Id);
        if (at < 0) return "";
        Param best = null;
        int bestD = Integer.MAX_VALUE;
        for (Param p : Catalog.jeepAll()) {
            if (p.sciIds == null) continue;
            for (int id : p.sciIds) {
                int d = Math.abs(ram(id) - at);
                if (ram(id) >= 0 && id != f4Id && d < bestD) { bestD = d; best = p; }
            }
        }
        return best == null || bestD > within ? "" : best.name + ", " + bestD + (bestD == 1 ? " byte away" : " bytes away");
    }

    /** Every F4 id no dash value is decoded from and that is not a placeholder: what the wide drive records, in id order. */
    public static List<LabSource> unmapped() {
        Set<Integer> known = Catalog.jeepSciIds();
        List<LabSource> out = new ArrayList<>();
        for (int id = 1; id <= Protocols.LAST_F4_ID; id++)
            if (!known.contains(id) && ram(id) >= 0 && ram(id) != DEAD_RAM) out.add(LabSource.of(LabSource.Kind.F4, id));
        return out;
    }

    /**
     * The sections: the sources a wide drive saw change ({@code movingKeys}, as {@link TransSniffReport#changed} lists them), put in
     * the order of their RAM address, since neighbours in memory usually belong to one system, and cut into groups of
     * {@code size} (one of {@link #SECTION_SIZES}).
     */
    public static List<List<LabSource>> sections(java.util.Collection<String> movingKeys, int size) {
        size = Math.max(1, size);
        List<LabSource> l = new ArrayList<>();
        for (String k : movingKeys) {
            LabSource s = LabSource.parse(k);
            if (s != null && s.kind == LabSource.Kind.F4 && !l.contains(s)) l.add(s);
        }
        l.sort((a, b) -> ram(a.addr) != ram(b.addr) ? Integer.compare(ram(a.addr), ram(b.addr)) : Integer.compare(a.addr, b.addr));
        List<List<LabSource>> out = new ArrayList<>();
        for (int i = 0; i < l.size(); i += size) out.add(new ArrayList<>(l.subList(i, Math.min(l.size(), i + size))));
        return out;
    }

    /** What one recording reads: {@code every} each round, then one of {@code rotate}. {@code tag} goes in the file name. */
    public static final class Plan {
        public final String title, tag;
        final List<LabSource> every, rotate;
        Plan(String title, String tag, List<LabSource> every, List<LabSource> rotate) { this.title = title; this.tag = tag; this.every = every; this.rotate = rotate; }

        /** The transmission plan: the two bit fields every round, nine others in turn. */
        public static Plan trans() {
            List<LabSource> e = new ArrayList<>(), r = new ArrayList<>();
            for (String k : EVERY) e.add(LabSource.parse(k));
            for (String k : ROTATE) r.add(LabSource.parse(k));
            return new Plan("Trans", "trans-sniff", e, r);
        }

        /** Every unmapped value in turn: each about every minute and a half, to find the ones that change at all. */
        public static Plan wide() { return new Plan("Wide", "sniff-wide", new ArrayList<>(), unmapped()); }

        /** Section {@code n} (from 1) of {@link #sections}; null when there is no such section. */
        public static Plan section(int n, java.util.Collection<String> movingKeys, int size) {
            List<List<LabSource>> all = sections(movingKeys, size);
            if (n < 1 || n > all.size()) return null;
            return new Plan("Section " + n + " of " + all.size(), "sniff-section-" + n + "of" + all.size(), new ArrayList<>(), all.get(n - 1));
        }

        public List<LabSource> sources() {
            List<LabSource> l = new ArrayList<>(every);
            l.addAll(rotate);
            return l;
        }

        /** Seconds between two reads of one of the rotating values. */
        public double secondsPerValue() { return rotate.size() * (every.size() + 1) * GAP_MS / 1000.0; }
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
        out.add("coolant");
        return out;
    }

    /** One answer with the readings beside it (null = not read lately). */
    public static final class Row {
        public final long tMs;
        public final LabSource source;
        public final byte[] data;
        public final Double rpm, mph, throttle, mapKpa, coolant;
        Row(long tMs, LabSource source, byte[] data, Double rpm, Double mph, Double throttle, Double mapKpa, Double coolant) {
            this.tMs = tMs; this.source = source; this.data = data; this.rpm = rpm; this.mph = mph; this.throttle = throttle; this.mapKpa = mapKpa; this.coolant = coolant;
        }
    }

    private Plan plan = Plan.trans();
    private final List<Row> rows = new ArrayList<>();
    private boolean running;
    private long startMs, startWall, nextAt, lastAnswerMs, endMs;
    private double topRpmPerMph;
    private int slot, turn, asked;
    private String ended = "";

    /** Starts a fresh recording. {@code learnedTop} = the car's own engine rpm per mph in top gear with the converter locked, or 0 when not learned yet. */
    public synchronized void start(long now, long wallMs, double learnedTop) { start(now, wallMs, learnedTop, Plan.trans()); }

    public synchronized void start(long now, long wallMs, double learnedTop, Plan p) {
        plan = p;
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
        if (!running || !onSci || now < nextAt || plan.rotate.isEmpty()) return null;
        nextAt = now + GAP_MS;
        asked++;
        int s = slot++ % (plan.every.size() + 1);
        return s < plan.every.size() ? plan.every.get(s) : plan.rotate.get(turn++ % plan.rotate.size());
    }

    /** Takes an answer ({@code data} null = none came back) with the latest readings. */
    public synchronized void record(LabSource s, byte[] data, long now, Double rpm, Double mph, Double throttle, Double mapKpa, Double coolant) {
        if (!running || data == null || data.length == 0) return;
        lastAnswerMs = now;
        rows.add(new Row(now - startMs, s, data, rpm, mph, throttle, mapKpa, coolant));
    }

    /** Ends the recording; the rows stay until the next start. */
    public synchronized void stop(long now, String why) {
        if (!running) return;
        running = false;
        endMs = now;
        ended = why == null ? "" : why;
    }

    public synchronized int size() { return rows.size(); }
    public synchronized Plan plan() { return plan; }
    public synchronized long startWall() { return startWall; }
    public synchronized String ended() { return ended; }

    /** "Recording 12:40 · 1,430 answers of 1,502 asked", or how the last one ended. */
    public synchronized String status(long now) {
        long ms = (running ? now : endMs) - startMs;
        String t = String.format(Locale.US, "%d:%02d", ms / 60000, ms / 1000 % 60);
        if (running) return String.format(Locale.US, plan.title + ": recording %s · %,d answers of %,d asked", t, rows.size(), asked);
        if (startMs == 0 && rows.isEmpty()) return "Not recording";
        return String.format(Locale.US, plan.title + ": stopped after %s (%s) · %,d answers", t, ended.isEmpty() ? "Stop" : ended, rows.size());
    }

    public static String fileName(Vehicle v, long wallMs, TimeZone tz, String ext) { return fileName(v, "trans-sniff", wallMs, tz, ext); }

    public static String fileName(Vehicle v, String tag, long wallMs, TimeZone tz, String ext) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
        f.setTimeZone(tz);
        return LogNames.named(v, tag + "-" + f.format(new Date(wallMs)) + "." + ext);
    }

    public static final String HEADER = "time_ms,source,what,hex,value,rpm,speed,throttle,map_kpa,coolant,top_rpm_per_mph,vehicle";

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
                    .append(num(r.mapKpa, 1)).append(',').append(num(r.coolant, 0)).append(',').append(top).append(',').append(tag).append('\n');
        }
        return sb.toString();
    }

    private static String num(Double d, int places) { return d == null ? "" : String.format(Locale.US, "%." + places + "f", d); }
}
