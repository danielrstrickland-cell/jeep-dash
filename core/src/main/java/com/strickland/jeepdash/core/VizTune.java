package com.strickland.jeepdash.core;

import java.util.HashMap;
import java.util.Map;

/** The visualizer's TUNE settings. Every look keeps its own values, each inside a fixed range. */
public final class VizTune {
    /** One slider or on/off switch. */
    public static final class Knob {
        public final String id, label;
        public final float min, max, def;
        public final boolean toggle;
        /** For a pick-one knob: the name of each whole-number value from min up; null for sliders and switches. */
        public final String[] choices;

        Knob(String id, String label, float min, float max, float def) {
            this(id, label, min, max, def, false);
        }

        Knob(String id, String label, float min, float max, float def, boolean toggle) {
            this(id, label, min, max, def, toggle, null);
        }

        Knob(String id, String label, float min, float max, float def, boolean toggle, String[] choices) {
            this.choices = choices;
            this.id = id;
            this.label = label;
            this.min = min;
            this.max = max;
            this.def = def;
            this.toggle = toggle;
        }
    }

    private static Knob slider(String id, String label, float min, float max, float def) {
        return new Knob(id, label, min, max, def);
    }

    private static Knob toggle(String id, String label) { return new Knob(id, label, 0, 1, 1, true); }

    private static Knob toggleOff(String id, String label) { return new Knob(id, label, 0, 1, 0, true); }

    /** Sharp, Balance or Smooth: how far a heavy 3D look may lower its detail to keep the frame rate. */
    private static Knob priority() { return new Knob("priority", "Priority", 0, 2, 1, false, PRIORITY); }

    /**
     * Not a look: the settings every look shares, on the hidden menu's Effects tab. Kept under its own number
     * so it saves and loads with the looks' settings.
     */
    public static final int GLOBAL = 99;
    /**
     * The Quality choices, as steady frame rates the tablet's 90 Hz screen can show evenly: every third screen
     * refresh (30), every second (45) or every one (90).
     */
    public static final String[] QUALITY = {"Max \u00B7 30", "Balanced \u00B7 45", "Smooth \u00B7 90", "Auto"};
    private static final float[] TARGET_FPS = {30, 45, 90, 30};
    /** Auto: full detail, each look at the steadiest rate the graphics test measured for it (30 until tested). */
    public static final int AUTO = 3;

    /**
     * For Auto: screen refreshes per picture that a look measured at {@code frameMs} (its slower of GPU and main
     * thread time) can hold, keeping 20% spare: every refresh, every second, or every third.
     */
    public static int autoPace(double frameMs, float refreshHz) {
        double refresh = 1000.0 / refreshHz;
        for (int n = 1; n < 3; n++) if (frameMs <= refresh * n * 0.8) return n;
        return 3;
    }

    /** How many screen refreshes each picture stays up for, at this refresh rate. */
    public static int pace(int quality, float refreshHz) {
        float target = TARGET_FPS[Math.max(0, Math.min(3, quality))];
        return Math.max(1, Math.round(refreshHz / target));
    }

    /** The priority choices for the heavy 3D looks, and the lowest detail each allows. */
    public static final String[] PRIORITY = {"Sharp", "Balance", "Smooth"};
    private static final float[] FLOOR = {1f, 0.6f, 0.3f};

    /** The lowest share of the Quality detail the look may drop to when frames run slow. */
    public static float floor(int priority) { return FLOOR[Math.max(0, Math.min(2, priority))]; }
    public static final int MAX_QUALITY = 0, BALANCED = 1, SMOOTH_90 = 2;
    private static final float[] DETAIL = {1f, 0.9f, 0.6f, 1f};

    /** How much of full resolution the 3D looks draw at, for a Quality choice. */
    public static float detail(int quality) { return DETAIL[Math.max(0, Math.min(3, quality))]; }
    private static final Knob[] EFFECTS = {
            slider("bloom", "Glow (bloom)", 0, 1.5f, 0.7f),
            slider("crt", "CRT filter", 0, 1, 0),
            slider("blend", "Blend between looks", 0, 2, 0.6f),
            slider("storm", "Particle storm", 0, 1, 0.4f),
            slider("delay", "Speaker delay", 0, 0.5f, 0.2f),
            toggle("autodelay", "Auto speaker delay"),
            slider("tilt", "G-meter tilt", 0, 2, 1),
            new Knob("quality", "Quality", 0, 3, BALANCED, false, QUALITY),
            toggleOff("fps", "Show FPS"),
            toggle("autohide", "Fade menu button"),
            toggleOff("dark", "Dark menus"),
    };

