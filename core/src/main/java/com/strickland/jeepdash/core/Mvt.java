package com.strickland.jeepdash.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * A small Mapbox Vector Tile (protobuf) decoder, pure Java. Reads layers, features, tags and geometry (move/line/close commands with
 * zigzag deltas) in tile units. Tiles stored by the map are usually gzip: {@link #unpack(byte[])} takes gzip, zlib or plain bytes.
 */
public final class Mvt {
    private Mvt() { }

    public static final int POINT = 1, LINE = 2, POLYGON = 3;

    public static final class Feature {
        public final int type;
        /** Rings or lines (a point feature has one 1-point "line" per point); each is flat x0,y0,x1,y1 in tile units. */
        public final List<int[]> parts;
        public final Map<String, Object> tags;
        Feature(int type, List<int[]> parts, Map<String, Object> tags) { this.type = type; this.parts = parts; this.tags = tags; }

        public String str(String key) {
            Object o = tags.get(key);
            return o == null ? null : (o instanceof Double && ((Double) o) == Math.rint((Double) o) ? String.valueOf(((Double) o).longValue()) : String.valueOf(o));
        }
    }

    public static final class Layer {
        public final String name;
        public final int extent;
        public final List<Feature> features;
        Layer(String name, int extent, List<Feature> features) { this.name = name; this.extent = extent; this.features = features; }
    }

    /** Plain bytes of a tile that may be gzip, zlib (deflate) or already plain. */
    public static byte[] unpack(byte[] b) throws IOException {
        if (b == null || b.length < 2) return b == null ? new byte[0] : b;
        int b0 = b[0] & 0xff, b1 = b[1] & 0xff;
        if (b0 == 0x1f && b1 == 0x8b) return drain(new GZIPInputStream(new ByteArrayInputStream(b)));
        if ((b0 & 0x0f) == 8 && ((b0 << 8) | b1) % 31 == 0) {
            try {
                return drain(new InflaterInputStream(new ByteArrayInputStream(b), new Inflater()));
            } catch (IOException e) {
                return b;
            }
        }
        return b;
    }

    private static byte[] drain(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream(Math.max(1024, 4096));
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) > 0) o.write(buf, 0, n);
            return o.toByteArray();
        }
    }

    /** Decodes a whole tile (gzip is unpacked first). */
    public static List<Layer> decode(byte[] data) throws IOException {
        byte[] d = unpack(data);
        List<Layer> out = new ArrayList<>();
        R r = new R(d, 0, d.length);
        while (r.more()) {
            int tag = (int) r.varint();
            int field = tag >>> 3, wire = tag & 7;
            if (field == 3 && wire == 2) {
                int len = r.len();
                out.add(layer(new R(d, r.pos, r.pos + len)));
                r.pos += len;
            } else r.skip(wire);
        }
        return out;
    }

    private static Layer layer(R r) throws IOException {
        String name = "";
        int extent = 4096;
        List<String> keys = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        List<int[]> featureSpans = new ArrayList<>();
        while (r.more()) {
            int tag = (int) r.varint();
            int field = tag >>> 3, wire = tag & 7;
            if (field == 1 && wire == 2) name = r.string();
            else if (field == 2 && wire == 2) { int len = r.len(); featureSpans.add(new int[]{r.pos, r.pos + len}); r.pos += len; }
            else if (field == 3 && wire == 2) keys.add(r.string());
            else if (field == 4 && wire == 2) { int len = r.len(); values.add(value(new R(r.b, r.pos, r.pos + len))); r.pos += len; }
            else if (field == 5 && wire == 0) extent = (int) r.varint();
            else r.skip(wire);
        }
        List<Feature> feats = new ArrayList<>();
        for (int[] s : featureSpans) feats.add(feature(new R(r.b, s[0], s[1]), keys, values));
        return new Layer(name, extent, feats);
    }

    private static Object value(R r) throws IOException {
        Object v = null;
        while (r.more()) {
            int tag = (int) r.varint();
            int field = tag >>> 3, wire = tag & 7;
            if (field == 1 && wire == 2) v = r.string();
            else if (field == 2 && wire == 5) v = (double) Float.intBitsToFloat((int) r.fixed32());
            else if (field == 3 && wire == 1) v = Double.longBitsToDouble(r.fixed64());
            else if ((field == 4 || field == 5) && wire == 0) v = (double) r.varint();
            else if (field == 6 && wire == 0) { long z = r.varint(); v = (double) ((z >>> 1) ^ -(z & 1)); }
            else if (field == 7 && wire == 0) v = r.varint() != 0;
            else r.skip(wire);
        }
        return v;
    }

    private static Feature feature(R r, List<String> keys, List<Object> values) throws IOException {
        int type = 0;
        List<Integer> tags = new ArrayList<>();
        int gStart = -1, gEnd = -1;
        while (r.more()) {
            int tag = (int) r.varint();
            int field = tag >>> 3, wire = tag & 7;
            if (field == 2 && wire == 2) {
                int len = r.len();
                R p = new R(r.b, r.pos, r.pos + len);
                while (p.more()) tags.add((int) p.varint());
                r.pos += len;
            } else if (field == 3 && wire == 0) type = (int) r.varint();
            else if (field == 4 && wire == 2) { int len = r.len(); gStart = r.pos; gEnd = r.pos + len; r.pos += len; }
            else r.skip(wire);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < tags.size(); i += 2) {
            int k = tags.get(i), v = tags.get(i + 1);
            if (k >= 0 && k < keys.size() && v >= 0 && v < values.size() && values.get(v) != null) m.put(keys.get(k), values.get(v));
        }
        List<int[]> parts = new ArrayList<>();
        if (gStart >= 0) geometry(new R(r.b, gStart, gEnd), type, parts);
        return new Feature(type, parts, m);
    }

    private static void geometry(R r, int type, List<int[]> out) throws IOException {
        long x = 0, y = 0;
        List<Integer> cur = null;
        while (r.more()) {
            int cmd = (int) r.varint();
            int id = cmd & 7, count = cmd >>> 3;
            if (id == 7) {                                     // ClosePath
                if (cur != null && type == POLYGON && cur.size() >= 2) { cur.add(cur.get(0)); cur.add(cur.get(1)); }
                continue;
            }
            for (int i = 0; i < count; i++) {
                long dx = unzig(r.varint()), dy = unzig(r.varint());
                x += dx;
                y += dy;
                if (id == 1) {                                 // MoveTo starts a new line or ring (each point of a multipoint too)
                    if (cur != null) out.add(toArray(cur));
                    cur = new ArrayList<>();
                }
                if (cur == null) cur = new ArrayList<>();
                cur.add((int) x);
                cur.add((int) y);
            }
        }
        if (cur != null) out.add(toArray(cur));
    }

    private static int[] toArray(List<Integer> l) {
        int[] a = new int[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }

    private static long unzig(long v) { return (v >>> 1) ^ -(v & 1); }

    private static final class R {
        final byte[] b;
        int pos;
        final int end;
        R(byte[] b, int pos, int end) { this.b = b; this.pos = pos; this.end = end; }
        boolean more() { return pos < end; }

        long varint() throws IOException {
            long r = 0;
            int shift = 0;
            while (true) {
                if (pos >= end || shift > 63) throw new IOException("bad varint");
                int c = b[pos++] & 0xff;
                r |= (long) (c & 0x7f) << shift;
                if ((c & 0x80) == 0) return r;
                shift += 7;
            }
        }

        int len() throws IOException {
            long v = varint();
            if (v < 0 || pos + v > end) throw new IOException("short data");
            return (int) v;
        }

        long fixed32() throws IOException {
            if (pos + 4 > end) throw new IOException("short fixed32");
            long v = (b[pos] & 0xffL) | (b[pos + 1] & 0xffL) << 8 | (b[pos + 2] & 0xffL) << 16 | (b[pos + 3] & 0xffL) << 24;
            pos += 4;
            return v;
        }

        long fixed64() throws IOException {
            if (pos + 8 > end) throw new IOException("short fixed64");
            long v = 0;
            for (int i = 7; i >= 0; i--) v = (v << 8) | (b[pos + i] & 0xffL);
            pos += 8;
            return v;
        }

        String string() throws IOException {
            int len = (int) varint();
            if (len < 0 || pos + len > end) throw new IOException("short string");
            String s = new String(b, pos, len, java.nio.charset.StandardCharsets.UTF_8);
            pos += len;
            return s;
        }

        void skip(int wire) throws IOException {
            switch (wire) {
                case 0: varint(); break;
                case 1: pos += 8; break;
                case 2: { int len = len(); pos += len; break; }
                case 5: pos += 4; break;
                default: throw new IOException("bad wire type " + wire);
            }
            if (pos > end) throw new IOException("short data");
        }
    }

    // ---------------- test helper: a tiny encoder so tests can build tiles ----------------

    /** Builds tile bytes (used by the tests and nothing else). */
    public static final class Builder {
        private final ByteArrayOutputStream tile = new ByteArrayOutputStream();

        public Builder layer(String name, List<String> keys, List<Object> values, List<FeatureSpec> feats) {
            ByteArrayOutputStream l = new ByteArrayOutputStream();
            field(l, 15, 0); varint(l, 2);
            str(l, 1, name);
            for (FeatureSpec f : feats) {
                ByteArrayOutputStream fb = new ByteArrayOutputStream();
                ByteArrayOutputStream tg = new ByteArrayOutputStream();
                for (int t : f.tags) varint(tg, t);
                bytes(fb, 2, tg.toByteArray());
                field(fb, 3, 0); varint(fb, f.type);
                ByteArrayOutputStream g = new ByteArrayOutputStream();
                for (long c : f.geometry) varint(g, c);
                bytes(fb, 4, g.toByteArray());
                bytes(l, 2, fb.toByteArray());
            }
            for (String k : keys) str(l, 3, k);
            for (Object v : values) {
                ByteArrayOutputStream vb = new ByteArrayOutputStream();
                if (v instanceof String) str(vb, 1, (String) v);
                else if (v instanceof Boolean) { field(vb, 7, 0); varint(vb, ((Boolean) v) ? 1 : 0); }
                else { field(vb, 3, 1); long bits = Double.doubleToLongBits(((Number) v).doubleValue()); for (int i = 0; i < 8; i++) vb.write((int) (bits >>> (8 * i)) & 0xff); }
                bytes(l, 4, vb.toByteArray());
            }
            field(l, 5, 0); varint(l, 4096);
            bytes(tile, 3, l.toByteArray());
            return this;
        }

        public byte[] build() { return tile.toByteArray(); }

        public static long zig(int v) { return ((long) v << 1) ^ (v >> 31); }

        private static void field(ByteArrayOutputStream o, int f, int wire) { varint(o, (f << 3) | wire); }
        private static void str(ByteArrayOutputStream o, int f, String s) { bytes(o, f, s.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        private static void bytes(ByteArrayOutputStream o, int f, byte[] b) { field(o, f, 2); varint(o, b.length); o.write(b, 0, b.length); }
        private static void varint(ByteArrayOutputStream o, long v) {
            while ((v & ~0x7fL) != 0) { o.write((int) ((v & 0x7f) | 0x80)); v >>>= 7; }
            o.write((int) v);
        }
    }

    public static final class FeatureSpec {
        final int type;
        final int[] tags;
        final long[] geometry;
        public FeatureSpec(int type, int[] tags, long[] geometry) { this.type = type; this.tags = tags; this.geometry = geometry; }
    }
}
