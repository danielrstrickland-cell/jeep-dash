package com.strickland.jeepdash;

import android.content.Context;
import android.net.Network;

import com.strickland.jeepdash.core.ButlerVoice;
import com.strickland.jeepdash.core.DownloadJob;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.FilterInputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * The Butler voice model as a job of the shared download service (Wi-Fi only): the 80 MB archive is fetched with resume to
 * files/butler/voice.tar.bz2.part, checked against its SHA-256, unpacked to files/butler/model (a few steps, each under about 15 s) and the
 * archive is deleted. Progress is shown in thousandths of the whole (download, check, unpack).
 */
final class ButlerJob implements DownloadJob {
    static final String KIND = "butler", ID = "butler:voice";
    private static final long STEP_MS = 15_000;
    private static final int TOTAL = 1000, DL_END = 650, CHECK_END = 700;

    static void register() { DownloadService.register(KIND, (c, e) -> new ButlerJob(c.getApplicationContext())); }

    /** Queues the voice download (main thread, a foreground screen). */
    static void enqueue(Context c) {
        Diag.info("MAP", "butler: voice download queued");
        DownloadService.enqueue(c, KIND, ID, "Butler voice", true);
    }

    private final Context ctx;
    private enum Phase { DOWNLOAD, CHECK, UNPACK }
    private Phase phase = Phase.DOWNLOAD;
    private TarArchiveInputStream tar;
    private CountingStream counted;
    private File tmp;

    private ButlerJob(Context c) { ctx = c; }

    @Override public String id() { return ID; }

    @Override public String title() { return "Butler voice"; }

    @Override public boolean wifiOnly() { return true; }

    @Override public long bytesDone() { return Math.min(ButlerVoice.MODEL_BYTES, ButlerStore.archive(ctx).length()); }

    @Override public long bytesTotal() { return ButlerVoice.MODEL_BYTES; }

    @Override public void save() { closeTar(); }          // the archive on disk is the place; unpacking starts again from it