    private static final Knob GAIN = slider("gain", "Sensitivity", 0.5f, 2, 1);
    private static final Knob GLOW = slider("glow", "Background glow", 0, 1.5f, 1);
    private static final Knob FALL = slider("fall", "Fall speed", 0.4f, 3, 1);
    private static final Knob CAPS = toggle("caps", "Peak caps");
    /**
     * The looks that can be chosen, by number: blocks, smooth, bass ring, swirl. Number 2 was the boom meters,
     * taken out; the numbers stay as they were so every look keeps its saved settings.
     */
    /** Ferrofluid (5) and lava lamp (8) were taken out too; their numbers stay so the rest keep their settings. */
    public static final int[] CHOICES = {0, 1, 3, 4, 6, 7, 9, 11, 12};   // street racer (10) retired too
    /** Look 6 was the milk-drop splash; it is now MilkDrop itself (projectM). */
    public static final int FERRO = 5, MILK = 6, ROAD = 7, LAVA = 8, MANDEL = 9, RACER = 10, SUBS = 11, DOLPHINS = 12;
    public static final int SMOOTH = 1;

    /** A saved look, or Smooth when it was the boom meters or makes no sense. */
    public static int savedLook(int saved) { return savedLook(saved, CHOICES); }

    /** A saved look, if it is one of these choices; otherwise Smooth. */
    public static int savedLook(int saved, int[] choices) {
        for (int c : choices) if (c == saved) return saved;
        return SMOOTH;
    }

    /** The look after this one, for the LOOK button. */
    public static int nextLook(int look) { return nextLook(look, CHOICES); }

    /** The next look among these choices (they are in order), round to the first. */
    public static int nextLook(int look, int[] choices) {
        for (int c : choices) if (c > look) return c;
        return choices[0];
    }

    /**
     * The looks on the Cayenne's head unit (a much smaller graphics chip): only the light ones, plus MilkDrop
     * when the head unit can run it. Blocks, Smooth, Bass ring, Swirl, MilkDrop, DEH display.
     */
    public static int[] porscheChoices(boolean milk) {
        return milk ? new int[]{0, 1, 3, 4, MILK, DOLPHINS} : new int[]{0, 1, 3, 4, DOLPHINS};
    }

    /** Indexed by look: blocks, smooth, (the boom meters' old place), bass ring, swirl. */
    private static final Knob[][] KNOBS = {
            {GAIN, GLOW, slider("width", "Bar width", 0.4f, 0.95f, 0.78f), FALL, CAPS},
            {GAIN, GLOW, slider("width", "Bar width", 0.4f, 0.95f, 0.72f), FALL, CAPS, toggle("3d", "3D bars"),
                    slider("depth", "3D depth", 0.2f, 2, 1)},
            {GAIN, GLOW},
            {GAIN, GLOW, slider("size", "Ring size", 0.6f, 1.4f, 1), slider("pulse", "Pulse", 0, 2, 1), CAPS},
            {GAIN, GLOW, slider("trail", "Trail length", 0.15f, 1.5f, 0.55f), slider("spin", "Spin", 0, 2, 1),
                    slider("zoom", "Zoom", 0, 2, 1), toggle("drops", "Droplets")},
            {GAIN, GLOW, slider("size", "Blob size", 0.6f, 1.4f, 1), slider("spikes", "Spike size", 0, 2, 1),
                    slider("shine", "Shine", 0, 1.5f, 1), slider("spin", "Spin", 0, 2, 0.5f), toggle("drops", "Droplets")},
            {toggle("drop", "Change on the drop"), slider("hold", "Hold at least", 5, 60, 15),
                    slider("sens", "Drop sensitivity", 0.5f, 2, 1),
                    new Knob("play", "Play", 0, 2, 1, false, new String[]{"All", "Favour \u2605", "Only \u2605"}),
                    slider("hue", "RPM colour shift", 0, 1, 0.5f), toggle("sway", "G-meter sway"),
                    toggle("names", "Preset name flash"), toggleOff("mglow", "Glow on MilkDrop")},
            {GAIN, GLOW, priority(), toggle("city", "City buildings"), slider("build", "Building height", 0, 4, 1),
                    slider("bwidth", "Building width", 0.5f, 1.5f, 1), slider("turns", "Turn strength", 0, 2, 1),
                    slider("pace", "Speed feel", 0.5f, 2, 1), toggleOff("flip", "Flip turns")},
            {GAIN, GLOW, slider("blobs", "Blobs", 3, 8, 6), slider("flow", "Flow speed", 0, 2, 1),
                    slider("heat", "Heat glow", 0, 1.5f, 1)},
            {GAIN, GLOW, priority(), slider("dive", "Dive speed", 0, 2, 1), slider("spin", "Spin", 0, 2, 0.3f),
                    toggle("rpmdive", "RPM sets dive speed")},
            {GAIN, GLOW, slider("under", "Underglow", 0, 2, 1), slider("pace", "Speed feel", 0.5f, 2, 1),
                    toggle("hud", "Racing overlay")},
            {GAIN, priority(), new Knob("motion", "Motion", 0, 1, 0, false, new String[]{"Slowed", "Real speed"}),
                    slider("angle", "Camera angle", 5, 80, 38), slider("zoom", "Zoom", 0.6f, 2.5f, 1),
                    slider("drive", "Excursion", 0, 2, 1), slider("stiff", "Stiffness", 0.5f, 2, 1),
                    slider("damp", "Damping", 0.5f, 2, 1), slider("tune", "Box tune", 25, 45, 34),
                    toggle("box", "Show box"), toggle("cut", "Cutaway (box off)"),
                    toggle("readout", "Excursion readout"), toggle("port", "Port air"),
                    toggle("rings", "LED ring"), toggle("sway", "Camera sway")},
            {GAIN, new Knob("mode", "Display", 0, 6, 0, false,
                    new String[]{"Dolphin", "Race", "Clock", "VU", "Cube", "Piston", "Clips"}),
                    new Knob("color", "Display colour", 0, 2, 0, false, new String[]{"OEL", "P9000", "Profile"}),
                    new Knob("tint", "P9000 colour", 0, 3, 0, false, new String[]{"Blue", "Green", "Yellow", "Orange"}),
                    slider("jump", "Dolphin jumps", 0, 2, 1), slider("halo", "Glow", 0, 1.5f, 1),
                    toggle("grid", "Dot grid"), toggle("text", "Track and time"), toggle("side", "Level column"), slider("clipfps", "Clip speed", 4, 30, 12)},
    };
    private static final Knob[] SHARED = {GAIN, GLOW};

