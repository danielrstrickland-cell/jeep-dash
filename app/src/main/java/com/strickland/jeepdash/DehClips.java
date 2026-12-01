package com.strickland.jeepdash;

import android.content.ContentResolver;
import android.net.Uri;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Pioneer-style .lkd animation clips for the DEH display, from files the user picks on the tablet. Nothing is
 * bundled or downloaded: the user brings their own clips, which are kept only in the app's private storage.
 *
 * The format, as documented by the MIT-licensed Carozerra project: a 20-byte header ("zLKD", version, two
 * unknowns, frame count, little-endian), then a gzip stream holding a tar with one 24-bit bottom-up BMP of the
 * frames stacked top to bottom (256 x 64 each, 60 of them).
 */
final class DehClips {
    static final int FW = 256, FH = 64;
    /** Goes up each time clips are imported, so the display reloads them. */
    static volatile int version;

    private DehClips() {}

    /** One decoded clip: per frame, brightness and a white-highlight mask, FW x FH each. */
    static final class Clip {
        final byte[][] lum, hot;

        Clip(byte[][] lum, byte[][] hot) {
            this.lum = lum;
            this.hot = hot;
        }
    }

    /** Copies every .lkd among the picked files (or inside picked zips) into dir, replacing what was there. */
    static int importFrom(ContentResolver cr, List<Uri> uris, File dir) {
        if (!dir.isDirectory() && !dir.mkdirs()) return 0;
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) //noinspection ResultOfMethodCallIgnored
            f.delete();
        int n = 0;
        for (Uri u : uris) {
            try (InputStream raw = cr.openInputStream(u)) {
                if (raw == null) continue;
                BufferedInputStream in = new BufferedInputStream(raw);
                in.mark(4);
                byte[] magic = new byte[4];
                int got = in.read(magic);
                in.reset();
                if (got == 4 && magic[0] == 'P' && magic[1] == 'K') {                    // a zip of clips
                    ZipInputStream zip = new ZipInputStream(in);
                    for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                        if (e.isDirectory() || !e.getName().toLowerCase().endsWith(".lkd")) continue;
                        if (save(zip, new File(dir, String.format("%03d.lkd", n)))) n++;
                    }
                } else if (save(in, new File(dir, String.format("%03d.lkd", n)))) n++;
            } catch (IOException | RuntimeException ignored) {
                // a file that cannot be read is skipped
            }
        }
        version++;
        return n;
    }

    /** Saves one clip if it starts like an .lkd; false (and nothing kept) otherwise. */
    private static boolean save(InputStream in, File to) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int r; (r = in.read(b)) > 0; ) {
            buf.write(b, 0, r);
            if (buf.size() > 32 << 20) return false;                           // far bigger than any clip
        }
        byte[] all = buf.toByteArray();
        if (all.length < 24 || all[0] != 'z' || all[1] != 'L' || all[2] != 'K' || all[3] != 'D') return false;
        try (FileOutputStream out = new FileOutputStream(to)) {
            out.write(all);
        }
        return true;
    }

    static File[] list(File dir) {
        File[] f = dir.listFiles((d, name) -> name.endsWith(".lkd"));
        if (f == null) return new File[0];
        Arrays.sort(f);
        return f;
    }

    static Clip decode(File f) throws IOException {
        byte[] file;
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int r; (r = in.read(b)) > 0; ) buf.write(b, 0, r);
            file = buf.toByteArray();
        }
        if (file.length < 24 || file[0] != 'z' || file[1] != 'L' || file[2] != 'K' || file[3] != 'D') throw new IOException("not an .lkd");
        int frames = le32(file, 16);
        DataInputStream tar = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(file, 20, file.length - 20)));
        byte[] head = new byte[512], bmp = null;
        for (int tries = 0; tries < 8 && bmp == null; tries++) {           // skip any extra tar headers
            tar.readFully(head);
            String octal = new String(head, 124, 12, StandardCharsets.US_ASCII).replace("\0", "").trim();
            long size = octal.isEmpty() ? 0 : Long.parseLong(octal, 8);
            if (size > 64 << 20) throw new IOException("bad clip size");
            byte type = head[156];
            if ((type == '0' || type == 0) && size > 54) {
                bmp = new byte[(int) size];
                tar.readFully(bmp);
            } else tar.skipBytes((int) ((size + 511) / 512 * 512));
        }
        if (bmp == null) throw new EOFException("no picture in the clip");
        if (bmp[0] != 'B' || bmp[1] != 'M') throw new EOFException("no picture in the clip");
        int offset = le32(bmp, 10), w = le32(bmp, 18), h = le32(bmp, 22), bpp = (bmp[28] & 0xFF) | (bmp[29] & 0xFF) << 8;
        if (bpp != 24 && bpp != 32) throw new IOException("unsupported picture");
        boolean bottomUp = h > 0;
        h = Math.abs(h);
        if (frames <= 0 || frames > 2000) frames = Math.max(1, h / FH);
        int frameH = h / frames, px = bpp / 8, stride = (w * px + 3) & ~3;
        byte[][] lum = new byte[frames][FW * FH], hot = new byte[frames][FW * FH];
        for (int fr = 0; fr < frames; fr++)
            for (int y = 0; y < FH; y++) {
                int sy = fr * frameH + y * frameH / FH;
                int row = bottomUp ? h - 1 - sy : sy;
                int base = offset + row * stride;
                for (int x = 0; x < FW; x++) {
                    int i = base + (x * w / FW) * px;
                    if (i + 2 >= bmp.length) continue;
                    int bl = bmp[i] & 0xFF, g = bmp[i + 1] & 0xFF, r = bmp[i + 2] & 0xFF;
                    int max = Math.max(r, Math.max(g, bl)), min = Math.min(r, Math.min(g, bl));
                    // the panel's cyan is "on"; white is a brighter highlight
                    lum[fr][y * FW + x] = (byte) Math.min(255, max * 255 / 175);
                    hot[fr][y * FW + x] = (byte) (min > 150 ? Math.min(255, (min - 150) * 255 / 105) : 0);
                }
            }
        return new Clip(lum, hot);
    }

    private static int le32(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8 | (b[at + 2] & 0xFF) << 16 | (b[at + 3] & 0xFF) << 24;
    }
}
