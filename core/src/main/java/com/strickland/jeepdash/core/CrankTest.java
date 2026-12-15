package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * Cranking test (Jeep only, reads only). A crank is seen when the engine speed reads 1 to {@link #CRANK_RPM} after the
 * engine was stopped, or the socket volts drop more than {@link #DIP_V} under their resting level to under {@link #DIP_TO_V}
 * with the engine not running. While it lasts the link asks the dongle for the socket volts as fast as it answers (see
 * {@code PollRunner#setCranking}). The lowest volts seen (socket volts and the engine computer's battery volts) and the time from
 * the first sign of cranking to the first engine speed over {@link #STARTED_RPM} are kept as the "last start". A crank with no
 * start is kept as such ("no start") after {@link #QUIET_MS} without a sign of cranking. Nothing is estimated.
 */
public final class CrankTest {
    public static final String PANEL = "crank_last";
    public static final double CRANK_RPM = 400, STARTED_RPM = 500, DIP_V = 1.0, DIP_TO_V = 11.5;
    public static final long QUIET_MS = 4_000, MAX_MS = 20_000;
    /** Cranking volts at or under this are low for a healthy battery and starter (the usual load-test floor, 9.6 V); under 10.2 is worth a look. */
    public static final double BAD_V = 9.6, WARN_V = 10.2;

    /** One finished start. {@code secs} is NaN when the engine did not start. */
    public static final class Result {
        public final long wallMs;
        public final double lowVolts, secs;
        public Result(long wallMs, double lowVolts, double secs) { this.wallMs = wallMs; this.lowVolts = lowVolts; this.secs = secs; }
        public boolean started() { return !Double.isNaN(secs); }

        public String text() {
            String v = Double.isNaN(lowVolts) ? "volts not read" : String.format(Locale.US, "%.1f V", lowVolts);
            return "Last start: " + v + ", " + (started() ? String.format(Locale.US, "%.1f s", secs) : "no start");
        }

        public String line() { return wallMs + "," + (Double.isNaN(lowVolts) ? "-" : String.format(Locale.US, "%.2f", lowVolts)) + "," + (Double.isNaN(secs) ? "-" : String.format(Locale.US, "%.2f", secs)); }
    }

    public static Result parse(String s) {
        try {
            String[] f = s.trim().split(",");
            if (f.length != 3) return null;
            return new Result(Long.parseLong(f[0]), "-".equals(f[1]) ? Double.NaN : Double.parseDouble(f[1]), "-".equals(f[2]) ? Double.NaN : Double.parseDouble(f[2]));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private boolean off = true, cranking;
    private long startAt, lastSignAt, lastRpmAt = -1, lastSockAt = -1, lastBattAt = -1;
    private double low = Double.NaN, rest = Double.NaN;
    private Result last;

    public CrankTest(Result last) { this.last = last; }

    public CrankTest() { this(null); }

    /** True while a crank is being timed: the link reads the socket volts at full speed. */
    public synchronized boolean cranking() { return cranking; }

    public synchronized Result last() { return last; }

    private void lowest(double v) { if (Double.isNaN(low) || v < low) low = v; }

    /**
     * Call at every tick (about ten a second) with the live readings; only a reading not seen before counts. Returns the
     * result the moment a crank ends, else null.
     */
    public synchronized Result feed(LiveValues v, long now, long wallMs) {
        Double rpm = v.get("rpm", now), sock = v.get(Catalog.SOCKET_V, now), batt = v.get("batt_v", now);
        Long rpmAt = v.timeOf("rpm"), sockAt = v.timeOf(Catalog.SOCKET_V), battAt = v.timeOf("batt_v");
        boolean newRpm = rpm != null && rpmAt != null && rpmAt != lastRpmAt;
        boolean newSock = sock != null && sockAt != null && sockAt != lastSockAt;
        boolean newBatt = batt != null && battAt != null && battAt != lastBattAt;
        if (newRpm) lastRpmAt = rpmAt;
        if (newSock) lastSockAt = sockAt;
        if (newBatt) lastBattAt = battAt;
        Result done = null;
        if (newRpm) {
            if (rpm >= CRANK_RPM && !cranking) off = false;                  // running: not off until it reads zero again
            else if (rpm < 1 && !cranking) off = true;
        }
        if (!cranking) {
            boolean dip = newSock && !Double.isNaN(rest) && sock < rest - DIP_V && sock < DIP_TO_V && (rpm == null || rpm < CRANK_RPM);
            if (newSock && !dip) rest = Double.isNaN(rest) ? sock : rest + (sock - rest) * 0.3;
            boolean sign = (newRpm && off && rpm >= 1 && rpm < CRANK_RPM) || dip;
            if (!sign) return null;
            cranking = true;
            startAt = lastSignAt = newRpm && off && rpm >= 1 && rpm < CRANK_RPM ? rpmAt : dip ? sockAt : now;
            low = Double.NaN;
        }
        // cranking
        if (newSock) { lowest(sock); if (Double.isNaN(rest) || sock < rest - DIP_V / 2) lastSignAt = Math.max(lastSignAt, sockAt); }
        if (newBatt) lowest(batt);
        if (newRpm && rpm >= 1 && rpm < CRANK_RPM) lastSignAt = Math.max(lastSignAt, rpmAt);
        if (newRpm && rpm >= STARTED_RPM) {
            done = end(wallMs, (rpmAt - startAt) / 1000.0);
        } else if (now - lastSignAt > QUIET_MS || now - startAt > MAX_MS) {
            done = end(wallMs, Double.NaN);
        }
        return done;
    }

    private Result end(long wallMs, double secs) {
        Result r = new Result(wallMs, low, secs);
        last = r;
        cranking = false;
        off = Double.isNaN(secs) ? true : false;
        low = Double.NaN;
        return r;
    }

    /** The text gauge: the last start. Null before one. */
    public synchronized PanelData panel() {
        Result r = last;
        if (r == null) return null;
        PanelData d = new PanelData(PanelData.Kind.TEXT);
        d.head = r.text();
        d.level = !r.started() ? PanelData.BAD : Double.isNaN(r.lowVolts) ? PanelData.PLAIN : r.lowVolts < BAD_V ? PanelData.BAD : r.lowVolts < WARN_V ? PanelData.WARN : PanelData.GOOD;
        d.line(Double.isNaN(r.lowVolts) ? "no volts read while cranking" : String.format(Locale.US, "lowest volts while cranking %.1f V", r.lowVolts));
        d.line(r.started() ? String.format(Locale.US, "%.1f s from first crank to over %.0f rpm", r.secs, STARTED_RPM) : "engine speed never passed " + (int) STARTED_RPM + " rpm");
        d.line("a healthy battery and starter keep cranking volts over " + BAD_V + " V");
        return d;
    }
}
