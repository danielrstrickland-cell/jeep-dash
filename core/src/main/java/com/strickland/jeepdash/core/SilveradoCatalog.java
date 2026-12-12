package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the dash can show on the 2003 Silverado 1500 (4.3 L V6, 4L60E automatic, 2WD). Two kinds of reading:
 * <ul>
 * <li>standard SAE J1979 mode 01 PIDs (rpm, speed, coolant, trims, MAF and the rest), US units; they decode through
 * {@link Param#decode} like the Jeep's generic line, since a VPW reply has the same layout
 * ({@code 48 6B 10 41 <pid> A [B] crc});</li>
 * <li>GM enhanced readings (mode 22 on J1850 VPW with GM's trailing rate byte: transmission temperature, knock retard, gear,
 * oil pressure, fuel level, ignition volts and more). Their PIDs and scalings are from the PcmHammer / UniversalPatcher
 * parameter files and every one was answered by the owner's truck in the 2026-12-11 full test, so they are confirmed and
 * polled like the standard ones. Answers look like {@code 6C F1 10 62 hh ll data.. crc}. Slow ones are read only every
 * couple of seconds ({@link Value#everyMs}).</li>
 * </ul>
 * Fuel flow and economy are worked out by the screen from the MAF reading ({@link FuelUse}); the gear and converter
 * slip shown on the default tiles are worked out from engine and road speed ({@link Gears}), so they need only the
 * standard readings.
 */
public final class SilveradoCatalog {
    private SilveradoCatalog() { }

    /** Decodes data bytes A and B (B is 0 for a one-byte value) to the displayed unit. */
    public interface Formula { double apply(int a, int b); }

    public static final class Value {
        public final Param param;
        /** SAE mode of the read (01 standard, 22 GM enhanced). */
        public final int mode;
        /** The PID, one byte for mode 01 and two for mode 22; -1 for a placeholder whose PID is not known yet. */
        public final int pid;
        /** Not yet seen on the truck: not polled and blank until read. (Every value in the catalog is confirmed today.) */
        public final boolean unconfirmed;
        /** Standard but not on every 2003 VPW truck (PID 42): read when shown; "--" where the truck does not answer. */
        public final boolean optional;
        /** Mode 22: the data bytes of the answer (1 or 2); 0 for mode 01. */
        public final int bytes;
        /** How often it is read when on screen, in ms; 0 means in every round of the cycle. */
        public final long everyMs;
        final Formula formula;

        Value(Param param, int mode, int pid, boolean unconfirmed, boolean optional, Formula formula, int bytes, long everyMs) {
            this.bytes = bytes;
            this.everyMs = everyMs;
            this.param = param;
            this.mode = mode;
            this.pid = pid;
            this.unconfirmed = unconfirmed;
            this.optional = optional;
            this.formula = formula;
        }

        /** True when the dash can build a request for it: its PID is known. */
        public boolean hasRequest() { return pid >= 0; }

        /** True for a GM mode 22 reading. */
        public boolean isGm() { return mode == SilveradoProtocol.ENHANCED_MODE; }

        /**
         * The vehicle message that asks for this value (see {@link SilveradoProtocol}): mode 01 with the functional header,
         * mode 22 with the physical header {@code 6C 10 F1} and GM's rate byte 01; null for a placeholder.
         */
        public byte[] request() {
            if (pid < 0) return null;
            return mode == SilveradoProtocol.MODE_CURRENT_DATA ? SilveradoProtocol.currentData(pid)
                    : SilveradoProtocol.enhancedRead(SilveradoProtocol.PHYSICAL_HEADER, pid, true);
        }

        /**
         * Decodes a mode 01 answer found flexibly (header and CRC optional, see {@link SilveradoProtocol#pidData});
         * a GM reading needs the whole frame ({@link #decode}); null when the answer is not this value's.
         */
        public Double decodeLoose(byte[] reply) {
            if (pid < 0) return null;
            if (isGm()) return decode(reply);
            byte[] d = SilveradoProtocol.pidData(reply, pid);
            if (d == null) return null;
            return formula.apply(d[0] & 0xff, d.length > 1 ? d[1] & 0xff : 0);
        }

        /** Decodes a whole reply frame for this value; null when it is not this value's or is not sound. */
        public Double decode(byte[] reply) {
            if (pid < 0 || reply == null) return null;
            if (isGm()) {
                byte[] g = SilveradoProtocol.enhancedReplyData(reply, pid);
                if (g == null || g.length < bytes) return null;
                return formula.apply(g[0] & 0xff, bytes > 1 ? g[1] & 0xff : 0);
            }
            byte[] d = SilveradoProtocol.replyData(reply, mode);
            if (d == null) return null;
            int at = mode == SilveradoProtocol.MODE_CURRENT_DATA ? 1 : SilveradoProtocol.ENHANCED_PID_BYTES;
            if (d.length <= at) return null;
            int echoed = mode == SilveradoProtocol.MODE_CURRENT_DATA ? d[0] & 0xff : ((d[0] & 0xff) << 8) | (d[1] & 0xff);
            if (echoed != pid) return null;
            int a = d[at] & 0xff, b = d.length > at + 1 ? d[at + 1] & 0xff : 0;
            return formula.apply(a, b);
        }
    }

    private static final Map<String, Value> BY_ID = new LinkedHashMap<>();
    private static final Map<String, Param> SCREEN = new LinkedHashMap<>();

    /** The computer's own gear (mode 22 199A); the screen's Gear tile prefers it to the one worked out from rpm and speed. */
    public static final String GEAR_FROM_COMPUTER = "gear_gm";

    private static double f(double c) { return c * 9 / 5 + 32; }

    private static final double PSI_PER_KPA = 0.1450377, MPH_PER_KMH = 0.621371;

    /** A standard mode 01 value. */
    private static void std(String id, String name, String unit, double min, double max, int weight, int pid, Formula f) {
        put(id, name, unit, min, max, weight, SilveradoProtocol.MODE_CURRENT_DATA, pid, false, false, 0, 0, f);
    }

    private static void put(String id, String name, String unit, double min, double max, int weight, int mode, int pid,
                            boolean unconfirmed, boolean optional, int bytes, long everyMs, Formula f) {
        // mode 01 values carry their PID in the Param too, so Param.decode(Source.GENERIC, reply) reads them
        Integer p = mode == SilveradoProtocol.MODE_CURRENT_DATA ? Integer.valueOf(pid) : null;
        Param param = new Param(id, name, unit, null, null, p, f::apply, min, max, weight);
        BY_ID.put(id, new Value(param, mode, pid, unconfirmed, optional, f, bytes, everyMs));
    }

    /** Read every round of the cycle. */
    private static final long FAST = 0, ONE_S = 1000, SLOW = 2500;

    /** A confirmed GM reading: mode 22, {@code bytes} data bytes, read every {@code everyMs} ms (0: every round). */
    private static void gm(String id, String name, String unit, double min, double max, int pid, int bytes, long everyMs, Formula f) {
        put(id, name, unit, min, max, 1, SilveradoProtocol.ENHANCED_MODE, pid, false, false, bytes, everyMs, f);
    }

    private static void screen(String id, String name, String unit, double min, double max) {
        SCREEN.put(id, Param.tablet(id, name, unit, min, max));
    }

    static {
        // ---- standard J1979 mode 01 ----
        std("load", "Engine load", "%", 0, 100, 2, 0x04, (a, b) -> a * 100 / 255.0);
        std("coolant", "Coolant", "°F", 100, 260, 1, 0x05, (a, b) -> f(a - 40));
        std("stft_b1", "Fuel trim short B1", "%", -25, 25, 2, 0x06, (a, b) -> (a - 128) * 100 / 128.0);
        std("ltft_b1", "Fuel trim long B1", "%", -25, 25, 1, 0x07, (a, b) -> (a - 128) * 100 / 128.0);
        std("stft_b2", "Fuel trim short B2", "%", -25, 25, 2, 0x08, (a, b) -> (a - 128) * 100 / 128.0);
        std("ltft_b2", "Fuel trim long B2", "%", -25, 25, 1, 0x09, (a, b) -> (a - 128) * 100 / 128.0);
        std("map", "Manifold pressure", "psi", 0, 16, 3, 0x0b, (a, b) -> a * PSI_PER_KPA);
        std("rpm", "Engine RPM", "rpm", 0, 6000, 3, 0x0c, (a, b) -> (a * 256 + b) / 4.0);
        std("speed", "Speed", "mph", 0, 110, 3, 0x0d, (a, b) -> a * MPH_PER_KMH);
        std("spark", "Timing", "°", -10, 50, 2, 0x0e, (a, b) -> a / 2.0 - 64);
        std("iat", "Intake air", "°F", 0, 200, 1, 0x0f, (a, b) -> f(a - 40));
        std("maf", "Mass air flow", "g/s", 0, 100, 3, 0x10, (a, b) -> (a * 256 + b) / 100.0);
        std("throttle", "Throttle", "%", 0, 100, 3, 0x11, (a, b) -> a * 100 / 255.0);
        std("o2_b1s1", "O2 B1S1", "V", 0, 1.2, 2, 0x14, (a, b) -> a * 0.005);
        std("o2_b1s2", "O2 B1S2", "V", 0, 1.2, 1, 0x15, (a, b) -> a * 0.005);
        std("o2_b2s1", "O2 B2S1", "V", 0, 1.2, 2, 0x18, (a, b) -> a * 0.005);
        std("o2_b2s2", "O2 B2S2", "V", 0, 1.2, 1, 0x19, (a, b) -> a * 0.005);
        std("run_time", "Run time", "s", 0, 3600, 1, 0x1f, (a, b) -> a * 256 + b);
        // control module voltage: standard, but a 2003 VPW truck may not answer it
        put("batt_v", "Battery", "V", 10, 16, 1, SilveradoProtocol.MODE_CURRENT_DATA, 0x42, false, true, 0, 0,
                (a, b) -> (a * 256 + b) / 1000.0);

        // ---- GM enhanced readings (mode 22 + rate byte, J1850 VPW): PIDs and formulas from the PcmHammer / UniversalPatcher
        // P01/P59 VPW parameter files (Parameters.Standard.xml), all answered by the owner's truck on 2026-12-11 ----
        // transmission fluid temperature 1940: A - 40 degC (7a = 180 F)
        gm("trans_temp", "Trans temp", "°F", 100, 260, 0x1940, 1, ONE_S, (a, b) -> f(a - 40));
        // knock retard 11A6: A x 0.0879 degrees
        gm("knock_retard", "Knock retard", "°", 0, 15, 0x11a6, 1, FAST, (a, b) -> a * 0.0879);
        // current gear 199A: A
        gm("gear_gm", "Gear (from the computer)", "of 4", 0, 4, 0x199a, 1, FAST, (a, b) -> a);
        // ignition 1 signal 1141: A / 10 volts
        gm("ign_volts", "Ignition volts", "V", 10, 16, 0x1141, 1, SLOW, (a, b) -> a / 10.0);
        // engine oil pressure 115C: A x 4.326 - 110.313 kPa (verify against the dash gauge)
        gm("oil_press", "Oil pressure", "psi", 0, 80, 0x115c, 1, SLOW, (a, b) -> Math.max(0, (a * 4.326 - 110.313) * PSI_PER_KPA));
        // fuel tank level 132A: 16 bit / 100 % (verify against the dash gauge)
        gm("fuel_level", "Fuel level", "%", 0, 100, 0x132a, 2, SLOW, (a, b) -> (a * 256 + b) / 100.0);
        // engine run time 11A1: 16 bit / 60 minutes
        gm("run_time_gm", "Run time (from the computer)", "min", 0, 600, 0x11a1, 2, SLOW, (a, b) -> (a * 256 + b) / 60.0);
        // target air/fuel ratio 119E: A / 10
        gm("target_afr", "Target AFR", "AFR", 10, 18, 0x119e, 1, ONE_S, (a, b) -> a / 10.0);
        // barometric pressure 119D: (A + 28) / 2.71 kPa
        gm("baro_gm", "Barometric pressure", "kPa", 80, 110, 0x119d, 1, SLOW, (a, b) -> (a + 28) / 2.71);
        // injector pulse, right bank average 125B: 16 bit / 65.535 ms
        gm("inj_pw_r", "Injector pulse, right bank", "ms", 0, 15, 0x125b, 2, ONE_S, (a, b) -> (a * 256 + b) / 65.535);
        // MAF sensor frequency 1250: 16 bit / 2.048 Hz
        gm("maf_hz", "MAF frequency", "Hz", 0, 9000, 0x1250, 2, SLOW, (a, b) -> (a * 256 + b) / 2.048);
        // desired IAC position 12F7: A counts
        gm("iac_desired", "Desired IAC", "counts", 0, 255, 0x12f7, 1, ONE_S, (a, b) -> a);
        // loop status 1105: bit 0, 1 = closed loop, 0 = open loop
        gm("loop_status", "Loop status", "", 0, 1, 0x1105, 1, SLOW, (a, b) -> a & 1);
        // long term fuel trim, banks 1 and 2 (GM's own): (A - 128) / 1.28 %
        gm("ltft_b1_gm", "GM long trim B1", "%", -25, 25, 0x120b, 1, ONE_S, (a, b) -> (a - 128) / 1.28);
        gm("ltft_b2_gm", "GM long trim B2", "%", -25, 25, 0x123a, 1, ONE_S, (a, b) -> (a - 128) / 1.28);

        // ---- worked out by the screen ----
        screen("mpg", "MPG now", "mpg", 0, 40);
        screen("mpg_avg", "MPG this drive", "mpg", 0, 40);
        screen("fuel_used", "Fuel used this drive", "gal", 0, 10);
        screen("fuel_gph", "Fuel flow", "gal/h", 0, 30);
        // from engine speed against road speed (see Gears), so no GM read is needed for them
        screen("gear", "Gear", "of 4", 0, 4);
        screen(Gears.SLIP, "TCC slip", "rpm", -200, 1500);
        // from the screen's GPS and motion sensor (see Motion), and the learning alerts' progress
        screen("gps_mph", "GPS speed", "mph", 0, 110);
        screen("gps_accuracy_m", "GPS accuracy", "m", 0, 50);
        screen("g_force", "G-force", "g", 0, 1.2);
        screen("g_accel", "Pull / braking", "g", -1, 1);
        screen("zero_sixty", "0-60 time", "s", 0, 20);
        screen("speedo_err", "Speedo vs GPS", "%", -15, 15);
        screen("normal", "Normal readings", "of 5", 0, 5);
        screen("music_eq", "Music EQ", "music", 0, 1);
    }

    public static List<Param> all() {
        List<Param> out = new ArrayList<>();
        for (Value v : BY_ID.values()) out.add(v.param);
        out.addAll(SCREEN.values());
        return Collections.unmodifiableList(out);
    }

    public static Param byId(String id) {
        Value v = BY_ID.get(id);
        return v != null ? v.param : SCREEN.get(id);
    }

    /** The truck-read value (standard or GM extra) with this id; null for the screen-made ones. */
    public static Value value(String id) { return BY_ID.get(id); }

    /** Every truck-read value, in catalog order. */
    public static List<Value> values() { return Collections.unmodifiableList(new ArrayList<>(BY_ID.values())); }

    /** True for a value whose PID or scaling still has to be confirmed on the truck. */
    public static boolean unconfirmed(String id) {
        Value v = BY_ID.get(id);
        return v != null && v.unconfirmed;
    }

    /** The PIDs of the confirmed GM readings are the only mode 22 reads the live link may send ({@link Protocols#allowed}). */
    /** True for a PID of a confirmed GM reading. */
    public static boolean isGmPid(int pid) { return GM_PIDS.contains(pid); }

    private static final Set<Integer> GM_PIDS;
    static {
        Set<Integer> s = new LinkedHashSet<>();
        for (Value v : BY_ID.values()) if (v.isGm() && !v.unconfirmed && v.hasRequest()) s.add(v.pid);
        GM_PIDS = Collections.unmodifiableSet(s);
    }

    /**
     * The values that may be polled from the wanted ids: the confirmed ones (standard and GM), whatever is on screen.
     * The Gear tile is worked out from engine and road speed, but when the computer's own gear ({@code gear_gm}) is
     * available it is read too and wins (see {@link #GEAR_FROM_COMPUTER}).
     */
    public static Set<String> pollable(Collection<String> wanted) {
        Set<String> out = new LinkedHashSet<>();
        for (String id : wanted) {
            Value v = BY_ID.get(id);
            if (v != null && !v.unconfirmed && v.hasRequest()) out.add(id);
            if (GEAR_FROM_COMPUTER.equals(id) || "gear".equals(id)) out.add(GEAR_FROM_COMPUTER);
        }
        return out;
    }
}
