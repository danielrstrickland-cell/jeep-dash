package com.strickland.jeepdash;

import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.CenterLogs;
import com.strickland.jeepdash.core.DriveDelta;
import com.strickland.jeepdash.core.DriveReport;
import com.strickland.jeepdash.core.JeepDriveReport;
import com.strickland.jeepdash.core.LogNames;
import com.strickland.jeepdash.core.RunFigure;
import com.strickland.jeepdash.core.Vehicle;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Reports, on its own screen (Home, Reports tile): a banner for the latest drive with the figures the drive report computes
 * (warm-up, idle MAP, trim, volts for the Jeep; warm-up, oil, boost and bank gap for the Cayenne) and an Open report button
 * for the full drive report (DriveReportFullActivity), and below it three columns: power runs, brake tests and trail logs,
 * listed from the app's log files. A power run (speed range and time), brake test (distance, peak g, start speed) or trail log (miles and
 * duration) shows its result only when its file really carries it (see RunFigure); otherwise just its date and size. Tap a file to open it, hold to share it.
 */
public class DriveReportActivity extends GlassActivity {
    private final LogKit kit = new LogKit(this);
    private final boolean jeep = Catalog.vehicle() == Vehicle.JEEP;
    private List<DriveReport> drives;
    private List<JeepDriveReport> jdrives;
    private List<CenterLogs.Entry> logs;                    // null while loading
    private final Map<String, RunFigure> figures = new HashMap<>();
    private boolean alive = true, loading;

    @Override protected String screenTitle() { return "Reports"; }

    @Override protected String screenSubtitle() { return "Drives and trends"; }

    @Override
    protected void onCreate(android.os.Bundle b) {
        super.onCreate(b);
        reloadDrives();
    }

    private void reloadDrives() {
        drives = DriveReport.parseAll(prefs.getString(LinkService.DRIVE_REPORTS_PREF, ""));
        jdrives = JeepDriveReport.parseAll(prefs.getString(LinkService.JEEP_DRIVE_REPORTS_PREF, ""));
    }

    @Override
    protected void onStart() {
        reloadDrives();
        super.onStart();
        reload();
    }

    @Override
    protected void onDestroy() {
        alive = false;
        super.onDestroy();
    }

    private void reload() {
        if (loading) return;
        loading = true;
        new Thread(() -> {
            List<CenterLogs.Entry> all = LogKit.allLogs(this);
            Map<String, RunFigure> fig = new HashMap<>();
            for (CenterLogs.Entry e : all) {
                if (e.kind != CenterLogs.Kind.POWER && e.kind != CenterLogs.Kind.BRAKE && e.kind != CenterLogs.Kind.TRAIL) continue;
                RunFigure f = RunFigure.parse(e.kind, LogKit.headText(this, e));
                if (f != null) fig.put(e.where, f);
            }
            main.post(() -> {
                loading = false;
                if (!alive) return;
                logs = all;
                figures.clear();
                figures.putAll(fig);
                rebuild();
            });
        }, "reports-list").start();
    }

    // ---------------- the screen ----------------

