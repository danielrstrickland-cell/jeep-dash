package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The Settings screen's content: ten sections, each with titled groups of rows. A row is a toggle, a choice (segmented
 * control), a value row (shows its current value and opens something) or plain information. Rows reuse the ids of
 * {@link DashMenu} where the dash menu has the same thing, so the same action runs from either place. The Android side
 * (SettingsActivity) draws the rows, reads and writes each one's setting and runs the tap; this class only says what
 * exists for the vehicle and look, so it can be tested without Android.
 */
public final class SettingsModel {
    private SettingsModel() { }

    public enum Kind { TOGGLE, CHOICE, VALUE, INFO }

    // ids that exist only in Settings (the rest are DashMenu ids)
    public static final String DONGLE_STATUS = "dongle_status", RECORD_ALL_LOG = "record_all_log", SHARE_WIFI = "share_wifi", AUTO_SHARE = "auto_share",
            DEBUG_BUNDLE = "debug_bundle", OVERHEAT = "overheat", CHARGING = "charging", KEY_ON = "key_on", PARKED = "parked",
            MAP_OPEN = "map_open", MAP_VIEW = "map_view", MAP_TRAILS = "map_trails", MAP_PUBLIC = "map_public", MAP_HEADING = "map_heading",
            MAP_METRIC = "map_metric", MAP_WIFI = "map_wifi", GPS = "gps", UNITS = "units",
            OFFLINE_ALL = "offline_all", OFFLINE_STATUS = "offline_status", MANUAL = "manual", MILKDROP = "milkdrop", MAP_AREAS = "map_areas",
            MAINT_DUE = "maint_due", MAINT_LOG = "maint_log", MAINT_ISSUES = "maint_issues", MAINT_MANUAL = "maint_manual", MAINT_JEEP_ONLY = "maint_jeep_only",
            BUILD = "build", LIC_PROJECTM = "lic_projectm", LIC_PRESETS = "lic_presets", LIC_OSM = "lic_osm", LIC_FONTS = "lic_fonts",
            LIC_MAPLIBRE = "lic_maplibre", PERF_VIEW = "perf_view", PERF_ON = "perf_on";

    public static final String[] VEHICLES = {"Jeep", "Cayenne", "Silverado"};

    public static final class Row {
        public final String id, title, subtitle;
        public final Kind kind;
        /** Choices for a CHOICE row, in order; empty for the others. */
        public final List<String> options;
        /** Extra words that find the row in search (not shown). */
        public final String keywords;
        Section section;
        Group group;

        Row(String id, Kind kind, String title, String subtitle, String keywords, List<String> options) {
            this.id = id; this.kind = kind; this.title = title; this.subtitle = subtitle == null ? "" : subtitle;
            this.keywords = keywords == null ? "" : keywords; this.options = options;
        }
        public Section section() { return section; }
        public Group group() { return group; }
    }

    public static final class Group {
        public final String title;
        public final List<Row> rows = new ArrayList<>();
        Group(String title) { this.title = title; }
    }

    public static final class Section {
        public final String id, title, glyph;
        /** Index into HomePalette.tint for the badge colour. */
        public final int tint;
        public final List<Group> groups = new ArrayList<>();
        Section(String id, String title, String glyph, int tint) { this.id = id; this.title = title; this.glyph = glyph; this.tint = tint; }

        public List<Row> rows() {
            List<Row> out = new ArrayList<>();
            for (Group g : groups) out.addAll(g.rows);
            return out;
        }
    }

    // ---------------- building ----------------

    private static final class B {
        final List<Section> out = new ArrayList<>();
        Section s;
        Group g;
        void section(String id, String title, String glyph, int tint) { s = new Section(id, title, glyph, tint); out.add(s); g = null; }
        void group(String title) { g = new Group(title); s.groups.add(g); }
        Row add(Row r) { r.section = s; r.group = g; g.rows.add(r); return r; }
        void toggle(String id, String title, String sub, String kw) { add(new Row(id, Kind.TOGGLE, title, sub, kw, Collections.<String>emptyList())); }
        void value(String id, String title, String sub, String kw) { add(new Row(id, Kind.VALUE, title, sub, kw, Collections.<String>emptyList())); }
        void info(String id, String title, String sub, String kw) { add(new Row(id, Kind.INFO, title, sub, kw, Collections.<String>emptyList())); }
        void choice(String id, String title, String sub, String kw, String... opts) {
            add(new Row(id, Kind.CHOICE, title, sub, kw, Collections.unmodifiableList(java.util.Arrays.asList(opts))));
        }
    }

