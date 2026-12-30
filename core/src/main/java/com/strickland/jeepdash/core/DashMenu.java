package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The dash's menu: a short top list of groups, each opening its own entries, with the current setting shown
 * beside every entry that has one. Entries that only apply to one car or one look, or need the link, are left
 * out just as before. The Android side shows the lists and runs the entry it is given back by id.
 */
public final class DashMenu {
    private DashMenu() { }

    public static final String RECORD_ALL = "record_all", SERVICE = "service", MAINT = "maint";
    public static final String VEHICLE = "vehicle", COMPUTER = "engine_computer", FAST = "fast", STALL_WATCH = "stall_watch", SPEED_CORRECTION = "speed_correction",
            BLUETOOTH = "bluetooth", LINK_LOG = "link_log", LINK_REPORT = "link_report",
            EDIT = "edit", ADD = "add", SNAP = "snap", RESET = "reset",
            SWITCH_LOOK = "switch_look", XP_SCHEME = "xp_scheme", XP_MODE = "xp_mode", JEEP_BACKLIGHT = "jeep_backlight",
            MUSIC_BUTTON = "music_button", VOLUME = "volume", VISUALIZER = "visualizer", SOUND = "sound", PLAYER = "player",
            FUEL = "fuel",
            CODES = "codes", LOGS = "logs", NORMAL = "normal", SCAN = "scan", CROSS = "cross", CABLE_TEST = "cable_test", LAB_SCREEN = "lab_screen", SETTINGS_SCREEN = "settings_screen", SCAN_GM = "scan_gm", FULL_TEST = "full_test", FLASH_CHECK = "flash_check", POWER_RUN = "power_run", BRAKE_TEST = "brake_test", TRAIL = "trail", FIND_LINK = "find_link", TESTS = "tests",
            AUTO_START = "auto_start", DRIVE_REPORT = "drive_report", UPDATE = "update", LISTEN = "listen", PROBE = "probe", TUNE_LOG = "tune_log",
            TRUCK = "truck", ADD_TRUCK = "add_truck", QUALITY = "quality", FPS = "fps", PROFILE = "profile", GFX_TOGGLES = "gfx_toggles", GFX_SCALE = "gfx_scale", RES = "res", MODEL_DETAIL = "model_detail", EFFECTS = "effects", CALM = "calm",
            HEAT = "heat", CRASH = "crash", JEEP_CENTER = "jeep_center", KINDLE = "kindle";

    /** What the menu needs to know, filled in by the dash each time it opens. */
    public static final class State {
        public Vehicle vehicle = Vehicle.JEEP;
        public String serviceLine;             // the Cayenne's oil-change countdown; null on the Jeep
        public String maintLine;               // the Jeep's oil due line from Maintenance; null when not known
        public String look = "xp";
        public String nextLook;
        public boolean linked;                 // the link service is bound
        public boolean codes, fastAvailable;
        public boolean stallAvailable, stallOn;   // hot stall watch (Jeep line only)
        public String fast = "off";            // off, on, backed_off
        public boolean recordAll;              // the drive log gets every value, not only the ones on screen
        public String xpScheme, xpMode, jeepBacklight;
        public boolean musicButton;
        public String volume = "OFF";          // SpeedVolume.Strength name
        public String autoStart;               // the chosen device's name; null when off
        public boolean kindleBoard;            // the Kindle status board web server is on
        public double speedCorrectionPct;
        public boolean canEdit, snap;
        public String normalProgress;          // the learning alerts' progress line; null once learned
        public String scanProgress;            // a value scan under way; null when none
        public String powerLine, brakeLine;    // the power run / brake test menu text (what is armed, the weight); null when not available
        public boolean trailOn;                // the trail log is recording
        public boolean hasTruck;               // the Holo look's layout has its 3D truck view
        public String truckMotion = "realistic";   // how hard the truck leans (TruckSettings wording)
        public String modelDetail = "Auto";        // Auto (by Quality mode) or Lite (lighter truck file)
        public String resChoice = "Full";          // the 3D view's render size: Full or 1080p
        public String fpsChoice = "Auto";        // the Holo frame-rate cap: Auto, Max, 60 or 30
        public String quality = QualityMode.HIGH;  // the Holo look's Quality mode
        public boolean effects = true;         // Holo: hologram effects on
        public boolean calm = true;            // Holo: calm while moving
        public boolean heatProtect = true;     // Holo: heat protection
    }

