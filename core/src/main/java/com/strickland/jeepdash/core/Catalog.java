package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Every value the dash can show. Adding a newly mapped Jeep value is one row here. */
public final class Catalog {
    private Catalog() { }

    private static double cToF(double c) { return c * 9 / 5 + 32; }

    /** Jeep ids for the transmission temperature (SCI F4 9b), its raw byte for the log, and the dongle's socket volts. */
    public static final String SOCKET_V = "socket_v";

    private static final Map<String, Param> BY_ID = new LinkedHashMap<>();

    private static void add(Param p) { BY_ID.put(p.id, p); }

    /** Jeep-line bytes that can go below zero (timing, fuel trims). */
    private static double signed(int a) { return a >= 128 ? a - 256 : a; }

    private static final double VOLT = 5 / 255.0;                     // 0-5 V sensor inputs
    private static final double KPA = 0.059756 * 6.894757;            // manifold and barometer counts

    /**
     * Jeep-line (SCI) ids and scalings come from two captures of the GearWrench app on this Jeep, checked
     * against the generic line and against the open-source ChryslerScanner tables (docs/protocol-notes.md).
     */
    static {
        add(new Param("rpm", "Engine RPM", "rpm", new int[]{0x0a, 0x0b}, (a, b) -> (a * 256 + b) / 8.0,
                0x0c, (a, b) -> (a * 256 + b) / 4.0, 0, 6000, 3));
        add(new Param("coolant", "Coolant", "°F", new int[]{0x16}, (a, b) -> cToF(a - 64),
                0x05, (a, b) -> cToF(a - 40), 100, 260, 1));
        add(new Param("map_v", "MAP sensor", "V", new int[]{0x17}, (a, b) -> a * VOLT,
                null, null, 0, 5, 2));
        add(new Param("spark", "Timing", "°", new int[]{0x2f}, (a, b) -> signed(a) * 0.5,
                0x0e, (a, b) -> a / 2.0 - 64, -10, 40, 3));
        add(new Param("speed", "Speed", "mph", new int[]{0x0c, 0x0d}, (a, b) -> (a * 256 + b) / 64.0,
                0x0d, (a, b) -> a * 0.621371, 0, 110, 3));
        add(new Param("iat", "Intake air", "°F", new int[]{0x1e}, (a, b) -> cToF(a - 64),
                0x0f, (a, b) -> cToF(a - 40), 0, 200, 1));
        add(new Param("throttle", "Throttle", "%", new int[]{0x12}, (a, b) -> a * 100 / 255.0,
                0x11, (a, b) -> a * 100 / 255.0, 0, 100, 3));
        add(new Param("map_kpa", "Manifold", "kPa", new int[]{0x18}, (a, b) -> a * KPA,
                0x0b, (a, b) -> a, 0, 105, 3));
        add(new Param("batt_v", "Battery", "V", new int[]{0x0f}, (a, b) -> a * 0.0625,
                null, null, 10, 16, 1));
        add(new Param("charge_v", "Charge target", "V", new int[]{0x3a}, (a, b) -> a * 0.0625,
                null, null, 10, 16, 1));
        add(new Param("load", "Engine load", "%", new int[]{0xe3}, (a, b) -> a * 100 / 255.0,
                0x04, (a, b) -> a * 100 / 255.0, 0, 100, 2));
        add(new Param("target_idle", "Target idle", "rpm", new int[]{0x35, 0x36}, (a, b) -> (a * 256 + b) / 8.0,
                null, null, 0, 2000, 1));
        add(new Param("iac", "Idle steps", "steps", new int[]{0x3e}, (a, b) -> a,
                null, null, 0, 200, 1));
        // Release 3 reads (docs/protocol-notes.md): the idle air motor's commanded steps (37; 3e is where it is), the adaptive
        // fuel cell in use (43), the closed-loop timer (4a, A x 0.0535 min) and the time since start (4b 4c, AB x 0.000209 min).
        add(new Param("iac_cmd", "Idle steps asked", "steps", new int[]{0x37}, (a, b) -> a,
                null, null, 0, 200, 1));
        add(new Param(LearnedTrim.CELL, "Fuel trim cell", "cell", new int[]{0x43}, (a, b) -> a,
                null, null, 0, 31, 1));
        add(new Param("closed_loop_min", "Closed-loop timer", "min", new int[]{0x4a}, (a, b) -> a * 0.0535,
                null, null, 0, 13.7, 1));
        add(new Param("since_start_min", "Time since start", "min", new int[]{0x4b, 0x4c}, (a, b) -> (a * 256 + b) * 0.000209,
                null, null, 0, 13.7, 1));
        add(new Param("batt_temp", "Battery temp", "°F", new int[]{0x11}, (a, b) -> cToF(a - 64),
                null, null, 0, 200, 1));
        add(new Param("o2_front", "O2 front", "V", new int[]{0x1b}, (a, b) -> a * VOLT,
                null, null, 0, 5, 2));
        add(new Param("o2_rear", "O2 rear", "V", new int[]{0x48}, (a, b) -> a * VOLT,
                null, null, 0, 5, 1));
        add(new Param("stft", "Fuel trim short", "%", new int[]{0x44}, (a, b) -> signed(a) * 0.196,
                0x06, (a, b) -> (a - 128) * 100 / 128.0, -25, 25, 2));
        add(new Param("ltft", "Fuel trim long", "%", new int[]{0x2b}, (a, b) -> signed(a) * 0.196,
                0x07, (a, b) -> (a - 128) * 100 / 128.0, -25, 25, 1));
        add(new Param("inj_ms", "Injector", "ms", new int[]{0x27, 0x28}, (a, b) -> (a * 256 + b) / 256.0,
                null, null, 0, 20, 2));
        add(new Param("baro", "Barometer", "kPa", new int[]{0x19}, (a, b) -> a * KPA,
                null, null, 80, 105, 1));
        add(new Param("fuel_v", "Fuel sender", "V", new int[]{0xde}, (a, b) -> a * VOLT,
                null, null, 0, 5, 1));
        add(new Param("knock_v", "Knock sensor", "V", new int[]{0x1f}, (a, b) -> a * VOLT,
                null, null, 0, 5, 2));

        // From the tablet's GPS and accelerometer (see Motion); the dongle is never asked for these.
        add(Param.tablet("gps_mph", "GPS speed", "mph", 0, 110));
        add(Param.tablet("gps_accuracy_m", "GPS accuracy", "m", 0, 50));
        add(Param.tablet("g_force", "G-force", "g", 0, 1.2));
        add(Param.tablet("g_accel", "Pull / braking", "g", -1, 1));
        add(Param.tablet("zero_sixty", "0-60 time", "s", 0, 20));
        add(Param.tablet("quarter_mile", "Quarter mile", "s", 0, 30));
        add(Param.tablet("quarter_trap", "Quarter-mile speed", "mph", 0, 120));
        add(Param.tablet("speedo_err", "Speedo vs GPS", "%", -15, 15));
        // Worked out from engine speed against road speed (see Gears).
        add(Param.tablet("gear", "Gear", "of 4", 0, 4));
        // Engine speed above what 4th with the converter locked gives at this road speed (see Gears): it jumps
        // when the converter clutch lets go or slips, and on a downshift. Blank under 30 mph.
        add(Param.tablet(Gears.SLIP, "Converter slip (4th)", "rpm", -200, 1500));
        // Worked out from injector time and engine speed (see FuelUse); the Jeep does not report fuel use.
        add(Param.tablet("mpg", "MPG now", "mpg", 0, 40));
        add(Param.tablet("mpg_avg", "MPG this drive", "mpg", 0, 40));
        add(Param.tablet("fuel_used", "Fuel used this drive", "gal", 0, 10));
        add(Param.tablet("fuel_gph", "Fuel flow", "gal/h", 0, 30));
        // The stock spark table's timing minus the actual timing (see TimingPulled); blank where it means nothing.
        add(Param.tablet(TimingPulled.GAUGE, "Timing pulled", "°", 0, 15));
        // Miles to the Oil and filter job from the Maintenance tracker (see MaintSchedule); blank until it is logged.
        add(Param.tablet(ServiceCountdown.GAUGE, "Oil due", "mi", -2000, 5000));
        // The truck's body lean, worked out from the motion sensor or GPS (see TruckMotion) while the dash shows it.
        add(Param.tablet("roll", "Body roll", "°", -10, 10));
        add(Param.tablet("pitch", "Body pitch", "°", -6, 6));
        // How far the learning alerts have got (see NormalReadings): drives counted, 5 once learned.
        add(Param.tablet("normal", "Normal readings", "of 5", 0, 5));
        // The tablet's own heat and battery (see TabletWatch), watched by the link service behind every screen.
        add(Param.tablet("tablet_temp", "Tablet temp", "°F", 40, 140));
        add(Param.tablet("tablet_batt", "Tablet battery", "%", 0, 100));
        add(Param.tablet("tablet_heat", "Tablet heat", "level", 0, 4));
        add(Param.tablet("tablet_ma", "Tablet current", "mA", -4000, 4000));
        // The dongle's own read of the voltage at the OBD socket (60 20), not the engine computer's: works with the
        // key off (see PollRunner). The raw trans temp byte is only there to be written to the drive log.
        add(Param.tablet(SOCKET_V, "Socket volts", "V", 6, 16));
        // Release 2 (Jeep line; see Misfire, Switches, JeepPanels). Each is a real reading or worked out from real readings.
        // The misfire counts come from the engine computer's own table (SCI 2f, read every few seconds while on screen).
        for (int i = 0; i < Misfire.CYLINDERS; i++)
            add(Param.tablet(Misfire.IDS[i], "Misfires, cylinder " + (i + 1), "count", 0, 7));
        add(Param.tablet(Misfire.WORST, "Misfires, worst cylinder", "count", 0, 7));
        add(Param.tablet(Misfire.STRIP, "Misfires, 8 cylinder strip", "count", 0, 7));
        add(Param.tablet(Misfire.CYLS, "Cylinders misfiring", "cyl", 0, 8));
        add(Param.tablet(Misfire.RAW, "Misfire replies (raw, for the log)", "raw", 0, 4294967295.0));
        add(Param.tablet(Switches.PANEL, "Switches (lamps)", "byte", 0, 255));
        add(Param.tablet(Switches.RAW, "Switch byte (raw)", "byte", 0, 255));
        add(Param.tablet(JeepPanels.CONVERTER, "Converter (locked or slip)", "%", 0, 30));
        add(Param.tablet(JeepPanels.CHARGING, "Charging vs target", "V", -2, 2));
        add(Param.tablet(JeepPanels.CODE_COUNT, "Codes, last 30 days", "codes", 0, 10));
        add(Param.tablet(JeepPanels.LAST_DRIVE, "Last drive", "min", 0, 120));
        add(Param.tablet(JeepPanels.IDLE_TRIM_TREND, "Idle trim trend", "%", -25, 25));
        add(Param.tablet(JeepPanels.IDLE_MAP_TREND, "Idle MAP trend", "kPa", 20, 105));
        add(Param.tablet(JeepPanels.KEYON, "Key-on check", "check", 0, 1));
        // Release 3 (see LearnedTrim, IdleHealth, ParkedDrain, CrankTest, InjectorFlow). Real readings or sums of them only.
        add(Param.tablet(LearnedTrim.MAP, "Learned trim map (cells)", "%", -25, 25));
        add(Param.tablet(LearnedTrim.TEXT, "Trim cell now", "%", -25, 25));
        add(Param.tablet(IdleHealth.TARGET_VS, "Idle target vs actual", "rpm", 0, 1500));
        add(Param.tablet(IdleHealth.IAC_VS, "IAC commanded vs actual", "steps", 0, 200));
        add(Param.tablet(ParkedDrain.PANEL, "Parked volts", "V", 11, 13));
        add(Param.tablet(CrankTest.PANEL, "Last start (cranking)", "V", 6, 13));
        add(Param.tablet(InjectorFlow.DUTY, "Injector duty", "%", 0, 100));
        add(Param.tablet(InjectorFlow.GPH, "Fuel flow (injector spec)", "gal/h", 0, 30));
        // Release 4 (see GovPressure, SensorVolts, PowerRun, BrakeTest, TrailLog). Real readings or sums of them only.
        // Governor pressure in raw counts (the psi slope is not known yet): SCI 14 53 / 14 54, slow reads (see TransLog for the drive log).
        add(Param.tablet(GovPressure.TARGET, "Governor pressure target (raw)", "counts", 0, 255));
        add(Param.tablet(GovPressure.ACTUAL, "Governor pressure actual (raw)", "counts", 0, 255));
        add(Param.tablet(GovPressure.ERROR, "Governor pressure error (raw)", "counts", -60, 60));
        add(Param.tablet(GovPressure.PANEL, "Governor pressure (raw counts)", "counts", 0, 255));
        // The transmission fluid temperature the engine computer works with: SCI 14 25, for the drive log and a gauge.
        add(Param.tablet(TransLog.TEMP, "Trans temp", "°F", 50, 260));
        // Sensor volts: A x 5/255 V, F4 ids marked Confirmed in docs/sci-decode-3.md.
        add(new Param(SensorVolts.TPS, "Throttle sensor", "V", new int[]{0x12}, (a, b) -> a * VOLT, null, null, 0, 5, 2));
        add(new Param(SensorVolts.TPS_MIN, "Throttle sensor, learned minimum", "V", new int[]{0x13}, (a, b) -> a * VOLT, null, null, 0, 2, 1));
        add(new Param(SensorVolts.COOLANT, "Coolant sensor", "V", new int[]{0x15}, (a, b) -> a * VOLT, null, null, 0, 5, 1));
        add(new Param(SensorVolts.IAT, "Intake air sensor", "V", new int[]{0x1d}, (a, b) -> a * VOLT, null, null, 0, 5, 1));
        add(Param.tablet(SensorVolts.PANEL, "Sensor volts", "V", 0, 5));
        add(Param.tablet(PowerRun.LAST, "Last power run", "whp", 0, 400));
        add(Param.tablet(BrakeTest.LAST, "Last brake test", "g", 0, 1.2));
        add(Param.tablet(TrailLog.GRADE, "Grade", "%", -30, 30));
        add(Param.tablet(TrailLog.ALTITUDE, "Altitude", "ft", 0, 10000));
    }

