package com.strickland.jeepdash;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.widget.Toast;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.CenterLogs;
import com.strickland.jeepdash.core.CenterSystem;
import com.strickland.jeepdash.core.DebugBundle;
import com.strickland.jeepdash.core.DiagLog;
import com.strickland.jeepdash.core.JeepDriveReport;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.PowerRun;
import com.strickland.jeepdash.core.BrakeTest;
import com.strickland.jeepdash.core.TrailLog;
import com.strickland.jeepdash.core.Vehicle;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * What the Logs and Reports screens do with the log files: list every file the app writes, open or share one, share all unsent,
 * save the diagnostics log, and build the debug bundle. The same logic as the Jeep Center's Logs tab (which still has its own copy).
 */
final class LogKit {
    private final Activity a;
    private final Vehicle vehicle = Catalog.vehicle();
    /** The link service, when bound (the debug bundle adds its link log). */
    LinkService service;
    /** Called after something was saved, so the list can be read again. */
    Runnable onChanged;

    LogKit(Activity a) { this.a = a; }

    void toast(String s) { Toast.makeText(a, s, Toast.LENGTH_SHORT).show(); }

    static List<CenterLogs.Entry> allLogs(Context ctx) {
        List<CenterLogs.Entry> out = new ArrayList<>(DriveLogStore.listAll(ctx));
        File[] priv = ctx.getFilesDir().listFiles((d, n) -> n.startsWith("exit-") || n.equals(DashApp.CRASH_FILE));
        if (priv != null) for (File f : priv) out.add(new CenterLogs.Entry(f.getName(), "file:" + f.getAbsolutePath(), f.length(), f.lastModified()));
        File mis = ctx.getExternalFilesDir("misfire");
        File[] ms = mis == null ? null : mis.listFiles((d, n) -> n.endsWith(".csv"));
        if (ms != null) for (File f : ms) out.add(new CenterLogs.Entry(f.getName(), "file:" + f.getAbsolutePath(), f.length(), f.lastModified()));
        return CenterLogs.sorted(out);
    }

    void openFile(CenterLogs.Entry e) {
        try {
            if (e.where.startsWith("file:")) { shareEntry(e); return; }
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(e.where), mime(e.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(i);
        } catch (RuntimeException ex) {
            shareEntry(e);
        }
    }

    static String mime(String name) {
        String n = name.toLowerCase(Locale.US);
        return n.endsWith(".csv") ? "text/csv" : n.endsWith(".json") ? "application/json" : n.endsWith(".gpx") ? "application/gpx+xml" : n.endsWith(".zip") ? "application/zip" : "text/plain";
    }

    void shareEntry(CenterLogs.Entry e) {
        Diag.info("CENTER", "share " + e.name);
        try {
            Intent i = new Intent(Intent.ACTION_SEND).setType(mime(e.name)).putExtra(Intent.EXTRA_SUBJECT, e.name);
            if (e.where.startsWith("file:")) {
                byte[] data = java.nio.file.Files.readAllBytes(new File(e.where.substring(5)).toPath());
                String text = new String(data, StandardCharsets.UTF_8);
                i.setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.length() > 100000 ? text.substring(0, 100000) : text);
            } else {
                i.putExtra(Intent.EXTRA_STREAM, Uri.parse(e.where)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            a.startActivity(Intent.createChooser(i, "Share " + e.name));
        } catch (IOException | RuntimeException ex) {
            toast("Could not share: " + ex.getMessage());
        }
    }

    void shareUnsent() {
        Intent all = DriveShare.unsentIntent(a);
        Diag.info("CENTER", "share all unsent: " + (all == null ? "nothing waiting" : "sheet opened"));
        if (all == null) { toast("Nothing waiting: every log has been sent"); return; }
        a.startActivity(all);
    }

    void saveDiag() {
        String name = "jeepdash-perf-" + stamp() + ".txt";
        Uri u = DriveLogStore.saveText(a, name, deviceInfo() + Diag.LOG.export((int) buildNumber(), null, DiagLog.INFO, null, 400000));
        if (u != null) DriveShare.kick(a);
        toast(u == null ? "Could not save the file" : "Saved " + name);
        if (onChanged != null) onChanged.run();
    }

    /** One zip with the link log, trace, last crash, performance log and device info; saved next to the other logs and shared. */
    void debugBundle() {
        try {
            String perf = Diag.LOG.export((int) buildNumber(), null, DiagLog.INFO, DiagLog.GFX, 400000);
            DebugBundle b = new DebugBundle()
                    .add("device.txt", deviceInfo())
                    .add("link-log.txt", service == null ? null : "Build " + buildNumber() + "\n" + service.linkLog())
                    .add("diagnostics.txt", Diag.LOG.export((int) buildNumber(), null, DiagLog.INFO, null, 400000))
                    .add("performance.txt", perf)
                    .add("last-crash.txt", DashApp.latestCrash(a) != null ? DashApp.latestCrash(a) : DashApp.lastCrash(a))
                    .add("logs-list.txt", listing())
                    .add("system.txt", CenterSystem.text(CenterSystem.groups(info(), TimeZone.getDefault(), vehicle)));
            String name = DebugBundle.fileName(vehicle, stamp());
            Uri u = DriveLogStore.saveBytes(a, name, b.zip(), "application/zip");
            Diag.info("CENTER", "debug bundle " + name + (u == null ? " NOT saved" : ""));
            if (u == null) { toast("Could not save the bundle"); return; }
            DriveShare.kick(a);
            Intent i = new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, u)
                    .putExtra(Intent.EXTRA_SUBJECT, "Jeep Dash debug bundle").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(i, "Send the debug bundle"));
            if (onChanged != null) onChanged.run();
        } catch (IOException | RuntimeException e) {
            toast("Debug bundle failed: " + e.getMessage());
        }
    }

