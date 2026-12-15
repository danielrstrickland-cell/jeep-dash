package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Governor pressure of the 46RE / 42RE automatic (Jeep only, reads only). The engine computer closes a loop on it
 * (docs/sci-decode-3.md section 1): SCI diagnostic reads {@code 14 52} (target, RAM $81F), {@code 14 53} (actual,
 * $48B) and {@code 14 54} (error, $48A, a signed byte). Each answers {@code 14 <id> <byte>}. The slope from a count to
 * psi cannot be worked out from the flash alone (it needs a bench reading at a known pressure), so the gauges are in raw
 * counts and the drive log gets the raw counts. {@link #psiPerCount} is the hook for the slope: once it is set, the panel
 * shows psi too. Exactly these three frames are asked ({@link Protocols#EXTRA_READS}), at the slow speed, one a second,
 * and only while one of the gauges is on screen.
 */
public final class GovPressure {
    private GovPressure() { }

    public static final String TARGET = "gov_target", ACTUAL = "gov_actual", ERROR = "gov_error", PANEL = "gov_panel";
    public static final String FRAME_TARGET = "61 04 00 02 14 52 01", FRAME_ACTUAL = "61 04 00 02 14 53 01", FRAME_ERROR = "61 04 00 02 14 54 01";
    public static final long STALE_MS = 30_000;

    /**
     * Calibration hook: psi per raw count, NaN until a bench reading gives it. When set, {@link #psi} and the panel use
     * it. Never set from guesses.
     */
    public static volatile double psiPerCount = Double.NaN;
    /** Counts at zero psi (the sender's offset), used with {@link #psiPerCount}. */
    public static volatile double zeroCounts = 0;

    /** The three frames this module may send, in the order they are read. */
    public static List<String> frames() {
        List<String> l = new ArrayList<>();
        l.add(FRAME_TARGET);
        l.add(FRAME_ACTUAL);
        l.add(FRAME_ERROR);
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

    /** Takes the reply to one of the three frames; true when it was for that frame and made sense. */
    public static boolean apply(String frame, byte[] reply, LiveValues v, long now) {
        if (reply == null || reply.length < 3 || (reply[0] & 0xff) != 0x14) return false;
        int raw = reply[2] & 0xff;
        String id = frame.equals(FRAME_TARGET) ? TARGET : frame.equals(FRAME_ACTUAL) ? ACTUAL : ERROR;
        v.putAnswer(id, reply);
        if (frame.equals(FRAME_TARGET) && (reply[1] & 0xff) == 0x52) v.put(TARGET, raw, now);
        else if (frame.equals(FRAME_ACTUAL) && (reply[1] & 0xff) == 0x53) v.put(ACTUAL, raw, now);
        else if (frame.equals(FRAME_ERROR) && (reply[1] & 0xff) == 0x54) v.put(ERROR, raw >= 128 ? raw - 256 : raw, now);
        else return false;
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
        if (e != null) d.line(String.format(Locale.US, "error %+d counts (the computer's own figure)", Math.round(e)));
        Double pa = a == null ? null : psi(a), pt = t == null ? null : psi(t);
        if (pa != null) d.line(String.format(Locale.US, "actual %.0f psi%s", pa, pt == null ? "" : String.format(Locale.US, ", target %.0f psi", pt)));
        else d.line("raw counts: psi slope not known yet");
        return d;
    }
}
