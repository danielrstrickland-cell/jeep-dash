package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Governor pressure of the 44RE / 46RE family (Jeep only, reads only). The engine computer closes a loop on it: SCI
 * diagnostic reads {@code 14 53} (target, what it asks for, RAM $48B) and {@code 14 54} (actual, RAM $48A: the sensor
 * less its zero, corrected for fluid temperature). Each answers {@code 14 <id> <byte>}, 0 to 255 counts. The error is
 * target less actual, worked out here the way the computer does it. {@code 14 52} is only the sensor's zero ($81F) and
 * is not read. (Until Dec 30 2026 52, 53 and 54 were wrongly taken for target, actual and error; docs/trans-log.md.)
 * The slope from a count to psi needs a gauge reading at a known pressure, so everything is in raw counts;
 * {@link #psiPerCount} is the hook for it. Read one a second while a gauge is on screen, and slowly for the drive log
 * otherwise ({@link TransLog}).
 */
public final class GovPressure {
    private GovPressure() { }

    public static final String TARGET = "gov_target", ACTUAL = "gov_actual", ERROR = "gov_error", PANEL = "gov_panel";
    public static final String FRAME_TARGET = "61 04 00 02 14 53 01", FRAME_ACTUAL = "61 04 00 02 14 54 01";
    public static final long STALE_MS = 30_000;
    /** Target and actual read further apart than this are not compared: the pressure has moved in between. */
    static final long PAIR_MS = 1500;

    /**
     * Calibration hook: psi per raw count, NaN until a bench reading gives it. When set, {@link #psi} and the panel use
     * it. Never set from guesses.
     */
    public static volatile double psiPerCount = Double.NaN;
    /** Counts at zero psi (the sender's offset), used with {@link #psiPerCount}. */
    public static volatile double zeroCounts = 0;

    /** The two frames this module may send, in the order they are read. */
    public static List<String> frames() {
        List<String> l = new ArrayList<>();
        l.add(FRAME_TARGET);
        l.add(FRAME_ACTUAL);
        return Collections.unmodifiableList(l);
    }

    public static boolean owns(String id) {
        return id.equals(TARGET) || id.equals(ACTUAL) || id.equals(ERROR) || id.equals(PANEL);
    }

    /** True when the gauge (or the value) is one of ours that has to be read from the car. */
    public static boolean wanted(java.util.Collection<String> ids) {
        for (String id : ids) if (owns(id)) return true;
        return false;
    }

    /** psi for a raw count once calibrated, else null. */
    public static Double psi(double counts) {
        double k = psiPerCount;
        return Double.isNaN(k) ? null : (counts - zeroCounts) * k;
    }

    /** Takes the reply to one of the two frames; true when it was for that frame and made sense. */
    public static boolean apply(String frame, byte[] reply, LiveValues v, long now) {
        if (reply == null || reply.length < 3 || (reply[0] & 0xff) != 0x14) return false;
        boolean target = frame.equals(FRAME_TARGET);
        if ((reply[1] & 0xff) != (target ? 0x53 : 0x54)) return false;
        String id = target ? TARGET : ACTUAL;
        v.put(id, reply[2] & 0xff, now);
        v.putAnswer(id, reply);
        Long other = v.timeOf(target ? ACTUAL : TARGET);
        if (other != null && now - other <= PAIR_MS) v.put(ERROR, v.get(TARGET, now) - v.get(ACTUAL, now), now);
        else v.remove(ERROR);
        return true;
    }

    /** The panel: actual against target in raw counts and the error; null when neither actual nor target has a reading. */
    public static PanelData panel(LiveValues v, long now) {
        Double t = v.get(TARGET, now), a = v.get(ACTUAL, now), e = v.get(ERROR, now);
        if (t == null && a == null) return null;
        PanelData d = new PanelData(PanelData.Kind.TEXT);
        d.head = a == null ? "target " + Math.round(t) : String.format(Locale.US, "%d raw", Math.round(a));
        if (t != null) d.line("target " + Math.round(t) + " counts");
        if (a != null) d.line("actual " + Math.round(a) + " counts");
        if (e != null) d.line(String.format(Locale.US, "error %+d counts (target less actual)", Math.round(e)));
        Double pa = a == null ? null : psi(a), pt = t == null ? null : psi(t);
        if (pa != null) d.line(String.format(Locale.US, "actual %.0f psi%s", pa, pt == null ? "" : String.format(Locale.US, ", target %.0f psi", pt)));
        else d.line("raw counts: psi slope not known yet");
        return d;
    }
}