    /**
     * Tablet values that do not need the dash's GPS and G-force sensors: worked out by the truck's motion model and
     * the learning alerts on screen, or by the link service's watch on the tablet's heat and battery.
     */
    public static final java.util.Set<String> SCREEN_MADE;
    static {
        java.util.Set<String> m = new java.util.HashSet<>(java.util.Arrays.asList("roll", "pitch", "normal", "tablet_temp", "tablet_batt",
                "tablet_heat", "tablet_ma", SOCKET_V, Misfire.WORST, Misfire.STRIP, Misfire.CYLS, Misfire.RAW, Switches.PANEL,
                Switches.RAW, JeepPanels.CONVERTER, JeepPanels.CHARGING, JeepPanels.CODE_COUNT, JeepPanels.LAST_DRIVE,
                JeepPanels.IDLE_TRIM_TREND, JeepPanels.IDLE_MAP_TREND, JeepPanels.KEYON,
                LearnedTrim.MAP, LearnedTrim.TEXT, IdleHealth.TARGET_VS, IdleHealth.IAC_VS, ParkedDrain.PANEL, CrankTest.PANEL,
                InjectorFlow.DUTY, InjectorFlow.GPH,
                GovPressure.TARGET, GovPressure.ACTUAL, GovPressure.ERROR, GovPressure.PANEL, TransLog.TEMP, SensorVolts.PANEL, PowerRun.LAST, BrakeTest.LAST,
                TrailLog.GRADE, TrailLog.ALTITUDE));
        m.addAll(java.util.Arrays.asList(Misfire.IDS));
        SCREEN_MADE = java.util.Collections.unmodifiableSet(m);
    }