    /** All sections for the vehicle and the dash's current look. Only what applies is listed. */
    public static List<Section> build(Vehicle vehicle, String look) {
        Vehicle v = vehicle == null ? Vehicle.JEEP : vehicle;
        boolean jeep = v == Vehicle.JEEP, silverado = v == Vehicle.SILVERADO, porsche = v == Vehicle.PORSCHE;
        B b = new B();

        b.section("car", "Car and connection", "⚡", 0);
        b.group("Vehicle");
        b.choice(DashMenu.VEHICLE, "Vehicle", "The app restarts set up for the vehicle you pick", "car truck switch jeep cayenne silverado porsche chevy", VEHICLES);
        b.value(DashMenu.SPEED_CORRECTION, "Speed correction", "Fixes a speedometer that reads high or low, from -15 to +15 percent", "speedometer tire size gearing mph");
        b.value(DashMenu.FUEL, "Fuel: calibrate at fill-up", "Teach the dash your real fuel use", "mpg gallons tank economy flow");
        if (porsche) b.value(DashMenu.SERVICE, "Oil service", "Tap when changed, or to set the interval", "oil change countdown interval");
        b.group("Dongle");
        b.info(DONGLE_STATUS, "Status", "Whether the dongle is connected and how fast it reads", "link connected bluetooth reads");
        b.value(DashMenu.BLUETOOTH, "Pair the dongle", "Opens Android Bluetooth settings", "bluetooth pairing gwbt");
        b.value(DashMenu.AUTO_START, "Auto-start with Bluetooth device", "Opens the app when the dongle or stereo connects", "autostart launch connect boot");
        if (jeep) b.toggle(DashMenu.FAST, "Fast refresh", "62500 baud reads, more updates per second (experimental)", "experimental baud speed rate");
        b.value(DashMenu.LINK_REPORT, "Link report", "Connection, values and notes as photo pages", "report photo connection");
        b.value(DashMenu.LINK_LOG, "Share link log", "For troubleshooting the connection", "log troubleshoot share send");
        b.group("Engine computer");
        if (jeep) b.choice(DashMenu.COMPUTER, "Computer in the Jeep", "Auto reads its part number. The link status above says which one it is", "ram pcm ecu swap jtec 5.9 donor", EngineComputer.PICKS);
        if (jeep) b.value(DashMenu.FLASH_CHECK, "Check computer matches backup", "Engine off, reads only", "flash backup pcm ecu verify");
        b.toggle(DashMenu.RECORD_ALL, "Record everything in the drive log", "Every value, not only those on screen; each updates less often", "log all values drive record");

        b.section("looks", "Looks and gauges", "◖", 2);
        b.group("Look");
        b.value(DashMenu.SWITCH_LOOK, "Switch look", "Steps to the next look for this vehicle", "theme style xp jeep holo retro watch gt terminal");
        if (jeep) {
            b.value(DashMenu.XP_SCHEME, "XP window colour", "XP look only", "xp colour color scheme blue olive silver");
            b.value(DashMenu.XP_MODE, "Brightness and auto night", "XP look: Auto uses the light sensor, else sunset and sunrise", "night dark light day brightness auto sensor sunset");
            b.value(DashMenu.JEEP_BACKLIGHT, "Jeep backlight", "Jeep style look only", "backlight colour color white amber green");
        }
        b.group("Gauges");
        b.value(DashMenu.EDIT, "Edit gauges", "Move, resize and change gauges", "layout move resize");
        b.value(DashMenu.ADD, "Add a gauge", "Pick a gauge to put on the dash", "new gauge widget");
        b.toggle(DashMenu.SNAP, "Snap to grid", "Gauges line up when you move them", "grid align");
        if (HoloFace.isHolo(look)) b.value(DashMenu.ADD_TRUCK, "Put the 3D truck back", "If you removed it from the Holo layout", "truck restore");
        b.value(DashMenu.RESET, "Reset this look's layout", "Puts the gauges back to the original layout", "original default restore");
        b.value(UNITS, "Units", "Each gauge has its own unit: Edit gauges, then tap a gauge", "units imperial metric fahrenheit celsius mph kph psi");

        b.section("truck", "3D truck and graphics", "▲", 6);
        b.group("3D truck");
        b.value(DashMenu.TRUCK, "Truck model, lighting and motion", "Model slots, how hard it leans, lighting", "model slot glb lighting motion lean");
        b.value(DashMenu.PROFILE, "Benchmark and debug run", "About 3 minutes", "benchmark profile test frame");
        b.group("Performance");
        b.choice(DashMenu.QUALITY, "Quality mode", "Ultra, High or Saver", "quality ultra high saver battery", QualityMode.MODES);
        b.choice(DashMenu.FPS, "Frame rate", "Auto follows the screen and heat", "fps frames refresh 60 30 hz", "Auto", "Max", "60", "30");
        b.choice(DashMenu.MODEL_DETAIL, "3D truck detail", "Lite uses a lighter truck file", "model detail lite triangles", "Auto", "Lite");
        b.choice(DashMenu.RES, "3D resolution", "1080p renders smaller, then scales up", "resolution 1080p render scale", "Full", "1080p");
        b.group("Effects");
        b.toggle(DashMenu.EFFECTS, "Hologram effects", "Scan lines, glow and shimmer", "holo glow bloom");
        b.toggle(DashMenu.CALM, "Calm while moving", "Quieter effects while the vehicle is moving", "motion drive");
        b.toggle(DashMenu.HEAT, "Heat protection", "Lowers the 3D quality when the tablet gets hot", "thermal hot temperature tablet throttle");
        b.value(DashMenu.GFX_TOGGLES, "Graphics toggles (testing)", "Turn layers off to find a slowdown", "layers debug");
        b.value(DashMenu.GFX_SCALE, "Resolution scale (testing)", "Try a different render size", "scale debug");

        b.section("sound", "Sound and visualizer", "♪", 4);
        b.group("Sound");
        if (!silverado) b.value(DashMenu.SOUND, "Sound", "EQ, calibrate, adaptive", "eq equalizer calibrate adaptive bass treble room");
        b.toggle(DashMenu.MUSIC_BUTTON, "Music button", "Shows a music button and now-playing on the dash", "now playing notification");
        b.value(DashMenu.VOLUME, "Volume follows speed", "Raises the volume with speed (experimental)", "loud road noise experimental");
        b.group("Visualizer and player");
        b.value(DashMenu.VISUALIZER, "Music visualizer", "Spectrum and MilkDrop", "milkdrop projectm spectrum");
        if (!silverado) b.value(DashMenu.PLAYER, "Lossless player", "Your files, with room correction", "flac music files");
        if (!silverado) {
            b.group("Kenwood stereo");
            b.value(DashMenu.LISTEN, "Listen mode", "Kenwood stereo Bluetooth", "kenwood stereo head unit");
            b.value(DashMenu.PROBE, "Stereo probe", "Read the Kenwood's sound settings", "kenwood probe read");
        }

        b.section("map", "Map and GPS", "⌖", 1);
        b.group("Map");
        if (jeep) {
            b.value(MAP_OPEN, "Open the map", "Jeep Center, Map tab", "map open");
            b.choice(MAP_VIEW, "Map view", "Theme, Topo or Satellite", "satellite topo theme imagery", "Theme", "Topo", "Satellite");
            b.toggle(MAP_TRAILS, "Trails and dirt", "Draws tracks, paths and unpaved roads thick", "overlay offroad trail");
            b.toggle(MAP_PUBLIC, "Public land", "National, state and local land (PAD-US)", "overlay blm forest park");
            b.toggle(MAP_HEADING, "Heading up", "Turns the map to your direction; off keeps north up", "north up orientation rotate");
            b.choice(MAP_METRIC, "Colour a drive by", "What the drawn drive line shows", "color segment speed coolant trim misfire grade rpm", "Speed", "Coolant", "Fuel trim", "Misfires", "Grade", "RPM");
            b.toggle(MAP_WIFI, "Map downloads on Wi-Fi only", "Saves mobile data", "wifi download cellular");
        } else {
            b.info(MAP_OPEN, "Map", "The map is part of the Jeep Center, for the Jeep", "map jeep only");
        }
        b.group("GPS");
        b.toggle(DashMenu.TRAIL, "Trail log", "Records the GPS track, grade, roll and pitch as GPX", "gpx track record route");
        b.value(GPS, "Location permission", "GPS runs only while a log or the map is open; opens the app's Android settings", "location gps permission");

        b.section("watch", "Watches and alerts", "≋", 3);
        b.group("Watches");
        if (jeep) b.value(DashMenu.STALL_WATCH, "Hot stall watch", "Fast reads of a few values; saves a capture if the engine stalls", "stall crank capture hot");
        b.value(DashMenu.NORMAL, "Normal readings", "Learns what is normal for this vehicle and alerts on a change", "learning alerts baseline");
        if (jeep) {
            b.info(OVERHEAT, "Overheat guard", "Always on: warns above 225F or when coolant climbs fast at idle", "coolant temperature fan");
            b.info(CHARGING, "Charging check", "Always on: warns when charging volts are out of range", "alternator battery volts");
            b.info(KEY_ON, "Key-on check", "Always on: checks the battery and sensors when the key is turned on, engine off", "key on battery");
            b.info(PARKED, "Parked drain", "Always on: notes the socket volts while parked to spot a battery drain", "battery drain parked overnight");
        }
        b.group("Trouble codes");
        b.value(DashMenu.CODES, "Trouble codes", "Read and clear", "dtc check engine light");

        b.section("log", "Logging and sharing", "▤", 5);
        b.group("Drive logs");
        b.value(DashMenu.LOGS, "Drive logs", "Share or send the saved drives", "csv files share");
        b.value(DashMenu.DRIVE_REPORT, "Drive report", "Warm-up, trims, volts and trends", "report trends");
        b.toggle(RECORD_ALL_LOG, "Record everything in the drive log", "Every value, not only those on screen", "log all values");
        b.group("Auto-share");
        b.value(AUTO_SHARE, "Auto-share folder", "Copies each finished log to a Drive folder", "drive folder upload google");
        b.toggle(SHARE_WIFI, "Send on Wi-Fi only", "Logs wait for Wi-Fi", "wifi cellular data");
        b.group("Performance");
        b.value(PERF_VIEW, "Performance summary", "Slowest and fastest screens, stalls, tablet load", "slow fast speed lag jank frames cpu memory timing");
        b.toggle(PERF_ON, "Record performance", "Light timing, sent with the other logs", "perf profile jank stall");
        b.group("Troubleshooting");
        b.value(DEBUG_BUNDLE, "Debug bundle", "One zip for a bug report (Jeep Center, Logs)", "zip bug report support");
        b.value(DashMenu.CRASH, "Last crash report", "To send for a fix", "crash error");

        b.section("downloads", "Downloads and offline", "⇩", 6);
        b.group("Offline");
        b.value(OFFLINE_ALL, "Download everything for offline", "Runs every one-time download in turn", "offline download all");
        b.info(OFFLINE_STATUS, "Status", "What is on the tablet", "offline ready");
        b.group("Pieces");
        if (jeep) b.value(MANUAL, "Service manual", "Manual text and diagrams (Maintenance, Manual)", "charm.li pdf repair");
        b.value(MILKDROP, "MilkDrop preset pack", "For the visualizer; downloads with Download everything", "presets projectm visualizer");
        if (jeep) b.value(MAP_AREAS, "Map areas", "Pick and download areas in the Map tab", "tiles offline region");

        b.section("maint", "Maintenance", "⚙", 7);
        b.group("Maintenance");
        if (jeep || porsche) {
            b.value(MAINT_DUE, "Odometer and due list", jeep ? "Your odometer, the severe schedule and reminders" : "Your odometer, your service items and reminders", "oil odometer miles schedule intervals reminders due");
            b.value(MAINT_LOG, "Service log", "Every record; export a CSV", "history records csv");
            b.value(MAINT_ISSUES, "Issues", "Open and fixed problems with notes", "problems repairs");
            if (jeep) b.value(MAINT_MANUAL, "Manuals", "Your PDFs, saved pages and search", "pdf search");
        } else {
            b.info(MAINT_JEEP_ONLY, "Maintenance", "The due list and service log are for the Jeep and the Cayenne", "oil schedule");
        }

        b.section("about", "About and updates", "i", 8);
        b.group("App");
        b.info(BUILD, "App build", "Version and build number", "version number");
        b.value(DashMenu.UPDATE, "Check for update", "Looks for a newer build", "upgrade new version download install");
        b.group("Licenses and credits");
        b.info(LIC_PROJECTM, "projectM", "MilkDrop visualizer engine, LGPL 2.1", "lgpl license milkdrop");
        b.info(LIC_PRESETS, "Visualizer presets", "Preset pack by its authors, each under its own licence", "presets license");
        b.info(LIC_OSM, "OpenStreetMap", "Map data © OpenStreetMap contributors (ODbL); tiles by OpenFreeMap", "osm openfreemap attribution odbl map");
        b.info(LIC_MAPLIBRE, "MapLibre", "Map drawing library, BSD 2-clause", "maplibre license");
        b.info(LIC_FONTS, "Fonts", "Open fonts under the SIL Open Font License (OFL)", "ofl font license");
        if (porsche) {                      // the 3D truck and the map are the Jeep's: the Cayenne's Settings leave them out
            java.util.Iterator<Section> it = b.out.iterator();
            while (it.hasNext()) { String id = it.next().id; if (id.equals("truck") || id.equals("map")) it.remove(); }
        }
        return b.out;
    }

    /** The row with this id, or null. */
    public static Row find(List<Section> all, String id) {
        for (Section s : all) for (Group g : s.groups) for (Row r : g.rows) if (r.id.equals(id)) return r;
        return null;
    }

    /** The section with this id, or null. */
    public static Section section(List<Section> all, String id) {
        for (Section s : all) if (s.id.equals(id)) return s;
        return null;
    }

    /** All rows, in order. */
    public static List<Row> rows(List<Section> all) {
        List<Row> out = new ArrayList<>();
        for (Section s : all) out.addAll(s.rows());
        return out;
    }
}
