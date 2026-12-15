package com.strickland.jeepdash.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * US Census TIGER/Line "ADDRFEAT" (address range feature) files read in pure Java: the zip, its dBASE table (.dbf) and its polyline
 * shapefile (.shp). Each record is one edge piece with a left and a right house number range; {@link #ranges} turns them into
 * {@link AddressSearch.Range}s (one per side) for interpolation. TIGER/Line is a public domain work of the US Census Bureau.
 */
public final class TigerAddr {
    private TigerAddr() { }

    /** The rows of a dBASE III/IV table as field name to trimmed text. */
    public static List<Map<String, String>> readDbf(byte[] d) throws IOException { return readDbf(d, null); }

    /** The columns ranges need (a smaller table in memory than every column of the file). */
    public static final java.util.Set<String> NEEDED = new java.util.HashSet<>(java.util.Arrays.asList(
            "FULLNAME", "LFROMHN", "LTOHN", "RFROMHN", "RTOHN", "ZIPL", "ZIPR", "PARITYL", "PARITYR"));

    /** As above but keeping only the named columns (null = all). */
    public static List<Map<String, String>> readDbf(byte[] d, java.util.Set<String> only) throws IOException {
        List<Map<String, String>> rows = new ArrayList<>();
        if (d.length < 33) throw new IOException("the table is too short");
        ByteBuffer b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        int n = b.getInt(4), headerLen = b.getShort(8) & 0xffff, recLen = b.getShort(10) & 0xffff;
        List<String> names = new ArrayList<>();
        List<Integer> lens = new ArrayList<>();
        for (int p = 32; p + 32 <= headerLen && d[p] != 0x0D; p += 32) {
            int e = p;
            while (e < p + 11 && d[e] != 0) e++;
            names.add(new String(d, p, e - p, StandardCharsets.US_ASCII));
            lens.add(d[p + 16] & 0xff);
        }
        for (int r = 0; r < n; r++) {
            int base = headerLen + r * recLen;
            if (base + recLen > d.length) break;
            Map<String, String> row = new HashMap<>();
            if (d[base] == '*') row.put("_deleted", "1");
            int off = base + 1;
            for (int i = 0; i < names.size(); i++) {
                if (only == null || only.contains(names.get(i))) row.put(names.get(i), new String(d, off, lens.get(i), StandardCharsets.ISO_8859_1).trim());
                off += lens.get(i);
            }
            rows.add(row);
        }
        return rows;
    }

    /** The lines of a polyline (type 3) or polylineZ/M (13, 23) shapefile, one entry per record in order, each {lon[], lat[]} of all parts joined. */
    public static List<double[][]> readLines(byte[] d) throws IOException {
        List<double[][]> out = new ArrayList<>();
        if (d.length < 100) throw new IOException("the shapefile is too short");
        ByteBuffer b = ByteBuffer.wrap(d);
        if (b.getInt(0) != 9994) throw new IOException("not a shapefile");
        int pos = 100;
        while (pos + 8 <= d.length) {
            b.order(ByteOrder.BIG_ENDIAN);
            int words = b.getInt(pos + 4);
            int body = pos + 8, end = body + words * 2;
            if (end > d.length) break;
            b.order(ByteOrder.LITTLE_ENDIAN);
            int type = b.getInt(body);
            if (type == 3 || type == 13 || type == 23) {
                int parts = b.getInt(body + 36), pts = b.getInt(body + 40);
                int pp = body + 44 + parts * 4;
                double[] lon = new double[pts], lat = new double[pts];
                for (int i = 0; i < pts; i++) { lon[i] = b.getDouble(pp + i * 16); lat[i] = b.getDouble(pp + i * 16 + 8); }
                out.add(new double[][]{lon, lat});
            } else {
                out.add(new double[][]{new double[0], new double[0]});         // a null shape keeps the record numbers lined up
            }
            pos = end;
        }
        return out;
    }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
        return o.toByteArray();
    }

    /** The table and lines of a tl_YYYY_FIPS_addrfeat.zip, ready to be cut into ranges in chunks ({@link #ranges(List, List, int, int)}). */
    public static final class Files {
        public final List<Map<String, String>> rows;
        public final List<double[][]> lines;

        Files(List<Map<String, String>> rows, List<double[][]> lines) { this.rows = rows; this.lines = lines; }

        public int size() { return Math.min(rows.size(), lines.size()); }
    }

    public static Files read(byte[] zip) throws IOException {
        byte[] dbf = null, shp = null;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                String n = e.getName().toLowerCase(java.util.Locale.ROOT);
                if (n.endsWith(".dbf")) dbf = all(z);
                else if (n.endsWith(".shp")) shp = all(z);
            }
        }
        if (dbf == null || shp == null) throw new IOException("the zip has no .dbf and .shp");
        return new Files(readDbf(dbf, NEEDED), readLines(shp));
    }

    /** The ranges in a tl_YYYY_FIPS_addrfeat.zip. */
    public static List<AddressSearch.Range> ranges(byte[] zip) throws IOException {
        Files f = read(zip);
        return ranges(f.rows, f.lines, 0, f.size());
    }

    private static int num(String s) {
        if (s == null || s.isEmpty()) return -1;
        int i = 0;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
        if (i == 0) return -1;
        try { return Integer.parseInt(s.substring(0, Math.min(i, 9))); } catch (NumberFormatException e) { return -1; }
    }

    public static List<AddressSearch.Range> ranges(List<Map<String, String>> rows, List<double[][]> lines) { return ranges(rows, lines, 0, Math.min(rows.size(), lines.size())); }

    /** Ranges of records from (inclusive) to (exclusive). */
    public static List<AddressSearch.Range> ranges(List<Map<String, String>> rows, List<double[][]> lines, int from, int to) {
        List<AddressSearch.Range> out = new ArrayList<>();
        for (int i = from; i < to && i < rows.size() && i < lines.size(); i++) {
            Map<String, String> r = rows.get(i);
            if (r.containsKey("_deleted")) continue;
            double[][] g = lines.get(i);
            if (g[0].length < 2) continue;
            String full = r.get("FULLNAME");
            if (full == null || full.isEmpty()) continue;
            AddressParse.Parsed s = AddressParse.parseStreet(full);
            if (s.name.isEmpty()) continue;
            add(out, s, 'L', num(r.get("LFROMHN")), num(r.get("LTOHN")), r.get("PARITYL"), r.get("ZIPL"), g);
            add(out, s, 'R', num(r.get("RFROMHN")), num(r.get("RTOHN")), r.get("PARITYR"), r.get("ZIPR"), g);
        }
        return out;
    }

    private static void add(List<AddressSearch.Range> out, AddressParse.Parsed s, char side, int from, int to, String par, String zip, double[][] g) {
        if (from < 0 || to < 0) return;
        char p = par == null || par.isEmpty() ? 'B' : par.charAt(0);
        if (p == 'Z') return;                                      // no numbers on this side
        if (p != 'E' && p != 'O') p = 'B';
        String z = zip == null ? "" : zip.trim();
        out.add(new AddressSearch.Range(s.pre, s.name, s.type, s.post, z.length() >= 5 ? z.substring(0, 5) : "", side, from, to, p, g[0], g[1]));
    }
}
