package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.HtmlText;
import com.strickland.jeepdash.core.MapDl;
import com.strickland.jeepdash.core.MapExtras;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * FWC's J.W. Corbett pages kept as plain text per downloaded area (files/map/info/AREAID: page0.txt..., brochure.pdf, date.txt) so they can be read
 * with no connection, with the date they were downloaded and the line "Rules change: check FWC's current regulations before you go." The WMA
 * brochure is the PDF FWC's brochure page links for J.W. Corbett; it is opened with the Manual's own PDF viewer (see {@link #brochureManual}).
 */
final class AreaInfoStore {
    private AreaInfoStore() { }

    interface Progress { void on(String text, long bytes); }

    static File dir(Context c, String areaId) { return MapKit.dir(c, "info/" + areaId); }

    static boolean has(Context c, String areaId) { return new File(dir(c, areaId), "date.txt").isFile(); }

    static long bytes(Context c, String areaId) {
        long b = 0;
        File[] fs = dir(c, areaId).listFiles();
        if (fs != null) for (File f : fs) b += f.length();
        return b;
    }

    static void delete(Context c, String areaId) {
        File[] fs = dir(c, areaId).listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        dir(c, areaId).delete();
    }

    static File brochure(Context c, String areaId) {
        File f = new File(dir(c, areaId), "brochure.pdf");
        return f.isFile() && f.length() > 0 ? f : null;
    }

    /** The saved pages as {title, text}. */
    static List<String[]> pages(Context c, String areaId) {
        List<String[]> out = new ArrayList<>();
        for (int i = 0; i < MapExtras.FWC_PAGES.length; i++) {
            File f = new File(dir(c, areaId), "page" + i + ".txt");
            if (!f.isFile()) continue;
            try { out.add(new String[]{MapExtras.FWC_PAGES[i][0], new String(read(f), StandardCharsets.UTF_8)}); } catch (IOException ignored) { /* skip */ }
        }
        return out;
    }

    static String date(Context c, String areaId) {
        try { return new String(read(new File(dir(c, areaId), "date.txt")), StandardCharsets.UTF_8).trim(); } catch (IOException e) { return ""; }
    }

    private static byte[] read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) { return com.strickland.jeepdash.core.Kml.readAll(in); }
    }

    private static void write(File f, byte[] b) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); }
    }

    /**
     * Downloads the pages and the brochure. Null when the pages came, else the reasons. A missing brochure is not a failure: the summary says
     * what happened to it.
     */
    static String fetch(Context c, String areaId, boolean wifiOnly, BooleanSupplier cancelled, StringBuilder summary, Progress progress) throws DownloadJob.Stopped {
        String today = MapDl.date(System.currentTimeMillis());
        StringBuilder fails = new StringBuilder();
        long bytes = 0;
        int got = 0;
        for (int i = 0; i < MapExtras.FWC_PAGES.length; i++) {
            String title = MapExtras.FWC_PAGES[i][0], url = MapExtras.FWC_PAGES[i][1];
            try {
                String html = MapNet.getText(c, url, wifiOnly, cancelled, null);
                String text = HtmlText.toText(html);
                if (text.length() < 200) throw new IOException("the page had no readable text");
                byte[] b = (MapExtras.infoHeader(title, url, today) + text + "\n\n" + MapExtras.INFO_ATTRIBUTION + "\n" + MapExtras.RULES_LINE + "\n").getBytes(StandardCharsets.UTF_8);
                write(new File(dir(c, areaId), "page" + i + ".txt"), b);
                bytes += b.length;
                got++;
                if (progress != null) progress.on(title, bytes);
            } catch (DownloadJob.Stopped s) {
                throw s;
            } catch (IOException | RuntimeException e) {
                if (fails.length() > 0) fails.append("; ");
                fails.append(title).append(": ").append(MapNet.reason(e));
            }
            DownloadService.sleep(800, cancelled);
        }
        String brochureNote;
        try {
            String list = MapNet.getText(c, MapExtras.BROCHURES_URL, wifiOnly, cancelled, null);
            String link = HtmlText.pdfLink(list, MapExtras.BROCHURES_URL, MapExtras.BROCHURE_WORD);
            if (link == null) {
                brochureNote = "FWC's brochure page lists no J.W. Corbett PDF";
            } else {
                byte[] pdf = MapNet.get(c, link, wifiOnly, cancelled, n -> { if (progress != null) progress.on("Brochure PDF", 0); });
                if (pdf.length < 8 || pdf[0] != '%' || pdf[1] != 'P' || pdf[2] != 'D' || pdf[3] != 'F') throw new IOException("the brochure link did not give a PDF");
                write(new File(dir(c, areaId), "brochure.pdf"), pdf);
                bytes += pdf.length;
                brochureNote = "brochure PDF " + MapDl.mb(pdf.length);
            }
        } catch (DownloadJob.Stopped s) {
            throw s;
        } catch (IOException | RuntimeException e) {
            brochureNote = "brochure: " + MapNet.reason(e);
        }
        if (got > 0) {
            try { write(new File(dir(c, areaId), "date.txt"), today.getBytes(StandardCharsets.UTF_8)); } catch (IOException e) { return MapNet.reason(e); }
        }
        summary.append(got).append(" of ").append(MapExtras.FWC_PAGES.length).append(" pages, ").append(brochureNote);
        return got == 0 ? (fails.length() == 0 ? "no pages came" : fails.toString()) : (fails.length() == 0 ? null : fails.toString());
    }

    /** Opens the brochure in the Manual (its own PDF viewer, with search): adds it there the first time. Call off the main thread; returns the Manual's id or null. */
    static String brochureManual(Context c, String areaId, String name) {
        File pdf = brochure(c, areaId);
        if (pdf == null) return null;
        ManualStore store = ManualStore.get(c);
        for (ManualStore.Manual m : store.list()) if (m.name.equals(name)) return m.id;
        String err = store.importPdfFile(pdf, name, (n, done, total) -> { });
        if (err != null) return null;
        for (ManualStore.Manual m : store.list()) if (m.name.equals(name)) return m.id;
        return null;
    }
}