    String listing() {
        StringBuilder sb = new StringBuilder();
        for (CenterLogs.Entry e : allLogs(a)) sb.append(CenterLogs.line(e, TimeZone.getDefault())).append('\n');
        return sb.toString();
    }

    String deviceInfo() {
        return "Jeep Dash dash-" + buildNumber() + " (" + vehicle.logTag() + ")\nDevice: " + Build.MANUFACTURER + " " + Build.MODEL + ", Android "
                + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")\nFree storage: " + String.format(Locale.US, "%.1f GB", freeGb()) + "\n";
    }

    CenterSystem.Info info() {
        CenterSystem.Info i = new CenterSystem.Info();
        long now = LinkService.now();
        i.build = "dash-" + buildNumber();
        TimeZone.getDefault();
        i.freeGb = freeGb();
        Integer unsent = unsentCount();
        i.unsentLogs = unsent;
        Intent bat = a.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bat != null) {
            int st = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            i.charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
        }
        if (vehicle == Vehicle.JEEP) {
            Double oil = MaintStore.get(a).oilLeft();
            i.oilDueMi = oil;
        }
        if (service == null) { i.link = "not bound"; return i; }
        LiveValues v = service.values();
        i.link = service.status() == LinkService.Status.LIVE ? "LIVE" : service.status().name() + (service.statusDetail() == null || service.statusDetail().isEmpty() ? "" : " (" + service.statusDetail() + ")");
        i.readsPerSec = service.readsPerSecond();
        i.missed5min = service.missedSince(5 * 60_000L);
        i.line = service.lineText();
        i.dongle = service.dongleName();
        i.socketVolts = v.get(Catalog.SOCKET_V, now);
        i.engineRpm = v.get("rpm", now);
        if (vehicle == Vehicle.JEEP) {
            CenterSystem.applyBackup(i, service.flashCheckResult(), service.flashCheckAtMs());
            i.toolsLock = service.toolsUnlocked() ? "unlocked this key cycle" : "locked (run Check computer matches backup)";
        }
        i.fuelGal = v.get("fuel_used", now);
        i.mpg = v.get("mpg_avg", now);
        if (i.fuelGal != null && i.mpg != null) i.distanceMi = i.fuelGal * i.mpg;
        long started = LinkService.driveStartedMs();
        if (started > 0) i.driveMin = Math.max(0, (now - started) / 60000.0);
        double mx = service.tripMaxCoolantF();
        i.maxCoolantF = Double.isNaN(mx) ? null : mx;
        i.stalls = service.stallsCaught();
        i.glitches = service.glitches();
        i.gpsMph = v.get("gps_mph", now);
        i.speedoErrPct = v.get("speedo_err", now);
        i.altitudeFt = v.get(TrailLog.ALTITUDE, now);
        i.gradePct = v.get(TrailLog.GRADE, now);
        i.rollDeg = v.get("roll", now);
        i.pitchDeg = v.get("pitch", now);
        i.gNow = v.get("g_force", now);
        i.tabletTempF = v.get("tablet_temp", now);
        i.tabletBatteryPct = v.get("tablet_batt", now);
        if (vehicle == Vehicle.JEEP) {
            String h = CodeHistoryStore.text(a);
            if (h != null) {
                String[] lines = h.split("\n");
                i.codesSeen = lines[0] + (lines.length > 1 ? "  (+" + (lines.length - 1) + " more)" : "");
            }
            List<JeepDriveReport> ds = JeepDriveReport.parseAll(a.getSharedPreferences(DashApp.PREFS, Activity.MODE_PRIVATE).getString(LinkService.JEEP_DRIVE_REPORTS_PREF, ""));
            if (!ds.isEmpty()) {
                JeepDriveReport last = ds.get(0), first = ds.get(ds.size() - 1);
                if (!Double.isNaN(last.crankVolts) && last.crankVolts > 0) { i.lastStartVolts = last.crankVolts; i.lastStartSecs = Double.isNaN(last.crankSecs) ? null : last.crankSecs; }
                if (!Double.isNaN(first.idleLtft) && !Double.isNaN(last.idleLtft)) { i.idleTrimFrom = first.idleLtft; i.idleTrimTo = last.idleLtft; i.idleTrimDrives = ds.size(); }
            }
            Double pw = v.get(PowerRun.LAST, now), bk = v.get(BrakeTest.LAST, now);
            i.lastPower = pw == null ? null : String.format(Locale.US, "%.0f whp", pw);
            i.lastBrake = bk == null ? null : String.format(Locale.US, "%.2f g", bk);
        }
        return i;
    }

    double freeGb() {
        try {
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            return fs.getAvailableBytes() / 1073741824.0;
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }

    Integer unsentCount() {
        try {
            return CenterLogs.unsent(allLogs(a), DriveShare.sentNames(a), DriveLogStore.openName()).size();
        } catch (RuntimeException e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    long buildNumber() {
        try {
            android.content.pm.PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    static String stamp() { return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()); }

    /** The first ~1500 characters of a saved file (a trail log keeps its distance and duration in the GPX metadata); null when it cannot be read. Not on the main thread. */
    static String headText(Context c, CenterLogs.Entry e) {
        try (java.io.InputStream in = e.where.startsWith("file:") ? new java.io.FileInputStream(new File(e.where.substring(5)))
                : c.getContentResolver().openInputStream(Uri.parse(e.where))) {
            if (in == null) return null;
            java.io.Reader r = new java.io.InputStreamReader(in, StandardCharsets.UTF_8);
            char[] buf = new char[1500];
            int n = r.read(buf);
            return n <= 0 ? null : new String(buf, 0, n);
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }

    /** The first line of a saved file (where a power run or brake test keeps its figures); null when it cannot be read. Not on the main thread. */
    static String firstLine(Context c, CenterLogs.Entry e) {
        try (java.io.InputStream in = e.where.startsWith("file:") ? new java.io.FileInputStream(new File(e.where.substring(5)))
                : c.getContentResolver().openInputStream(Uri.parse(e.where))) {
            if (in == null) return null;
            return new java.io.BufferedReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8)).readLine();
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }
}
