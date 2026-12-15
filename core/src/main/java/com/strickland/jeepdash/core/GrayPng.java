package com.strickland.jeepdash.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/** Writes an 8-bit grayscale PNG (no color, no alpha) from one byte per pixel: what a Kindle's eips draws. No Android here. */
public final class GrayPng {
    private GrayPng() { }

    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a};

    /** @param gray width * height bytes, row by row, 0 = black, 255 = white */
    public static byte[] encode(byte[] gray, int width, int height) {
        if (width <= 0 || height <= 0 || gray.length != width * height) throw new IllegalArgumentException("size does not match");
        byte[] raw = new byte[(width + 1) * height];            // each row starts with filter type 0 (none)
        for (int y = 0; y < height; y++) System.arraycopy(gray, y * width, raw, y * (width + 1) + 1, width);
        Deflater z = new Deflater(9);
        z.setInput(raw);
        z.finish();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        while (!z.finished()) data.write(buf, 0, z.deflate(buf));
        z.end();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            out.write(SIGNATURE);
            byte[] ihdr = new byte[13];
            put(ihdr, 0, width);
            put(ihdr, 4, height);
            ihdr[8] = 8;                                        // bit depth
            ihdr[9] = 0;                                        // color type 0: grayscale
            chunk(out, "IHDR", ihdr);
            chunk(out, "IDAT", data.toByteArray());
            chunk(out, "IEND", new byte[0]);
        } catch (IOException e) {
            throw new IllegalStateException(e);                 // a byte array does not fail
        }
        return out.toByteArray();
    }

    private static void put(byte[] b, int at, int v) {
        b[at] = (byte) (v >>> 24); b[at + 1] = (byte) (v >>> 16); b[at + 2] = (byte) (v >>> 8); b[at + 3] = (byte) v;
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] body) throws IOException {
        byte[] n = new byte[4];
        put(n, 0, body.length);
        out.write(n);
        byte[] t = type.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        out.write(t);
        out.write(body);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(body);
        put(n, 0, (int) crc.getValue());
        out.write(n);
    }
}
