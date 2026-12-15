package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The engine tools (release 5, "Engine tools (changes settings for a while)"): the first things the dash may WRITE to the
 * Jeep's engine computer (JTEC 56041519AE) besides clearing codes. Each is a fixed frame from the disassembly decode
 * (docs/sci-decode-2.md) and none can run until the owner has (a) passed "Check computer matches backup" in this key cycle
 * ({@link ToolGate}) and (b) read and accepted a prompt that names exactly what will be sent ({@link Request}).
 *
 * <ul>
 * <li>Set idle: {@code 19 <n>}, n = rpm / 8. The computer holds it for 64 service passes, then drops it, and drops it at key-off.
 * There is no release command in the decode, so "give back" is to stop asking.</li>
 * <li>Reset learned values: {@code 23 02} (learned fuel trim) and {@code 23 03} (idle-air learn). Never {@code 23 01}, the broad clear.</li>
 * <li>Key-on, engine-off relay tests: {@code 13 <mode>}: ASD relay 0A and the coil outputs 01, 02, 03, 23, 24. Released with {@code 13 00}.</li>
 * </ul>
 *
 * <p>Never sent, whatever asks: {@code 24} (queues an EEPROM write), {@code 28}, {@code 29} (RAM writes), {@code 2C} (the seed-key
 * unlock) and {@code 23} with any sub-function but 02 and 03 ({@link #forbidden}). The frames of this list are separate from
 * {@link Protocols#allowed}: live data and the scans can never send them; only the tools runner asks {@link Protocols#allowedTools}.
 * Skipped on purpose: SCI 25 12 (the "O2 heater" override), whose decode names no engine-off guard.
 */
public final class EngineTools {
    private EngineTools() { }

    public enum Kind { IDLE, RESET, RELAY }

    /** One tool. {@code item} is the 23 sub-function or the 13 mode; the idle tool has no fixed frame (it takes a rpm). */
    public static final class Tool {
        public final String id, name, what;
        public final Kind kind;
        public final int command, item, seconds;

        Tool(String id, String name, Kind kind, int command, int item, int seconds, String what) {
            this.id = id; this.name = name; this.kind = kind; this.command = command; this.item = item;
            this.seconds = seconds; this.what = what;
        }

        /** The one frame of a reset or relay tool; null for idle. */
        public String frame() {
            if (kind == Kind.IDLE) return null;
            return String.format(Locale.US, "61 04 00 02 %02x %02x 01", command, item);
        }

        /** Stops a relay test (13 00); null for the others. */
        public String release() { return kind == Kind.RELAY ? RELEASE : null; }

        /** A stand-in {@link ActuatorTests.Test} so the existing checks and answer reading apply unchanged. */
        ActuatorTests.Test probe() {
            switch (kind) {
                case IDLE: return new ActuatorTests.Test(id, name, ActuatorTests.When.IDLING, 0x19, 0, 0, seconds, what);
                case RELAY: return new ActuatorTests.Test(id, name, ActuatorTests.When.ENGINE_OFF, 0x13, item, 0, seconds, what);
                default: return new ActuatorTests.Test(id, name, ActuatorTests.When.ENGINE_OFF, command, item, 0, seconds, what);
            }
        }
    }

    public static final String RELEASE = "61 04 00 02 13 00 01";

    // ---- set idle ----
    public static final int IDLE_MIN_RPM = 600, IDLE_MAX_RPM = 1100, IDLE_STEP_RPM = 50, IDLE_DEFAULT_RPM = 800;
    /** The frames' own range: n from 600/8 = 75 to 137 (1096 rpm, the largest multiple of 8 not over 1100). */
    static final int IDLE_MIN_N = IDLE_MIN_RPM / 8, IDLE_MAX_N = IDLE_MAX_RPM / 8;
    /** How long a hold lasts, the dash asks again on every pass of readings, and the computer's own timeout is 64 passes. */
    public static final int HOLD_SECONDS = 60;
    public static final int RELAY_SECONDS_MIN = 5, RELAY_SECONDS_MAX = 10;

    public static int idleN(int rpm) {
        if (rpm < IDLE_MIN_RPM || rpm > IDLE_MAX_RPM) throw new IllegalArgumentException("idle rpm out of range: " + rpm);
        return Math.min(IDLE_MAX_N, (int) Math.round(rpm / 8.0));
    }

    public static String idleFrame(int n) {
        if (n < IDLE_MIN_N || n > IDLE_MAX_N) throw new IllegalArgumentException("idle n out of range: " + n);
        return String.format(Locale.US, "61 04 00 02 19 %02x 01", n);
    }

    /** The next stepper value, kept inside 600 to 1100. */
    public static int stepIdle(int rpm, int delta) {
        return Math.max(IDLE_MIN_RPM, Math.min(IDLE_MAX_RPM, rpm + delta));
    }

    private static final Map<String, Tool> BY_ID = new LinkedHashMap<>();
    static {
        add(new Tool("idle", "Set idle", Kind.IDLE, 0x19, 0, HOLD_SECONDS,
                "Raises or lowers the idle speed target for up to 60 s. The computer forgets it at key-off."));
        add(new Tool("reset_trim", "Reset learned fuel trims", Kind.RESET, 0x23, 0x02, 0,
                "Erases the long-term fuel trims and the learned cells. The computer relearns them as you drive."));
        add(new Tool("reset_iac", "Reset idle-air learn", Kind.RESET, 0x23, 0x03, 0,
                "Erases the learned idle air motor position. The computer relearns it at the next warm idle."));
        add(new Tool("relay_asd", "ASD relay", Kind.RELAY, 0x13, 0x0a, 8,
                "Clicks the auto shutdown relay (it feeds the injectors, coils and fuel pump) for 8 s."));
        int[] coils = {0x01, 0x02, 0x03, 0x23, 0x24};
        for (int i = 0; i < coils.length; i++) {
            add(new Tool("coil_" + (i + 1), "Coil output " + (i + 1), Kind.RELAY, 0x13, coils[i], 6,
                    String.format(Locale.US, "Pulses coil output %d (SCI 13 %02X) for 6 s. Pulling a plug wire first is not needed; "
                            + "do not hold a spark plug lead.", i + 1, coils[i])));
        }
    }

    private static void add(Tool t) { BY_ID.put(t.id, t); }

    public static List<Tool> all() { return Collections.unmodifiableList(new ArrayList<>(BY_ID.values())); }

    public static Tool byId(String id) { return BY_ID.get(id); }

    // ---- the allow-list ----

    static final Set<String> FRAMES;
    static {
        Set<String> s = new LinkedHashSet<>();
        for (int n = IDLE_MIN_N; n <= IDLE_MAX_N; n++) s.add(idleFrame(n));
        for (Tool t : BY_ID.values()) if (t.kind != Kind.IDLE) s.add(t.frame());
        s.add(RELEASE);
        FRAMES = Collections.unmodifiableSet(s);
    }

    /** Every frame the tools runner may send (a copy). 63 set-idle frames, 2 resets, 6 relay modes and 13 00: 72. */
    public static Set<String> frames() { return new LinkedHashSet<>(FRAMES); }

    /**
     * True for a frame that must never leave the dash, from any path: wrapped SCI commands 24 (queues an EEPROM write), 28 and
     * 29 (RAM writes), 2C (the seed-key unlock that enables them), and 23 with any sub-function but 02 and 03 (23 01 is the
     * broad clear). Only the wrapped Jeep form ({@code 61 04 00 <len> <cmd> ...}) carries these.
     */
    public static boolean forbidden(byte[] inner) {
        if (inner == null || inner.length < 5 || (inner[0] & 0xff) != 0x61 || (inner[1] & 0xff) != 0x04) return false;
        int cmd = inner[4] & 0xff;
        if (cmd == 0x24 || cmd == 0x28 || cmd == 0x29 || cmd == 0x2c) return true;
        if (cmd == 0x23) {
            int sub = inner.length > 5 ? inner[5] & 0xff : -1;
            return sub != 0x02 && sub != 0x03;
        }
        return false;
    }

    // ---- a confirmed request ----

    /**
     * One thing the owner asked for. It can be sent only after {@link #confirm} was given the exact prompt text the owner was
     * shown ({@link #prompt}); the runner refuses anything else.
     */
    public static final class Request {
        public final Tool tool;
        public final int rpm;                    // idle only
        private String confirmedText;

        public Request(Tool tool, int rpm) {
            this.tool = tool;
            this.rpm = tool.kind == Kind.IDLE ? stepIdle(rpm, 0) : 0;
        }

        public static Request of(String id) { return new Request(byId(id), 0); }

        public int n() { return tool.kind == Kind.IDLE ? idleN(rpm) : 0; }

        /** The frame this request sends first. */
        public String frame() { return tool.kind == Kind.IDLE ? idleFrame(n()) : tool.frame(); }

        /** Plain words naming exactly what will be sent and what it changes. */
        public String prompt() {
            switch (tool.kind) {
                case IDLE:
                    return String.format(Locale.US, "Send set idle %d rpm? The computer forgets it at key-off.\n\nSends SCI 19 %02X (%d rpm), "
                            + "then sends it again on every reading pass for %d s so it keeps holding. Give back stops the repeats and the "
                            + "computer returns to its own idle by itself (its timeout is 64 passes). Stops at once if rpm leaves 500-1300, "
                            + "the Jeep moves, coolant passes 235F or readings stop.", rpm, n(), n() * 8, HOLD_SECONDS);
                case RESET:
                    return String.format(Locale.US, "Send %s? There is no undo.\n\nSends SCI 23 %02X once. %s The values now are saved first "
                            + "to Downloads/JeepDash so you can compare after. Engine off, key on.",
                            tool.name.substring(0, 1).toLowerCase(Locale.US) + tool.name.substring(1), tool.item, tool.what);
                default:
                    return String.format(Locale.US, "Send %s test? Key on, engine off.\n\nSends SCI 13 %02X. %s Then 13 00 to stop it. "
                            + "The computer also refuses and stops it if the engine cranks.", tool.name, tool.item, tool.what);
            }
        }

        /** The owner pressed Send on the prompt: pass the text that was shown. A different text confirms nothing. */
        public synchronized boolean confirm(String shown) {
            if (shown != null && shown.equals(prompt())) { confirmedText = shown; return true; }
            return false;
        }

        public synchronized boolean confirmed() { return confirmedText != null && confirmedText.equals(prompt()); }
    }
}