    @Override
    protected void buildBody(LinearLayout body) {
        body.addView(banner(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout cols = new LinearLayout(this);
        List<CenterLogs.Entry> all = logs == null ? new ArrayList<CenterLogs.Entry>() : logs;
        boolean narrow = getResources().getConfiguration().screenWidthDp < 600;       // a phone held upright: the three lists stack
        cols.setOrientation(narrow ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        cols.addView(column("Power runs", CenterLogs.only(all, CenterLogs.Kind.POWER), 0xFFFFB340, 0.9f, 1f), narrow ? stackLp(false) : lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        cols.addView(column("Brake tests", CenterLogs.only(all, CenterLogs.Kind.BRAKE), 0xFFFF5A4E, 0.1f, 1f), narrow ? stackLp(true) : colLp());
        cols.addView(column("Trail logs", CenterLogs.only(all, CenterLogs.Kind.TRAIL), 0xFF3DDC84, 0.9f, 0f), narrow ? stackLp(true) : colLp());
        if (!narrow) cols.setMinimumHeight(px(320));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cl.topMargin = px(16);
        body.addView(cols, cl);
        TextView note = HomeGlassUi.text(this, "Tap a file to open it (or share it when no app opens it); hold to share. Power runs, brake tests and trail logs are armed from the dash menu.",
                12, ink.faint, HomeGlassUi.REG);
        note.setSingleLine(false);
        note.setPadding(px(8), px(12), 0, 0);
        body.addView(note);
    }

    private LinearLayout.LayoutParams stackLp(boolean gap) {
        LinearLayout.LayoutParams l = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        if (gap) l.topMargin = px(12);
        return l;
    }

    private LinearLayout.LayoutParams colLp() {
        LinearLayout.LayoutParams l = lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        l.leftMargin = px(16);
        return l;
    }

    private LinearLayout banner() {
        LinearLayout p = glassPanel(ink.info, 0.1f, 0f, 0.8f);
        p.setOrientation(LinearLayout.HORIZONTAL);
        p.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(caps("Latest drive"));
        String title, sub;
        List<String[]> tiles = new ArrayList<>();         // label, value, sub, level (g, w, n)
        if (jeep && !jdrives.isEmpty()) {
            JeepDriveReport d = jdrives.get(0);
            title = day(d.startMs) + " · " + minText(d.minutes);
            sub = String.format(Locale.US, "%.1f mi", d.miles);
            double[] warm = new double[jdrives.size()];
            for (int i = 0; i < warm.length; i++) warm[i] = jdrives.get(i).warmMin;
            String delta = DriveDelta.warmUp(warm);
            if (delta != null) sub += " · " + delta;
            boolean warmStart = d.startCoolantF >= JeepDriveReport.WARM_F;
            tiles.add(new String[]{"Warm-up", Double.isNaN(d.warmMin) ? (warmStart ? "warm" : "—") : clock(d.warmMin),
                    Double.isNaN(d.warmMin) ? (warmStart ? "started warm" : "not reached") : "to 180 F", "n"});
            String mapD = DriveDelta.idleMap(series(jdrives, 1)), trimD = DriveDelta.trim(series(jdrives, 2)), voltD = DriveDelta.volts(series(jdrives, 3));
            tiles.add(new String[]{"Idle MAP", Double.isNaN(d.idleMap) ? "—" : String.format(Locale.US, "%.0f kPa", d.idleMap), Double.isNaN(d.idleMap) ? "no warm idle" : "warm idle", "n", mapD});
            tiles.add(new String[]{"Trim", Double.isNaN(d.idleLtft) ? "—" : String.format(Locale.US, "%+.1f%%", d.idleLtft), Double.isNaN(d.idleLtft) ? "no warm idle" : "long-term, idle",
                    Double.isNaN(d.idleLtft) ? "n" : Math.abs(d.idleLtft) > 15 ? "w" : "g", trimD});
            tiles.add(new String[]{"Volts", Double.isNaN(d.minVolts) ? "—" : String.format(Locale.US, "%.1f", d.minVolts), "lowest", Double.isNaN(d.minVolts) ? "n" : d.minVolts < 13 ? "w" : "g", voltD});
            if (d.stalls > 0) tiles.add(new String[]{"Stalls", String.valueOf(d.stalls), d.stalls == 1 ? "stall" : "stalls", "w"});
        } else if (!jeep && !drives.isEmpty()) {
            DriveReport d = drives.get(0);
            title = day(d.startMs) + " · " + minText(d.minutes);
            sub = Double.isNaN(d.miles) ? "" : String.format(Locale.US, "%.1f mi", d.miles);
            double[] warm = new double[drives.size()];
            for (int i = 0; i < warm.length; i++) warm[i] = drives.get(i).coolantWarmMin;
            String delta = DriveDelta.warmUp(warm);
            if (delta != null) sub += (sub.isEmpty() ? "" : " · ") + delta;
            tiles.add(new String[]{"Warm-up", Double.isNaN(d.coolantWarmMin) ? "—" : clock(d.coolantWarmMin), "coolant to 180 F", "n"});
            tiles.add(new String[]{"Oil", Double.isNaN(d.oilWarmMin) ? "—" : clock(d.oilWarmMin), "to 175 F", "n"});
            tiles.add(new String[]{"Boost", Double.isNaN(d.peakBoost) ? "—" : String.format(Locale.US, "%.1f psi", d.peakBoost), d.shortPulls == 0 ? "peak" : d.shortPulls + " short", d.shortPulls == 0 ? "n" : "w"});
            tiles.add(new String[]{"Bank gap", Double.isNaN(d.bankGap) ? "—" : String.format(Locale.US, "%.1f%%", d.bankGap), Double.isNaN(d.bankGap) ? "no warm idle" : "warm idle",
                    Double.isNaN(d.bankGap) ? "n" : Math.abs(d.bankGap) >= DriveReport.BANK_NOTICE ? "w" : "g"});
        } else {
            title = "No drives yet";
            sub = "Saved when the key goes off after 3 minutes or a mile";
        }
        TextView t = HomeGlassUi.text(this, title, 26, ink.text, HomeGlassUi.LIGHT);
        t.setPadding(0, px(12), 0, 0);
        left.addView(t);
        TextView s = HomeGlassUi.text(this, sub, 14, ink.dim, HomeGlassUi.REG);
        s.setPadding(0, px(2), 0, 0);
        left.addView(s);
        p.addView(left, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row = new LinearLayout(this);
        for (String[] ti : tiles) row.addView(tile(ti));
        LinearLayout.LayoutParams rp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        rp.leftMargin = px(28);
        p.addView(row, rp);

        TextView open = pill("Open report", PRIMARY);
        open.setOnClickListener(v -> startActivity(new Intent(this, DriveReportFullActivity.class)));
        p.addView(open, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return p;
    }

    /** One figure per drive, newest first (NaN where the drive had none): 1 idle MAP, 2 idle long-term trim, 3 lowest volts. */
    private static double[] series(List<JeepDriveReport> js, int which) {
        double[] out = new double[js.size()];
        for (int i = 0; i < out.length; i++) {
            JeepDriveReport d = js.get(i);
            out[i] = which == 1 ? d.idleMap : which == 2 ? d.idleLtft : d.minVolts;
        }
        return out;
    }

    private View tile(String[] t) {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        box(f, 16, 10);
        f.addView(HomeGlassUi.text(this, t[0], 13, ink.dim, HomeGlassUi.REG));
        TextView v = HomeGlassUi.text(this, t[1], 26, ink.text, HomeGlassUi.LIGHT);
        v.setPadding(0, px(2), 0, px(2));
        f.addView(v);
        f.addView(HomeGlassUi.text(this, t[2], 12, "g".equals(t[3]) ? ink.good : "w".equals(t[3]) ? ink.warn : ink.dim, HomeGlassUi.REG));
        if (t.length > 4 && t[4] != null) {                     // how it compares with the drives before (real stored figures only)
            TextView c = HomeGlassUi.text(this, t[4], 11, ink.dim, HomeGlassUi.REG);
            c.setSingleLine(false);
            c.setMaxWidth(px(150));
            f.addView(c);
        }
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l.rightMargin = px(12);
        f.setLayoutParams(l);
        return f;
    }

    private LinearLayout column(String title, List<CenterLogs.Entry> es, int tint, float gx, float gy) {
        LinearLayout p = glassPanel(tint, gx, gy, 0.8f);
        p.addView(caps(title + (logs == null ? "" : " · " + es.size())));
        if (logs == null || es.isEmpty()) {
            TextView t = HomeGlassUi.text(this, logs == null ? "Reading the files…" : "none yet", 15, ink.dim, HomeGlassUi.REG);
            t.setPadding(0, px(16), 0, 0);
            p.addView(t);
        }
        boolean first = true;
        for (CenterLogs.Entry e : es) {
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            l.topMargin = px(first ? 14 : 10);
            first = false;
            p.addView(runRow(e), l);
        }
        return p;
    }

    private View runRow(CenterLogs.Entry e) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        box(r, 16, 12);
        r.addView(HomeGlassUi.text(this, LogNames.when(e.timeMs, TimeZone.getDefault()), 14, ink.dim, HomeGlassUi.REG));
        RunFigure f = figures.get(e.where);
        if (f != null) {
            if (f.label != null) r.addView(HomeGlassUi.text(this, f.label, 16, ink.text, HomeGlassUi.REG));
            TextView big = HomeGlassUi.text(this, f.big, 32, ink.text, HomeGlassUi.THIN);
            big.setPadding(0, px(2), 0, px(2));
            r.addView(big);
            r.addView(HomeGlassUi.text(this, f.small, 13, ink.dim, HomeGlassUi.REG));
        } else {
            TextView sz = HomeGlassUi.text(this, CenterLogs.sizeText(e.size), 20, ink.text, HomeGlassUi.LIGHT);
            sz.setPadding(0, px(4), 0, 0);
            r.addView(sz);
        }
        r.setOnClickListener(v -> { kit.openFile(e); });
        r.setOnLongClickListener(v -> { kit.shareEntry(e); return true; });
        return r;
    }

    // ---------------- words ----------------

    private static String day(long ms) { return new SimpleDateFormat("MMM d", Locale.US).format(new Date(ms)); }

    private static String minText(double m) {
        if (Double.isNaN(m)) return "";
        int mins = (int) Math.round(m);
        return mins >= 60 ? (mins / 60) + " h " + (mins % 60) + " min" : mins + " min";
    }

    /** Minutes as m:ss ("4:10"). */
    private static String clock(double minutes) {
        int s = (int) Math.round(minutes * 60);
        return (s / 60) + ":" + String.format(Locale.US, "%02d", s % 60);
    }
}
