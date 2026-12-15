package com.strickland.jeepdash;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.strickland.jeepdash.core.CenterLogs;
import com.strickland.jeepdash.core.DrivePositions;
import com.strickland.jeepdash.core.SegmentColors;
import com.strickland.jeepdash.core.TripSummary;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Finds the drive logs that have positions (the Map tab's Drives list) and reads one back. Only recorded values are used. */
final class MapDrives {
    private MapDrives() { }

    enum Gps { OK, NO_COLUMNS, NO_FIX }

    static final class Item {
        final CenterLogs.Entry entry;
        final Gps gps;
        Item(CenterLogs.Entry e, Gps g) { entry = e; gps = g; }
    }

    interface Listed { void onList(List<Item> items); }

    interface Loaded { void onLoaded(DrivePositions.Track track, String error); }

    /** Lists drive logs (newest first) on a worker thread and answers on the main thread. */
    static void list(Context c, Listed done) {
        final Context app = c.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            List<Item> out = new ArrayList<>();
            String open = DriveLogStore.openName();
            for (CenterLogs.Entry e : DriveLogStore.listAll(app)) {
                if (e.kind != CenterLogs.Kind.DRIVE || e.name.equals(open)) continue;
                out.add(new Item(e, probe(app, e.where)));
            }
            main.post(() -> done.onList(out));
        }, "map-drives").start();
    }

    /** Header first; then a look at the first rows for a real fix. */
    private static Gps probe(Context c, String where) {
        try (InputStream in = c.getContentResolver().openInputStream(Uri.parse(where))) {
            if (in == null) return Gps.NO_COLUMNS;
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            DrivePositions.Parser p = new DrivePositions.Parser(new ArrayList<String>());
            String line;
            int n = 0;
            while ((line = r.readLine()) != null && n++ < 4000) {
                p.line(line);
                if (n == 1 && !p.hasPositions() && !line.startsWith("#")) return Gps.NO_COLUMNS;
                if (p.hasPositions() && p.track().size() > 0) return Gps.OK;
            }
            return p.hasPositions() ? Gps.NO_FIX : Gps.NO_COLUMNS;
        } catch (IOException | RuntimeException e) {
            return Gps.NO_COLUMNS;
        }
    }

    /** Reads the whole log (positions plus the column behind every color choice) on a worker thread. */
    static void load(Context c, String where, Loaded done) {
        final Context app = c.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            DrivePositions.Track t;
            String error = null;
            try {
                t = readSync(app, where);
            } catch (IOException | RuntimeException e) {
                error = "Could not read the log: " + e.getMessage();
                t = new DrivePositions.Parser(new ArrayList<String>()).track();
            }
            final DrivePositions.Track tr = t;
            final String err = error != null ? error : tr.size() < 2 ? "This log has fewer than two GPS fixes." : null;
            main.post(() -> done.onLoaded(tr, err));
        }, "map-drive-load").start();
    }

    /** The same read on the calling (worker) thread; the trip columns (fuel used, speed) come along. */
    static DrivePositions.Track readSync(Context c, String where) throws IOException {
        List<String> want = new ArrayList<>();
        for (SegmentColors.Metric m : SegmentColors.Metric.values()) if (m.column != null && !want.contains(m.column)) want.add(m.column);
        for (String col : TripSummary.columns()) if (!want.contains(col)) want.add(col);
        DrivePositions.Parser p = new DrivePositions.Parser(want);
        try (InputStream in = c.getContentResolver().openInputStream(Uri.parse(where))) {
            if (in == null) throw new IOException("cannot open");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) p.line(line);
        }
        return p.track();
    }

    /** The per-point values to color by: the recorded column, or the grade worked out from the recorded altitude. */
    static double[] values(DrivePositions.Track t, SegmentColors.Metric m) {
        if (m == SegmentColors.Metric.GRADE) return DrivePositions.grade(t);
        return t.column(m.column);
    }

    /** True when the log recorded anything for this choice (a misfire-free drive has zeros; a log without the column has none). */
    static boolean has(DrivePositions.Track t, SegmentColors.Metric m) {
        if (m == SegmentColors.Metric.GRADE) {
            for (double g : DrivePositions.grade(t)) if (!Double.isNaN(g)) return true;
            return false;
        }
        return t.has(m.column);
    }
}
