package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Off-road helpers, no Android: bearing and compass words, the "back to the truck" pin (saved as text lines on the tablet), and the
 * slope shown on the compass panel with its source named. Nothing here is estimated: a slope is only given from GPS altitude change over
 * distance ({@link TrailLog}'s smoothed grade) or the tablet's own tilt reading, and the panel says which.
 */
public final class OffRoad {
    private OffRoad() { }

    private static final String[] POINTS = {"N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"};

    /** Initial great-circle bearing from a to b in degrees 0..360. */
    public static double bearing(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2), dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2), x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
    }

    /** 16-point compass word for a bearing. */
    public static String compass16(double deg) {
        int i = (int) Math.round((((deg % 360) + 360) % 360) / 22.5) % 16;
        return POINTS[i];
    }

    /** "430 ft SW (221 deg)" from a point to the pin. */
    public static String toPinText(double fromLat, double fromLon, double pinLat, double pinLon) {
        double d = TrailLog.metres(fromLat, fromLon, pinLat, pinLon), b = bearing(fromLat, fromLon, pinLat, pinLon);
        return MapSearch.distanceText(d) + " " + compass16(b) + " (" + Math.round(b) + " deg)";
    }

    /** Where the arrow on the compass should point: the pin's bearing minus the heading (positive = to the right). NaN without a heading. */
    public static double relativeBearing(double pinBearing, double heading) {
        if (Double.isNaN(heading)) return Double.NaN;
        double r = ((pinBearing - heading) % 360 + 540) % 360 - 180;
        return r;
    }

    /** The truck pin: where the Jeep was left. */
    public static final class Pin {
        public final double lat, lon;
        public final long timeMs;
        public final String note;
        public Pin(double lat, double lon, long timeMs, String note) { this.lat = lat; this.lon = lon; this.timeMs = timeMs; this.note = note == null ? "" : note; }
    }

    /** One text line: lat TAB lon TAB time TAB note (tabs and newlines in the note become spaces). */
    public static String encodePin(Pin p) {
        return String.format(Locale.US, "%.7f\t%.7f\t%d\t%s", p.lat, p.lon, p.timeMs, p.note.replace('\t', ' ').replace('\n', ' '));
    }

    public static Pin decodePin(String line) {
        if (line == null) return null;
        String[] f = line.split("\t", -1);
        if (f.length < 3) return null;
        try {
            double la = Double.parseDouble(f[0]), lo = Double.parseDouble(f[1]);
            if (Math.abs(la) > 90 || Math.abs(lo) > 180) return null;
            return new Pin(la, lo, Long.parseLong(f[2]), f.length > 3 ? f[3] : "");
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Where the slope figure came from. */
    public enum SlopeSource { GPS_ALTITUDE("GPS altitude change over the last 40 m or more"), TILT("the tablet's tilt sensor"), NONE("no reading");
        public final String label;
        SlopeSource(String l) { label = l; }
    }

    /**
     * The slope to show: the GPS-altitude grade when there is one (percent), else the dash's pitch (degrees converted to percent), else none.
     * pitchDeg may be NaN. Returns {percent, sourceOrdinal} with NaN percent for none.
     */
    public static double[] slope(double gpsGradePct, double pitchDeg) {
        if (!Double.isNaN(gpsGradePct)) return new double[]{gpsGradePct, SlopeSource.GPS_ALTITUDE.ordinal()};
        if (!Double.isNaN(pitchDeg)) return new double[]{Math.tan(Math.toRadians(pitchDeg)) * 100, SlopeSource.TILT.ordinal()};
        return new double[]{Double.NaN, SlopeSource.NONE.ordinal()};
    }

    public static String slopeText(double[] s) {
        SlopeSource src = SlopeSource.values()[(int) s[1]];
        if (Double.isNaN(s[0])) return "--";
        return String.format(Locale.US, "%+.0f%% (%s)", s[0], src.label);
    }

    /** Parked check: true when the Jeep has stood (speed under 1 mph) for the given time, the moment to offer dropping the truck pin. */
    public static boolean parkedFor(long standingMs, long needMs) { return standingMs >= needMs; }

    public static List<Pin> decodePins(String text) {
        List<Pin> out = new ArrayList<>();
        if (text == null) return out;
        for (String l : text.split("\n")) { Pin p = decodePin(l); if (p != null) out.add(p); }
        return out;
    }

    /** The map's one off-road source: points with a colour and a label. */
    public static final class Marks {
        private final StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        private boolean first = true;
        public Marks add(double lat, double lon, String color, String label) {
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"type\":\"Feature\",\"properties\":{\"c\":\"").append(TrailNotes.json(color)).append("\",\"n\":\"").append(TrailNotes.json(label == null ? "" : label))
                    .append("\"},\"geometry\":{\"type\":\"Point\",\"coordinates\":[").append(String.format(Locale.US, "%.6f,%.6f", lon, lat)).append("]}}");
            return this;
        }
        public String json() { return sb.toString() + "]}"; }
    }

    public static final String TRUCK_COLOR = "#00c8ff", FUEL_COLOR = "#ffb300", REPLAY_COLOR = "#ffffff";

    public static String alertColor(AlertPins.Type t) {
        switch (t) {
            case POLICE: return "#3a6bff";
            case SPEED_TRAP: return "#ff7a00";
            case CRASH: return "#ff2d2d";
            case CLOSED: return "#b00020";
            default: return "#ffd60a";
        }
    }
}