    public static final class Entry {
        public final String id, label;
        Entry(String id, String label) { this.id = id; this.label = label; }
    }

    public static final class Group {
        public final String title;
        public final List<Entry> entries;
        Group(String title, List<Entry> entries) { this.title = title; this.entries = Collections.unmodifiableList(entries); }
        /** True for a group that is one entry which opens at once (the Jeep Center), with no second list. */
        public boolean direct() { return entries.size() == 1 && JEEP_CENTER.equals(entries.get(0).id); }
    }

    public static List<Group> build(State s) {
        List<Group> out = new ArrayList<>();

        // the master screen for everything that is not a dash gauge: first in the list, opens directly (see Group.direct)
        List<Entry> center = new ArrayList<>();
        center.add(new Entry(JEEP_CENTER, centerTitle(s.vehicle) + " (all values, codes, reports, tests, logs)"));
        out.add(new Group(centerTitle(s.vehicle), center));

        List<Entry> car = new ArrayList<>();
        car.add(new Entry(VEHICLE, "Vehicle: " + s.vehicle.menuName));
        if (s.linked && s.fastAvailable && s.vehicle == Vehicle.JEEP) car.add(new Entry(FAST, fastLabel(s.fast)));
        if (s.linked && s.stallAvailable && s.vehicle == Vehicle.JEEP) car.add(new Entry(STALL_WATCH, "Hot stall watch (reads only): " + onOff(s.stallOn)
                + (s.stallOn ? " (only its 11 values are read, fast; tap for status)" : " (fast reads of a few values, saves a capture and names the likely cause)")));
        car.add(new Entry(RECORD_ALL, "Record everything in the drive log: " + onOff(s.recordAll)
                + (s.recordAll ? " (every value read; each updates less often)" : " (only what is on screen)")));
        car.add(new Entry(SPEED_CORRECTION, correctionLabel(s.speedCorrectionPct)));
        if (s.vehicle == Vehicle.PORSCHE && s.serviceLine != null) car.add(new Entry(SERVICE, s.serviceLine + ": tap when changed, or to set the interval"));
        if (s.vehicle == Vehicle.JEEP) car.add(new Entry(MAINT, "Maintenance" + (s.maintLine == null ? "" : ": " + s.maintLine)
                + " (due list, service log, issues, manuals)"));
        if (s.vehicle == Vehicle.PORSCHE) car.add(new Entry(MAINT, "Maintenance (odometer, service items, service log, issues)"));
        if (s.vehicle == Vehicle.PORSCHE) car.add(new Entry(LAB_SCREEN, "Lab (read-only explorer of the engine computer's measured-value groups)"));
        if (s.vehicle == Vehicle.PORSCHE) car.add(new Entry(SETTINGS_SCREEN, "Settings"));
        car.add(new Entry(BLUETOOTH, "Android Bluetooth settings (to pair the dongle)"));
        if (s.vehicle == Vehicle.PORSCHE) car.add(new Entry(LINK_REPORT, "Link report (photo pages: connection, values, notes)"));
        car.add(new Entry(LINK_LOG, "Share link log (for troubleshooting)"));
        add(out, "Car and connection", car);

        List<Entry> gauges = new ArrayList<>();
        if (s.canEdit) gauges.add(new Entry(EDIT, "Edit gauges"));
        gauges.add(new Entry(ADD, "Add a gauge"));
        gauges.add(new Entry(SNAP, "Snap to grid: " + onOff(s.snap)));
        if (HoloFace.isHolo(s.look) && !s.hasTruck) gauges.add(new Entry(ADD_TRUCK, "Put the 3D truck back"));
        gauges.add(new Entry(RESET, "Put this look's gauges back to the original layout"));
        add(out, "Gauges", gauges);

        List<Entry> look = new ArrayList<>();
        look.add(new Entry(SWITCH_LOOK, s.nextLook == null ? "Switch look" : "Switch look: " + s.nextLook));
        if ("xp".equals(s.look)) {
            look.add(new Entry(XP_SCHEME, "Window colour: " + s.xpScheme));
            look.add(new Entry(XP_MODE, "Brightness: " + NightHours.label(s.xpMode)
                    + (NightHours.AUTO.equals(s.xpMode) ? " (light sensor, else sunset)" : "")));
        } else if ("jeep".equals(s.look)) {
            look.add(new Entry(JEEP_BACKLIGHT, "Backlight: " + s.jeepBacklight));
        } else if (HoloFace.isHolo(s.look)) {
            look.add(new Entry(TRUCK, "3D truck: model, lighting, motion (" + s.truckMotion + ")"));
            look.add(new Entry(QUALITY, "Quality mode: " + s.quality));
            look.add(new Entry(FPS, "Frame rate: " + s.fpsChoice));
            look.add(new Entry(MODEL_DETAIL, "3D truck detail: " + s.modelDetail));
            look.add(new Entry(RES, "3D resolution: " + s.resChoice));
            look.add(new Entry(PROFILE, "Benchmark / debug run (about 3 minutes)"));
            look.add(new Entry(GFX_TOGGLES, "Graphics toggles (testing)"));
            look.add(new Entry(GFX_SCALE, "Resolution scale (testing)"));
            look.add(new Entry(EFFECTS, "Hologram effects: " + onOff(s.effects)));
            look.add(new Entry(CALM, "Calm while moving: " + onOff(s.calm)));
            look.add(new Entry(HEAT, "Heat protection: " + onOff(s.heatProtect)));
        }
        add(out, "Look", look);

        List<Entry> music = new ArrayList<>();
        music.add(new Entry(MUSIC_BUTTON, "Music button: " + onOff(s.musicButton)));
        if (s.linked)
            music.add(new Entry(VOLUME, "Volume follows speed (experimental): " + SpeedVolume.Strength.of(s.volume).name().toLowerCase(Locale.US)));
        music.add(new Entry(VISUALIZER, "Music visualizer"));
        if (s.vehicle != Vehicle.SILVERADO) music.add(new Entry(SOUND, "Sound (EQ, Calibrate, adaptive; or two-finger swipe up)"));
        if (s.vehicle != Vehicle.SILVERADO) music.add(new Entry(PLAYER, "Lossless player (your files, with room correction)"));
        add(out, "Music", music);

        List<Entry> fuel = new ArrayList<>();
        fuel.add(new Entry(FUEL, "Fuel: calibrate at fill-up"));
        add(out, "Fuel", fuel);

        List<Entry> diag = new ArrayList<>();
        if (s.vehicle == Vehicle.SILVERADO) diag.add(new Entry(FULL_TEST, "Full truck test (Silverado, about 10 minutes, reads only)"));
        if (s.vehicle == Vehicle.SILVERADO) diag.add(new Entry(FIND_LINK, "Find truck link only (Silverado)"));
        if (s.vehicle == Vehicle.SILVERADO) diag.add(new Entry(SCAN_GM, "Scan GM values only (Silverado)"));
        if (s.linked && s.vehicle == Vehicle.PORSCHE) diag.add(new Entry(CROSS, "GET CROSS-CHECK DATA (guided, 5 minutes, after Durametric)"));
        if (s.vehicle == Vehicle.PORSCHE) diag.add(new Entry(CABLE_TEST, "USB CABLE TEST (Durametric cable in this unit, one tap, reads only)"));
        if (s.linked && s.codes) diag.add(new Entry(CODES, "Trouble codes (read and clear)"));
        if (s.linked) diag.add(new Entry(TUNE_LOG, "Tune log"));
        diag.add(new Entry(NORMAL, s.normalProgress == null ? "Normal readings"
                : "Normal readings (" + s.normalProgress.replaceFirst("^Learning normal: ", "learning: ") + ")"));
        if (s.linked && s.vehicle != Vehicle.SILVERADO)
            diag.add(new Entry(SCAN, s.scanProgress == null ? "Scan all values (engine idling warm, in Park)"
                    : "Scan all values: " + s.scanProgress));
        if (s.linked && s.vehicle == Vehicle.JEEP) diag.add(new Entry(FLASH_CHECK, "Check computer matches backup (engine off, reads only)"));
        if ((s.vehicle == Vehicle.JEEP || s.vehicle == Vehicle.PORSCHE) && s.powerLine != null) diag.add(new Entry(POWER_RUN, s.powerLine));
        if ((s.vehicle == Vehicle.JEEP || s.vehicle == Vehicle.PORSCHE) && s.brakeLine != null) diag.add(new Entry(BRAKE_TEST, s.brakeLine));
        diag.add(new Entry(TRAIL, "Trail log (GPS track, grade, roll and pitch, saved as GPX): " + onOff(s.trailOn)));
        if (s.linked && s.vehicle == Vehicle.JEEP) diag.add(new Entry(TESTS, "Engine tests (diagnosis only: injector off, purge, pump)"));
        if (s.vehicle == Vehicle.PORSCHE) diag.add(new Entry(DRIVE_REPORT, "Drive report (warm-up, boost, banks, trends)"));
        if (s.vehicle == Vehicle.JEEP) diag.add(new Entry(DRIVE_REPORT, "Drive report (warm-up, idle MAP and trim, volts, trends)"));
        diag.add(new Entry(LOGS, "Drive logs"));
        if (s.vehicle != Vehicle.SILVERADO) {                     // the Kenwood stereo link is not for the Silverado
            diag.add(new Entry(LISTEN, "Listen mode (Kenwood stereo Bluetooth)"));
            diag.add(new Entry(PROBE, "Stereo probe (read Kenwood sound settings)"));
        }
        add(out, "Diagnostics", diag);

        List<Entry> app = new ArrayList<>();
        app.add(new Entry(AUTO_START, "Auto-start with Bluetooth device: " + (s.autoStart == null ? "off" : s.autoStart)));
        app.add(new Entry(KINDLE, "Kindle board (e-ink status page on port 8080): " + onOff(s.kindleBoard)));
        app.add(new Entry(UPDATE, "Check for update"));
        app.add(new Entry(CRASH, "Last crash report (to send for a fix)"));
        add(out, "App", app);
        return out;
    }

    /** "Jeep Center", "Cayenne Center" or "Silverado Center". */
    public static String centerTitle(Vehicle v) { return (v == null ? Vehicle.JEEP : v).logTag() + " Center"; }

    private static void add(List<Group> out, String title, List<Entry> entries) {
        if (!entries.isEmpty()) out.add(new Group(title, entries));
    }

    private static String onOff(boolean on) { return on ? "on" : "off"; }

    static String fastLabel(String fast) {
        if ("on".equals(fast)) return "Fast refresh (experimental): ON";
        if ("backed_off".equals(fast)) return "Fast refresh: turned itself off (readings went missing). Tap to try again";
        return "Fast refresh (experimental): off";
    }

    /** "Speed correction: +3.6%", "-2.5%" or "0%". */
    public static String correctionLabel(double pct) {
        double p = Math.round(SpeedCorrection.clamp(pct) * 10) / 10.0;
        if (p == 0) return "Speed correction: 0%";
        return String.format(Locale.US, "Speed correction: %+.1f%%", p);
    }
}
