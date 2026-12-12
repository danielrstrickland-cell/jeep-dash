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
 * <li>GM enhanced extras (mode 22 on J1850 VPW: transmission temperature, fuel level and placeholders for gear, converter
 * slip, knock retard and battery volts). Their PIDs and scalings are from forum posts, so each is flagged
 * {@link Value#unconfirmed} and is NOT polled by default ({@link #pollable}); they show "--" until the owner has
 * confirmed them on the truck. The placeholders have no PID at all yet.</li>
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
        /** From a forum post, not yet seen on the truck: not polled by default and blank until read. */
        public final boolean unconfirmed;
        /** Standard but not on every 2003 VPW truck (PID 42): read when shown; "--" where the truck does not answer. */
        public final boolean optional;
        final Formula formula;

        Value(Param param, int mode, int pid, boolean unconfirmed, boolean optional, Formula formula) {
            this.param = param;
            this.mode = mode;
            this.pid = pid;
            this.unconfirmed = unconfirmed;
            this.optional = optional;
            this.formula = formula;
        }

        /** True when the dash can build a request for it: its PID is known. */
        public boolean hasRequest() { return pid >= 0; }

        /** The vehicle message that asks for this value (see {@link SilveradoProtocol}); null for a placeholder. */
        public byte[] request() {
            if (pid < 0) return null;
            return mode == SilveradoProtocol.MODE_CURRENT_DATA ? SilveradoProtocol.currentData(pid)
                    : SilveradoProtocol.enhancedRead(pid);
        }

        /**
         * Decodes a mode 01 answer found flexibly (header and CRC optional, see {@link SilveradoProtocol#pidData});
         * null for a GM extra or when the answer is not this value's.
         */
        public Double decodeLoose(byte[] reply) {
            if (pid < 0 || mode != SilveradoProtocol.MODE_CURRENT_DATA) return null;
            byte[] d = SilveradoProtocol.pidData(reply, pid);
            if (d == null) return null;
            return formula.apply(d[0] & 0xff, d.length > 1 ? d[1] & 0xff : 0);
        }

        /** Decodes a whole reply frame for this value; null when it is not this value's or is not sound. */
        public Double decode(byte[] reply) {
            if (pid < 0 || reply == null) return null;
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

    private static double f(double c) { return c * 9 / 5 + 32; }

    private static final double PSI_PER_KPA = 0.1450377, MPH_PER_KMH = 0.621371;

    /** A standard mode 01 value. */
    private static void std(String id, String name, String unit, double min, double max, int weight, int pid, Formula f) {
        put(id, name, unit, min, max, weight, SilveradoProtocol.MODE_CURRENT_DATA, pid, false, false, f);
    }

    private static void put(String id, String name, String unit, double min, double max, int weight, int mode, int pid,
                            boolean unconfirmed, boolean optional, Formula f) {
        // mode 01 values carry their PID in the Param too, so Param.decode(Source.GENERIC, reply) reads them
        Integer p = mode == SilveradoProtocol.MODE_CURRENT_DATA ? Integer.valueOf(pid) : null;
        Param param = new Param(id, name, unit, null, null, p, f::apply, min, max, weight);
        BY_ID.put(id, new Value(param, mode, pid, unconfirmed, optional, f));
    }

    /** A GM extra: mode 22, flagged unconfirmed. Pass pid -1 for a placeholder. */
    private static void gm(String id, String name, String unit, double min, double max, int pid, Formula f) {
        put(id, name, unit, min, max, 1, SilveradoProtocol.ENHANCED_MODE, pid, true, false, f);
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
        put("batt_v", "Battery", "V", 10, 16, 1, SilveradoProtocol.MODE_CURRENT_DATA, 0x42, false, true,
                (a, b) -> (a * 256 + b) / 1000.0);

        // ---- GM enhanced extras (mode 22, J1850 VPW): from forum posts, to be confirmed on the truck ----
        // transmission fluid temperature, PID 1940: A - 40 degC (assumed)
        gm("trans_temp", "Trans temp", "°F", 100, 260, 0x1940, (a, b) -> f(a - 40));
        // fuel level, PID 1155: A x 100 / 255 % (assumed)
        gm("fuel_level", "Fuel level", "%", 0, 100, 0x1155, (a, b) -> a * 100 / 255.0);
        // placeholders: the PIDs and scalings are not known yet, so nothing can be requested
        gm("gear_gm", "Gear (from the computer)", "of 4", 0, 4, -1, (a, b) -> a);
        gm("tcc_slip_gm", "TCC slip (from the computer)", "rpm", -200, 1500, -1, (a, b) -> a);
        gm("knock_retard", "Knock retard", "°", 0, 15, -1, (a, b) -> a / 2.0);
        gm("batt_v_gm", "Battery (from the computer)", "V", 10, 16, -1, (a, b) -> a * 0.1);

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

    /**
     * The values that may be polled from the wanted ids: the standard ones only. GM extras stay out until the owner
     * confirms them (and a placeholder never can be asked), whatever is on screen.
     */
    public static Set<String> pollable(Collection<String> wanted) {
        Set<String> out = new LinkedHashSet<>();
        for (String id : wanted) {
            Value v = BY_ID.get(id);
            if (v != null && !v.unconfirmed && v.hasRequest()) out.add(id);
        }
        return out;
    }
}
