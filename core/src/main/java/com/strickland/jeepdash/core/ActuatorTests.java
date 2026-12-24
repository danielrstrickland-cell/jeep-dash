package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Diagnostic tests the dash may ask the Jeep's engine computer (JTEC 56041519AE) to run, for diagnosis
 * only, as the owner asked on 2026-12-11. Each test is a fixed pair of frames, a start and a release, and
 * nothing else can be sent this way ({@link #isTestFrame}). None of them writes the computer's memory.
 *
 * <p>Two kinds, both checked against the disassembled code of the owner's own engine computer
 * (docs/actuator-tests.md):
 * <ul>
 * <li>SCI 13: the DRB actuator tests. Engine off only: the computer stops the test itself as soon as it sees
 * crank pulses. Released with 13 00.</li>
 * <li>SCI 25: running overrides. Item 01 is the purge solenoid (01 fully on, 02 off), items 05 to 0c switch
 * one injector off (value 02). The computer only takes an injector override warm, stopped and running, checks
 * that on every pass, and drops the override on its own after a short time unless it is asked again. Value 00
 * hands the output back.</li>
 * </ul>
 */
public final class ActuatorTests {
    private ActuatorTests() { }

    /** When a test may run. */
    public enum When { ENGINE_OFF, IDLING }

    /** One test: what it does, its start and release frames, and how long it may last. */
    public static final class Test {
        public final String id, name, watch;
        public final When when;
        public final int command, item, value, seconds;

        Test(String id, String name, When when, int command, int item, int value, int seconds, String watch) {
            this.id = id; this.name = name; this.when = when; this.command = command;
            this.item = item; this.value = value; this.seconds = seconds; this.watch = watch;
        }

        /** Asked again on every pass while it runs: the engine computer drops a running override on its own. */
        public boolean resend() { return command == 0x25; }

        public String start() {
            return command == 0x13 ? String.format(Locale.US, "61 04 00 02 13 %02x 01", item)
                    : String.format(Locale.US, "61 04 00 03 25 %02x %02x 01", item, value);
        }

        /** Hands the output back to the engine computer. */
        public String release() {
            return command == 0x13 ? "61 04 00 02 13 00 01" : String.format(Locale.US, "61 04 00 03 25 %02x 00 01", item);
        }
    }

    /** Injector order: SCI 13 mode for each cylinder 1 to 8 (from the computer's mode table at 0xF3E7). */
    static final int[] KOEO_INJECTOR_MODES = {0x04, 0x05, 0x06, 0x1d, 0x1e, 0x1f, 0x25, 0x26};

    private static final Map<String, Test> BY_ID = new LinkedHashMap<>();
    static {
        for (int cyl = 1; cyl <= 8; cyl++) {
            add(new Test("cyl" + cyl + "_off", "Cylinder " + cyl + " injector off", When.IDLING, 0x25, 0x04 + cyl, 0x02, 10,
                    "rpm drop vs the other cylinders; a small drop means a weak cylinder or a leaking injector"));
        }
        add(new Test("purge_off", "Purge valve held shut", When.IDLING, 0x25, 0x01, 0x02, 10,
                "short-term trim: rising toward 0 means purge vapor was making it rich"));
        add(new Test("purge_open", "Purge valve fully open", When.IDLING, 0x25, 0x01, 0x01, 10,
                "short-term trim and rpm: a big rich swing means a loaded charcoal canister"));
        add(new Test("koeo_purge", "Purge valve click", When.ENGINE_OFF, 0x13, 0x0b, 0, 5,
                "listen for the valve clicking"));
        add(new Test("koeo_iac", "Idle air motor", When.ENGINE_OFF, 0x13, 0x07, 0, 5,
                "listen at the throttle body for the motor stepping"));
        add(new Test("koeo_pump", "Fuel pump relay", When.ENGINE_OFF, 0x13, 0x33, 0, 10,
                "fuel gauge on the rail: pressure, then how well it holds after the test stops"));
    }

    private static void add(Test t) { BY_ID.put(t.id, t); }

    public static List<Test> all() { return Collections.unmodifiableList(new ArrayList<>(BY_ID.values())); }

    public static Test byId(String id) { return BY_ID.get(id); }

    private static final Set<String> FRAMES = new HashSet<>();
    static {
        for (Test t : BY_ID.values()) { FRAMES.add(t.start()); FRAMES.add(t.release()); }
    }

    /** True only for the exact start and release frames of the tests above. */
    public static boolean isTestFrame(byte[] inner) {
        return inner != null && FRAMES.contains(Hex.str(inner));
    }

    // ---- what the engine computer answers ----

    public enum Answer { RUNNING, RELEASED, REFUSED, NO_ANSWER }

    /**
     * SCI 13 answers 13 &lt;mode&gt; &lt;mode&gt; while a test runs and a different second byte when the mode is not
     * available; 13 00 00 once stopped. SCI 25 answers 25 &lt;item&gt; &lt;value&gt; &lt;value&gt; when taken, and the
     * value's complement when refused.
     */
    public static Answer answer(Test t, boolean release, byte[] r) {
        if (r == null || r.length < 3) return Answer.NO_ANSWER;
        if (t.command == 0x25 && (r[0] & 0xff) != t.command) {
            // The real PCM answers 25 commands as item, value, value, value with no 25 in front
            // (12/17 captures: 05 02 02 02 taken, 05 00 00 00 released).
            byte[] with = new byte[r.length + 1];
            with[0] = 0x25;
            System.arraycopy(r, 0, with, 1, r.length);
            r = with;
        }
        if ((r[0] & 0xff) != t.command) return Answer.NO_ANSWER;
        if (t.command == 0x13) {
            int mode = r[1] & 0xff, echo = r[2] & 0xff;
            if (release) return mode == 0 ? Answer.RELEASED : Answer.NO_ANSWER;
            return mode == t.item && echo == t.item ? Answer.RUNNING : Answer.REFUSED;
        }
        if (r.length < 4 || (r[1] & 0xff) != t.item) return Answer.NO_ANSWER;
        int want = release ? 0 : t.value, got = r[r.length - 1] & 0xff;
        if (got == want) return release ? Answer.RELEASED : Answer.RUNNING;
        return Answer.REFUSED;
    }

    // ---- the dash's own safeties, on top of the engine computer's ----

    /** Limits for tests on a running engine. */
    public static final double IDLE_MIN_RPM = 500, IDLE_MAX_RPM = 1300, MIN_COOLANT_F = 175, MAX_COOLANT_F = 230;
    /** Readings missed in a row before a test is stopped. */
    public static final int MAX_MISSES = 2;

    /** The readings the checks use; null where a reading did not come back. */
    public static final class Snapshot {
        public final Double rpm, coolantF, mph;
        public Snapshot(Double rpm, Double coolantF, Double mph) { this.rpm = rpm; this.coolantF = coolantF; this.mph = mph; }
    }

    /** Why a test may not start now, in plain words; null when it may. */
    public static String blocker(Test t, Snapshot s, boolean parkConfirmed) {
        if (s == null || s.rpm == null) return "The engine computer is not answering.";
        if (s.mph == null) return "Vehicle speed did not come back.";
        if (s.mph > 0.5) return "The Jeep is moving.";
        if (t.when == When.ENGINE_OFF) {
            return s.rpm > 0 ? "Engine-off test: switch the engine off, key on." : null;
        }
        if (!parkConfirmed) return "Confirm the shifter is in Park.";
        if (s.rpm < IDLE_MIN_RPM) return "The engine is not running.";
        if (s.rpm > IDLE_MAX_RPM) return String.format(Locale.US, "Let it settle to idle (%.0f rpm now).", s.rpm);
        if (s.coolantF == null) return "Coolant temperature did not come back.";
        if (s.coolantF < MIN_COOLANT_F) return String.format(Locale.US, "Warm it up first (coolant %.0f°F, needs %.0f).", s.coolantF, MIN_COOLANT_F);
        if (s.coolantF > MAX_COOLANT_F) return String.format(Locale.US, "Coolant is %.0f°F; let it cool below %.0f.", s.coolantF, MAX_COOLANT_F);
        return null;
    }

    /** Why a running test must stop now; null to carry on. */
    public static String abort(Test t, Snapshot s, long elapsedMs, int misses) {
        if (misses >= MAX_MISSES) return "Readings stopped coming back.";
        if (elapsedMs >= t.seconds * 1000L) return "Time is up.";
        if (s == null || s.rpm == null) return null;          // one miss: carry on, counted by the caller
        if (s.mph != null && s.mph > 0.5) return "The Jeep moved.";
        if (t.when == When.ENGINE_OFF) return s.rpm > 0 ? "The engine turned." : null;
        if (s.rpm < IDLE_MIN_RPM) return String.format(Locale.US, "Rpm fell to %.0f.", s.rpm);
        if (s.rpm > IDLE_MAX_RPM + 200) return String.format(Locale.US, "Rpm rose to %.0f.", s.rpm);
        if (s.coolantF != null && s.coolantF > MAX_COOLANT_F + 5) return String.format(Locale.US, "Coolant reached %.0f°F.", s.coolantF);
        return null;
    }

    /** True when the stop reason is the normal end of the test. */
    public static boolean ranItsTime(String reason) { return "Time is up.".equals(reason); }
}