    private final Map<String, Float> values = new HashMap<>();

    public static Knob[] knobs(int look) {
        if (look == GLOBAL) return EFFECTS;
        return look >= 0 && look < KNOBS.length ? KNOBS[look] : SHARED;
    }

    /** True for knobs measured in seconds rather than percent. */
    /** A unit shown after the plain value (degrees, hertz), or null to show it as a percent or seconds. */
    public static String unit(String id) {
        if (id.equals("angle")) return "\u00B0";
        if (id.equals("tune")) return " Hz";
        if (id.equals("hold")) return " s";
        if (id.equals("clipfps")) return " fps";
        return null;
    }

    public static boolean seconds(String id) { return id.equals("trail") || id.equals("blend") || id.equals("delay"); }

    private static Knob knob(int look, String id) {
        for (Knob k : knobs(look)) if (k.id.equals(id)) return k;
        return null;
    }

    /** The value of a knob on a look; 1 for a knob that look does not have, so it changes nothing. */
    public float get(int look, String id) {
        Knob k = knob(look, id);
        if (k == null) return 1;
        Float v = values.get(look + "." + id);
        return v == null ? k.def : v;
    }

    public boolean on(int look, String id) { return get(look, id) >= 0.5f; }

    public void set(int look, String id, float v) {
        Knob k = knob(look, id);
        if (k == null || Float.isNaN(v)) return;
        if (k.toggle) v = v >= 0.5f ? 1 : 0;
        if (k.choices != null) v = Math.round(v);
        values.put(look + "." + id, Math.max(k.min, Math.min(k.max, v)));
    }

    /** Where the knob sits along its slider, 0..1. */
    public float at(int look, String id) {
        Knob k = knob(look, id);
        return k == null ? 0 : (get(look, id) - k.min) / (k.max - k.min);
    }

    public void setAt(int look, String id, float t) {
        Knob k = knob(look, id);
        if (k != null) set(look, id, k.min + (k.max - k.min) * Math.max(0, Math.min(1, t)));
    }

    public void reset(int look) { values.keySet().removeIf(key -> key.startsWith(look + ".")); }

    public String save() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Float> e : values.entrySet()) sb.append(e.getKey()).append('=').append(e.getValue()).append(';');
        return sb.toString();
    }

    /** Reads what save() wrote. Anything it does not understand is skipped. */
    public static VizTune load(String saved) {
        VizTune t = new VizTune();
        if (saved == null) return t;
        for (String part : saved.split(";")) {
            int eq = part.indexOf('='), dot = part.indexOf('.');
            if (dot <= 0 || eq <= dot + 1) continue;
            try {
                t.set(Integer.parseInt(part.substring(0, dot)), part.substring(dot + 1, eq), Float.parseFloat(part.substring(eq + 1)));
            } catch (NumberFormatException ignored) {
                // skip it
            }
        }
        return t;
    }
}