    // Which vehicle the app is set up for. Chosen once in SETUP and applied when the app starts, so every screen
    // and the link service agree; the Jeep is the default.
    private static volatile Vehicle vehicle = Vehicle.JEEP;

    public static void useVehicle(String id) { vehicle = Vehicle.of(id); }

    public static Vehicle vehicle() { return vehicle; }

    /** True for the Cayenne only (its KWP line, oil countdown and watches). */
    public static boolean porsche() { return vehicle == Vehicle.PORSCHE; }

    /** True for the Silverado only (J1979 / J1850 VPW readings, GM extras). */
    public static boolean silverado() { return vehicle == Vehicle.SILVERADO; }

    public static List<Param> all() {
        if (vehicle == Vehicle.PORSCHE) return PorscheCatalog.all();
        if (vehicle == Vehicle.SILVERADO) return SilveradoCatalog.all();
        return Collections.unmodifiableList(new ArrayList<>(BY_ID.values()));
    }

    public static Param byId(String id) {
        if (vehicle == Vehicle.PORSCHE) return PorscheCatalog.byId(id);
        if (vehicle == Vehicle.SILVERADO) return SilveradoCatalog.byId(id);
        return BY_ID.get(id);
    }

    /** Every Jeep value whichever vehicle is selected. */
    public static List<Param> jeepAll() { return Collections.unmodifiableList(new ArrayList<>(BY_ID.values())); }

    /** Every F4 id a Jeep value of this list is decoded from (the mapped ids; the sniff drive records the rest). */
    public static java.util.Set<Integer> jeepSciIds() {
        java.util.Set<Integer> out = new java.util.TreeSet<>();
        for (Param p : BY_ID.values()) if (p.sciIds != null) for (int id : p.sciIds) out.add(id);
        return out;
    }

    /** A Jeep value whichever vehicle is selected (the Jeep's own runner uses it). */
    public static Param jeep(String id) { return BY_ID.get(id); }
}