    @Override public Step runStep(Control c) throws Exception {
        if (ButlerStore.installed(ctx)) return Step.finished(TOTAL, TOTAL);
        if (MapKit.freeBytes(ctx) < ButlerVoice.NEED_FREE_BYTES && !ButlerStore.archive(ctx).isFile())
            throw new Failed("Stopped: less than 400 MB free on the tablet, not enough for the Butler voice.", true);
        long end = android.os.SystemClock.elapsedRealtime() + STEP_MS;
        if (phase == Phase.DOWNLOAD) {
            File part = ButlerStore.archive(ctx);
            if (part.length() < ButlerVoice.MODEL_BYTES) {
                download(c, part, end);
                if (part.length() < ButlerVoice.MODEL_BYTES) return progress(part.length() * DL_END / ButlerVoice.MODEL_BYTES, "downloading the voice");
            } else if (part.length() > ButlerVoice.MODEL_BYTES) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                throw new Failed("The Butler voice file was the wrong size and was removed. Start the download again.");
            }
            phase = Phase.CHECK;
            return progress(DL_END, "checking");
        }
        if (phase == Phase.CHECK) {
            DownloadService.progress("Butler voice: checking the download", CHECK_END, TOTAL);
            String got = sha256(ButlerStore.archive(ctx), c);
            if (!ButlerVoice.MODEL_SHA256.equals(got)) {
                //noinspection ResultOfMethodCallIgnored
                ButlerStore.archive(ctx).delete();
                phase = Phase.DOWNLOAD;
                throw new Failed("The Butler voice download was damaged (checksum differs). It was removed; start the download again.");
            }
            phase = Phase.UNPACK;
            return progress(CHECK_END, "unpacking");
        }
        unpack(c, end);
        if (tar != null) return progress(CHECK_END + (TOTAL - CHECK_END) * counted.count / Math.max(1, ButlerStore.archive(ctx).length()), "unpacking");
        // finished: put the folder in place
        File model = new File(ButlerStore.dir(ctx), "model");
        ButlerStore.wipe(model);
        if (!tmp.renameTo(model)) throw new Failed("Could not put the Butler voice in place.");
        ButlerStore.markInstalled(ctx);
        //noinspection ResultOfMethodCallIgnored
        ButlerStore.archive(ctx).delete();
        if (!ButlerStore.installed(ctx)) throw new Failed("The Butler voice archive did not hold the expected files.");
        ButlerEngine.release();
        Diag.info("MAP", "butler: voice installed, " + OfflineAreas.sizeText(ButlerStore.bytes(ctx)));
        return Step.finished(TOTAL, TOTAL);
    }

    private static Step progress(long done, String detail) { return Step.progress((int) Math.min(TOTAL - 1, done), TOTAL, detail); }

    private void download(Control c, File part, long end) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            Network n = DownloadService.awaitNetwork(true, c::cancelled);
            HttpURLConnection h = null;
            try {
                long have = part.length();
                h = (HttpURLConnection) n.openConnection(new URL(ButlerVoice.MODEL_URL));
                h.setConnectTimeout(20000);
                h.setReadTimeout(40000);
                h.setRequestProperty("User-Agent", "JeepDash/" + MapKit.versionName(ctx));
                if (have > 0) h.setRequestProperty("Range", "bytes=" + have + "-");
                int code = h.getResponseCode();
                if (code == 416) { //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    continue;
                }
                if (code != 200 && code != 206) throw new IOException("server said " + code);
                boolean append = have > 0 && code == 206;
                long done = append ? have : 0;
                try (InputStream in = h.getInputStream(); FileOutputStream out = new FileOutputStream(part, append)) {
                    byte[] buf = new byte[65536];
                    int r;
                    long lastSaid = 0;
                    while ((r = in.read(buf)) > 0) {
                        if (c.cancelled()) throw new Stopped();
                        out.write(buf, 0, r);
                        done += r;
                        long now = android.os.SystemClock.elapsedRealtime();
                        if (now - lastSaid > 500) {
                            lastSaid = now;
                            DownloadService.progress("Butler voice: " + OfflineAreas.sizeText(done) + " of " + OfflineAreas.sizeText(ButlerVoice.MODEL_BYTES), (int) (done * DL_END / ButlerVoice.MODEL_BYTES), TOTAL);
                        }
                        if (now > end) return;                          // a step is a short batch; the next one carries on
                    }
                }
                return;
            } catch (Stopped e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                Diag.warn("MAP", "butler: download attempt " + (attempt + 1) + ": " + e);
                if (attempt == 2) throw new Failed("The Butler voice download stopped (" + MapNet.reason(e) + "). It carries on from where it was when you start it again.");
                DownloadService.sleep(1500L * (attempt + 1), c::cancelled);
            } finally {
                if (h != null) h.disconnect();
            }
        }
    }

    private static String sha256(File f, Control c) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (c.cancelled()) throw new Stopped();
                md.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** Counts the compressed bytes read, for the progress. */
    private static final class CountingStream extends FilterInputStream {
        long count;
        CountingStream(InputStream in) { super(in); }
        @Override public int read() throws IOException { int b = super.read(); if (b >= 0) count++; return b; }
        @Override public int read(byte[] b, int o, int l) throws IOException { int n = super.read(b, o, l); if (n > 0) count += n; return n; }
    }

    private void closeTar() {
        if (tar != null) { try { tar.close(); } catch (IOException ignored) { } tar = null; }
    }

    /** Unpacks entries until the time is up (tar stays open for the next step) or the archive ends (tar is set to null). */
    private void unpack(Control c, long end) throws Exception {
        if (tar == null) {
            tmp = new File(ButlerStore.dir(ctx), "model.tmp");
            ButlerStore.wipe(tmp);
            //noinspection ResultOfMethodCallIgnored
            tmp.mkdirs();
            counted = new CountingStream(new BufferedInputStream(new FileInputStream(ButlerStore.archive(ctx)), 1 << 16));
            tar = new TarArchiveInputStream(new BZip2CompressorInputStream(counted));
        }
        try {
            TarArchiveEntry e;
            while ((e = tar.getNextTarEntry()) != null) {
                if (c.cancelled()) throw new Stopped();
                File out = new File(tmp, e.getName());
                if (!out.getCanonicalPath().startsWith(tmp.getCanonicalPath() + File.separator)) continue;   // never outside the folder
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                } else if (e.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.getParentFile().mkdirs();
                    try (FileOutputStream o = new FileOutputStream(out)) {
                        byte[] buf = new byte[1 << 16];
                        int n;
                        while ((n = tar.read(buf)) > 0) o.write(buf, 0, n);
                    }
                }
                if (android.os.SystemClock.elapsedRealtime() > end) return;
            }
            closeTar();
        } catch (IOException e) {
            closeTar();
            throw new Failed("Could not unpack the Butler voice (" + MapNet.reason(e) + ").");
        }
    }
}
