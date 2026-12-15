package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What Home's live strip and tile subtitles say, worked out from plain numbers (nulls are values not known right now). */
public final class HomeStrip {
    private HomeStrip() { }

    public static final double OVERHEAT_F = 225;

    public static final class Item {
        public final String value, label;
        public final boolean bad;
        Item(String value, String label, boolean bad) { this.value = value; this.label = label; this.bad = bad; }
    }

    /** Speed, rpm, coolant, volts, long trim, each shown only when the car gives it; Jeep values, or the Cayenne's and the Silverado's own equivalents. */
    public static List<Item> values(Double speed, Double rpm, Double coolantF, Double volts, Double trimPct) {
        List<Item> out = new ArrayList<>();
        out.add(new Item(speed == null ? "--" : String.valueOf(Math.round(speed)), "mph", false));
        if (rpm != null) out.add(new Item(String.valueOf(Math.round(rpm)), "rpm", false));
        if (coolantF != null) out.add(new Item(Math.round(coolantF) + "°", "coolant", coolantF >= OVERHEAT_F));
        if (volts != null) out.add(new Item(String.format(Locale.US, "%.1f", volts), "volts", volts < 11.8));
        if (trimPct != null) out.add(new Item((trimPct > 0 ? "+" : "") + Math.round(trimPct) + "%", "long trim", Math.abs(trimPct) >= 25));
        return out;
    }

    /** The link word and what it says: LIVE "engine computer" and so on, from LinkService.Status's name. */
    public static String[] link(String status) {
        if (status == null) return new String[]{"OFF", "no link"};
        switch (status) {
            case "LIVE": return new String[]{"LIVE", "engine computer"};
            case "SEARCHING": return new String[]{"SEARCHING", "dongle"};
            case "CONNECTING": case "SETTING_UP": return new String[]{"CONNECTING", "dongle"};
            case "RECONNECTING": return new String[]{"RECONNECTING", "dongle"};
            case "BUSY": return new String[]{"BUSY", "other app"};
            case "PAUSED": return new String[]{"PAUSED", "dongle"};
            case "NO_PERMISSION": return new String[]{"NO ACCESS", "Bluetooth"};
            default: return new String[]{status, "link"};
        }
    }

    /** Alerts for the strip: codes stored, oil due or over, overheat. Empty when all is well. */
    public static List<String> alerts(Integer codes, Double oilMilesLeft, Double coolantF) {
        List<String> out = new ArrayList<>();
        if (coolantF != null && coolantF >= OVERHEAT_F) out.add("overheat " + Math.round(coolantF) + "°");
        if (codes != null && codes > 0) out.add(codes + (codes == 1 ? " code" : " codes"));
        String oil = oilHint(oilMilesLeft);
        if (oil != null && oilMilesLeft < 500) out.add(oil);
        return out;
    }

    public static boolean serious(Double coolantF) { return coolantF != null && coolantF >= OVERHEAT_F; }

    public static String oilHint(Double left) {
        if (left == null) return null;
        return left >= 0 ? String.format(Locale.US, "oil due in %,d mi", Math.round(left)) : String.format(Locale.US, "oil %,d mi over", Math.round(-left));
    }

    public static String codesHint(Integer count) {
        if (count == null) return "trouble codes";
        return count == 0 ? "none stored" : count + " stored";
    }

    public static String manualHint(int pages, boolean downloading) {
        if (downloading) return "downloading…";
        return pages > 0 ? String.format(Locale.US, "search %,d pages", pages) : "not downloaded yet";
    }
}
