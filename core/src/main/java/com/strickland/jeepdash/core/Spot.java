package com.strickland.jeepdash.core;

import java.util.Locale;

/** A saved spot: a place the owner marked (kept on the tablet, drawn as a pin, exported to GPX, found by search). */
public final class Spot {
    public enum Category {
        TRAILHEAD("Trailhead", "trailhead trail", "#4cd964"), GAS("Gas", "gas fuel station", "#ffb300"), PARTS("Parts", "parts store auto", "#4da3ff"),
        CAMP("Camp", "camp camping", "#b388ff"), OTHER("Other", "", "#ff7a59");
        public final String label, words, color;
        Category(String label, String words, String color) { this.label = label; this.words = words; this.color = color; }

        public static Category of(String s) {
            if (s != null) for (Category c : values()) if (c.name().equalsIgnoreCase(s) || c.label.equalsIgnoreCase(s)) return c;
            return OTHER;
        }
    }

    public String id, name, note = "", photo;
    public Category category = Category.OTHER;
    public double lat, lon;
    public long timeMs;

    public Spot(String id, String name, double lat, double lon) { this.id = id; this.name = name; this.lat = lat; this.lon = lon; }

    public String title() { return name == null || name.trim().isEmpty() ? String.format(Locale.US, "Spot %.4f, %.4f", lat, lon) : name.trim(); }
}
