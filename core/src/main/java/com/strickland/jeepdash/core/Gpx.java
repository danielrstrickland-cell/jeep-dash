package com.strickland.jeepdash.core;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** GPX 1.1 waypoints for the saved spots (every GPS app reads it). */
public final class Gpx {
    private Gpx() { }

    public static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&apos;"); break;
                default:
                    if (c >= 0x20 || c == '\n' || c == '\t') sb.append(c);       // XML 1.0 has no other control characters
            }
        }
        return sb.toString();
    }

    public static String write(List<Spot> spots, String creator) {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"").append(escape(creator)).append("\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
        for (Spot s : spots) {
            sb.append("  <wpt lat=\"").append(String.format(Locale.US, "%.6f", s.lat)).append("\" lon=\"").append(String.format(Locale.US, "%.6f", s.lon)).append("\">\n");
            if (s.timeMs > 0) sb.append("    <time>").append(iso.format(new Date(s.timeMs))).append("</time>\n");
            sb.append("    <name>").append(escape(s.title())).append("</name>\n");
            if (s.note != null && !s.note.trim().isEmpty()) sb.append("    <desc>").append(escape(s.note.trim())).append("</desc>\n");
            sb.append("    <type>").append(escape(s.category.label)).append("</type>\n");
            sb.append("  </wpt>\n");
        }
        sb.append("</gpx>\n");
        return sb.toString();
    }
}
