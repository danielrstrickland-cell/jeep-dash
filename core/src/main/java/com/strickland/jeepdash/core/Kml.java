package com.strickland.jeepdash.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * KML and KMZ lines, pure Java: unzips a KMZ, reads every Placemark's line geometry (LineString, also several inside a MultiGeometry) with its
 * name and attributes, clips the lines to a box and writes them as GeoJSON. Used for the Florida National Scenic Trail (the US Forest
 * Service's KMZ, federal data). Streams with SAX so a long trail is not held as a tree.
 */
public final class Kml {
    private Kml() { }

    /** One line of one Placemark. */
    public static final class Line {
        public final String name;
        public final Map<String, String> props;
        public final double[] lat, lon;

        Line(String name, Map<String, String> props, double[] lat, double[] lon) { this.name = name; this.props = props; this.lat = lat; this.lon = lon; }

        public int size() { return lat.length; }
    }

    private static final long MAX_UNZIPPED = 200L * 1024 * 1024;

    /** The KML text bytes: the file itself when it is KML, else the doc.kml (or the first .kml) inside a KMZ. Throws with plain words when it is neither. */
    public static byte[] kmlBytes(byte[] data) throws IOException {
        if (data == null || data.length < 4) throw new IOException("the file was empty");
        if (data[0] == 'P' && data[1] == 'K') {
            byte[] best = null;
            try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(data))) {
                ZipEntry e;
                while ((e = z.getNextEntry()) != null) {
                    String n = e.getName().toLowerCase(Locale.US);
                    if (e.isDirectory() || !n.endsWith(".kml")) continue;
                    ByteArrayOutputStream o = new ByteArrayOutputStream();
                    byte[] buf = new byte[32768];
                    int r;
                    long total = 0;
                    while ((r = z.read(buf)) > 0) {
                        total += r;
                        if (total > MAX_UNZIPPED) throw new IOException("the KMZ unpacks to more than 200 MB");
                        o.write(buf, 0, r);
                    }
                    if (n.equals("doc.kml") || n.endsWith("/doc.kml")) return o.toByteArray();
                    if (best == null) best = o.toByteArray();
                }
            }
            if (best == null) throw new IOException("the KMZ has no KML file inside");
            return best;
        }
        String head = new String(data, 0, Math.min(data.length, 2048), StandardCharsets.UTF_8).toLowerCase(Locale.US);
        if (head.contains("<kml")) return data;
        if (head.contains("<html") || head.contains("<!doctype html")) throw new IOException("the address gave a web page, not a KMZ or KML file");
        throw new IOException("the file is not a KMZ or KML");
    }

    /** Every line in a KML or KMZ. */
    public static List<Line> parse(byte[] data) throws IOException {
        byte[] kml = kmlBytes(data);
        final List<Line> out = new ArrayList<>();
        try {
            SAXParserFactory f = SAXParserFactory.newInstance();
            f.setNamespaceAware(false);
            try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Exception ignored) { /* not every parser has it */ }
            try { f.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Exception ignored) { /* ditto */ }
            SAXParser p = f.newSAXParser();
            p.parse(new InputSource(new ByteArrayInputStream(kml)), new Handler(out));
        } catch (SAXException | javax.xml.parsers.ParserConfigurationException e) {
            throw new IOException("the KML could not be read: " + e.getMessage());
        }
        return out;
    }

    private static String local(String q) {
        int c = q.indexOf(':');
        return c < 0 ? q : q.substring(c + 1);
    }

    private static final class Handler extends DefaultHandler {
        final List<Line> out;
        final StringBuilder text = new StringBuilder();
        int placemark;
        boolean inCoords;
        String name = "", dataName;
        Map<String, String> props = new LinkedHashMap<>();
        List<double[][]> lines = new ArrayList<>();
        int folderDepth;

        Handler(List<Line> out) { this.out = out; }

        @Override public void startElement(String uri, String ln, String q, Attributes a) {
            String n = local(q);
            text.setLength(0);
            if (n.equals("Placemark")) {
                placemark++;
                name = "";
                props = new LinkedHashMap<>();
                lines = new ArrayList<>();
            } else if (placemark > 0 && (n.equals("Data") || n.equals("SimpleData"))) {
                dataName = a.getValue("name");
            } else if (n.equals("coordinates")) {
                inCoords = true;
            }
        }

        @Override public void characters(char[] ch, int s, int l) {
            if (placemark > 0 && text.length() < 2_000_000) text.append(ch, s, l);
        }

        @Override public void endElement(String uri, String ln, String q) {
            String n = local(q);
            if (placemark > 0) {
                String t = text.toString().trim();
                switch (n) {
                    case "name": if (name.isEmpty() && dataName == null) name = t; break;
                    case "description": if (!t.isEmpty()) props.put("description", stripTags(t)); break;
                    case "value": if (dataName != null && !t.isEmpty()) props.put(dataName, t); dataName = null; break;
                    case "SimpleData": if (dataName != null && !t.isEmpty()) props.put(dataName, t); dataName = null; break;
                    case "coordinates": {
                        inCoords = false;
                        double[][] c = coords(t);
                        if (c[0].length >= 2) lines.add(c);
                        break;
                    }
                    case "Placemark": {
                        placemark--;
                        if (placemark == 0) for (double[][] c : lines) out.add(new Line(name, props, c[0], c[1]));
                        break;
                    }
                    default: break;
                }
            }
            text.setLength(0);
        }
    }

    /** "lon,lat[,alt] lon,lat ..." to {lat[], lon[]}; a pair that does not read is skipped. */
    static double[][] coords(String s) {
        String[] parts = s.trim().split("\\s+");
        double[] la = new double[parts.length], lo = new double[parts.length];
        int n = 0;
        for (String p : parts) {
            String[] c = p.split(",");
            if (c.length < 2) continue;
            try {
                double x = Double.parseDouble(c[0]), y = Double.parseDouble(c[1]);
                if (Math.abs(y) > 90 || Math.abs(x) > 180) continue;
                la[n] = y;
                lo[n] = x;
                n++;
            } catch (NumberFormatException ignored) { /* skip */ }
        }
        return new double[][]{java.util.Arrays.copyOf(la, n), java.util.Arrays.copyOf(lo, n)};
    }

    static String stripTags(String s) { return HtmlText.toText(s); }

    // ---------------- clip to the area ----------------

    /**
     * The pieces of a line inside a box (south, west, north, east): each segment is cut where it crosses the edge, and a line that leaves and
     * comes back is two pieces. Each piece is {lat[], lon[]}.
     */
    public static List<double[][]> clip(double[] lat, double[] lon, double south, double west, double north, double east) {
        List<double[][]> out = new ArrayList<>();
        List<double[]> cur = new ArrayList<>();
        for (int i = 0; i + 1 < lat.length; i++) {
            double[] seg = clipSegment(lat[i], lon[i], lat[i + 1], lon[i + 1], south, west, north, east);
            if (seg == null) { flush(cur, out); continue; }
            if (cur.isEmpty()) cur.add(new double[]{seg[0], seg[1]});
            else {
                double[] last = cur.get(cur.size() - 1);
                if (Math.abs(last[0] - seg[0]) > 1e-12 || Math.abs(last[1] - seg[1]) > 1e-12) { flush(cur, out); cur.add(new double[]{seg[0], seg[1]}); }
            }
            cur.add(new double[]{seg[2], seg[3]});
        }
        flush(cur, out);
        return out;
    }

    private static void flush(List<double[]> cur, List<double[][]> out) {
        if (cur.size() >= 2) {
            double[] la = new double[cur.size()], lo = new double[cur.size()];
            for (int i = 0; i < la.length; i++) { la[i] = cur.get(i)[0]; lo[i] = cur.get(i)[1]; }
            out.add(new double[][]{la, lo});
        }
        cur.clear();
    }

    /** Liang-Barsky: the part of one segment inside the box as {lat1, lon1, lat2, lon2}, or null. */
    static double[] clipSegment(double la1, double lo1, double la2, double lo2, double s, double w, double n, double e) {
        double dx = lo2 - lo1, dy = la2 - la1, t0 = 0, t1 = 1;
        double[] p = {-dx, dx, -dy, dy};
        double[] q = {lo1 - w, e - lo1, la1 - s, n - la1};
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0) { if (q[i] < 0) return null; }
            else {
                double r = q[i] / p[i];
                if (p[i] < 0) { if (r > t1) return null; if (r > t0) t0 = r; }
                else { if (r < t0) return null; if (r < t1) t1 = r; }
            }
        }
        return new double[]{la1 + t0 * dy, lo1 + t0 * dx, la1 + t1 * dy, lo1 + t1 * dx};
    }

    /** Every piece of every line inside the box as GeoJSON features tagged {@code "_ds":ds} with the name and attributes; thinned to about tolM metres (0 = none). */
    public static List<String> features(List<Line> lines, double south, double west, double north, double east, String ds, double tolM) {
        List<String> out = new ArrayList<>();
        for (Line l : lines) {
            for (double[][] piece : clip(l.lat, l.lon, south, west, north, east)) {
                double[] la = piece[0], lo = piece[1];
                if (tolM > 0 && la.length > 2) {
                    int[] keep = LineSimplify.indices(la, lo, la.length, tolM);
                    double[] a = new double[keep.length], b = new double[keep.length];
                    for (int i = 0; i < keep.length; i++) { a[i] = la[keep[i]]; b[i] = lo[keep[i]]; }
                    la = a;
                    lo = b;
                }
                StringBuilder sb = new StringBuilder("{\"type\":\"Feature\",\"properties\":{\"" + Fwc.PROP_DS + "\":" + jstr(ds) + ",\"name\":" + jstr(l.name));
                for (Map.Entry<String, String> p : l.props.entrySet()) {
                    if (p.getKey().equals("name") || p.getKey().equals(Fwc.PROP_DS)) continue;
                    sb.append(',').append(jstr(p.getKey())).append(':').append(jstr(p.getValue()));
                }
                sb.append("},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
                for (int i = 0; i < la.length; i++) {
                    if (i > 0) sb.append(',');
                    sb.append(String.format(Locale.US, "[%.6f,%.6f]", lo[i], la[i]));
                }
                out.add(sb.append("]}}").toString());
            }
        }
        return out;
    }

    static String jstr(String v) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; v != null && i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': break;
                case '\t': b.append(' '); break;
                default: if (c < 0x20) b.append(' '); else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    /** Opens a stream fully (helper for callers that read a file). */
    public static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[32768];
        int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        return o.toByteArray();
    }
}
