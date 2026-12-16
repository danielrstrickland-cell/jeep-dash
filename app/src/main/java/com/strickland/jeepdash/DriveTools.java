package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.net.Uri;

import com.strickland.jeepdash.core.BrakeTest;
import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.LogNames;
import com.strickland.jeepdash.core.PowerRun;
import com.strickland.jeepdash.core.TrailLog;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Set;

/**
 * The release 4 drive tools (reads only): the power run, the brake test and the trail log. The maths is in core
 * ({@link PowerRun}, {@link BrakeTest}, {@link TrailLog}); this feeds them from the live values and the tablet's GPS, saves
 * what they finish (a CSV for the runs, a GPX for the trail, in Downloads/JeepDash with the vehicle's name first) and
 * hands the dash a result card to show. The link service ticker calls {@link #tick}; the GPS calls {@link #location}.
 */
final class DriveTools {
    static final String POWER_PREF = "power_last_j", BRAKE_PREF = "brake_last_j", MASS_PREF = "vehicle_lb", AERO_PREF = "power_aero";

    /** A finished result for the dash to show once: title, text, and the saved file (may be null). */
    static final class Card {
        final String title, text;
        final Uri file;
        Card(String title, String text, Uri file) { this.title = title; this.text = text; this.file = file; }
    }

    final PowerRun power = new PowerRun();
    final BrakeTest brake = new BrakeTest();
    private volatile TrailLog trail = new TrailLog();
    private volatile boolean trailOn;
    private final Context ctx;
    private final SharedPreferences prefs;
    private final Runnable readListChanged;
    private volatile Card card;
    private long lastSpeedAt = Long.MIN_VALUE;

    DriveTools(Context c, Runnable readListChanged) {
        this.ctx = c.getApplicationContext();
        this.readListChanged = readListChanged;
        prefs = ctx.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE);
        power.setMassLb(prefs.getFloat(k(MASS_PREF), (float) defaultLb()));
        power.setAero(prefs.getBoolean(k(AERO_PREF), false));
        power.setLast(PowerRun.Result.parse(prefs.getString(k(POWER_PREF), "")));
        brake.setLast(BrakeTest.Result.parse(prefs.getString(k(BRAKE_PREF), "")));
    }

    /** Each car keeps its own weight, aero choice and last results (the Jeep's keys are unchanged). */
    private static String k(String base) { return Catalog.vehicle().key(base); }

    /** The Jeep's figure is the ZJ with a driver. The Cayenne Turbo: published curb weight 5,357 lb plus 250 lb for driver and tools (Dan); change it in the dialog. */
    private static double defaultLb() { return Catalog.porsche() ? 5607 : PowerRun.DEFAULT_LB; }

    // ---------------- what the tools need ----------------

    /** The values to read while a run is armed: road speed, and engine speed for the power run. */
    Set<String> withInputs(Set<String> ids) {
        Set<String> out = new java.util.LinkedHashSet<>(ids);
        if (power.state() != PowerRun.State.OFF && power.state() != PowerRun.State.DONE && power.state() != PowerRun.State.ABORTED) { out.add("speed"); out.add("rpm"); }
        if (brake.state() == BrakeTest.State.WAITING || brake.state() == BrakeTest.State.BRAKING) out.add("speed");
        return out;
    }

    boolean powerArmed() { PowerRun.State s = power.state(); return s == PowerRun.State.WAITING || s == PowerRun.State.RUNNING; }

    boolean brakeArmed() { BrakeTest.State s = brake.state(); return s == BrakeTest.State.WAITING || s == BrakeTest.State.BRAKING; }

    boolean trailOn() { return trailOn; }

    TrailLog trail() { return trail; }

    /** The tablet's accelerometer and GPS are wanted while a run is armed or the trail records. */
    boolean needsSensors() { return powerArmed() || brakeArmed() || trailOn; }

    boolean needsGps() { return powerArmed() || trailOn; }

    /** The dash's one-line status of what is armed ("" when nothing). */
    String status() {
        if (powerArmed() || power.state() == PowerRun.State.ABORTED) return power.status();
        if (brakeArmed() || brake.state() == BrakeTest.State.ABORTED) return brake.status();
        return "";
    }

    Card takeCard() { Card c = card; card = null; return c; }

    // ---------------- control ----------------

    void armPower() { brake.cancel(); power.arm(); readListChanged.run(); }

    void cancelPower() { power.cancel(); readListChanged.run(); }

    void armBrake() { power.cancel(); brake.arm(); readListChanged.run(); }

    void cancelBrake() { brake.cancel(); readListChanged.run(); }

    void setMassLb(double lb) {
        power.setMassLb(lb);
        prefs.edit().putFloat(k(MASS_PREF), (float) power.massLb()).apply();
    }

    void setAero(boolean on) {
        power.setAero(on);
        prefs.edit().putBoolean(k(AERO_PREF), on).apply();
    }

    void setTrail(boolean on) {
        if (on == trailOn) return;
        if (on) {
            trail = new TrailLog();
            trailOn = true;
        } else {
            trailOn = false;
            export();
        }
    }

    /** A drive ended (key off): a trail in progress is saved and a fresh one begins, so a forgotten toggle still keeps its file. */
    void driveEnded() { if (trailOn) export(); }

    private void export() {
        TrailLog t = trail;
        trail = new TrailLog();
        if (t.size() < 2) {
            if (!trailOn) card = new Card("Trail log", "Not saved: fewer than two GPS points were recorded (the GPS needs a clear view of the sky, and the Jeep has to move).", null);
            return;
        }
        com.strickland.jeepdash.core.Vehicle v = Catalog.vehicle();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String name = LogNames.named(v, "trail-" + stamp + ".gpx");
        String gpx = t.gpx(v, name.replace(".gpx", ""));
        Uri u = DriveLogStore.saveText(ctx, name, gpx, "application/gpx+xml");
        if (u != null) DriveShare.kick(ctx);                    // auto-share sends it to the Drive folder with the drive logs
        card = new Card("Trail log saved", String.format(Locale.US, "%d points, %.1f km%s%s\n%s", t.size(), t.distanceM() / 1000,
                Double.isNaN(t.grade()) ? "" : String.format(Locale.US, ", last grade %+.1f %%", t.grade()),
                Double.isNaN(t.altitudeFt()) ? "" : String.format(Locale.US, ", altitude %.0f ft", t.altitudeFt()),
                u == null ? "Could not save the file on this tablet." : "Saved in Downloads/JeepDash as " + name + " (GPX with roll and pitch). Sent to your Drive folder by auto-share when it is set up."), u);
    }

    // ---------------- feeds ----------------

    /** A GPS fix (main thread): goes into the trail while it records. Roll and pitch are the dash's own readings, blank when it makes none. */
    void location(Location l, LiveValues v) {
        if (!trailOn) return;
        long now = LinkService.now();
        double roll = Double.NaN, pitch = Double.NaN;
        if (v != null) {
            Double r = v.get("roll", now), p = v.get("pitch", now);
            if (r != null) roll = r;
            if (p != null) pitch = p;
        }
        trail.fix(l.getTime() > 0 ? l.getTime() : System.currentTimeMillis(), l.getLatitude(), l.getLongitude(),
                l.hasAltitude() ? l.getAltitude() : Double.NaN, l.hasAccuracy() ? l.getAccuracy() : Double.NaN,
                l.hasSpeed() ? l.getSpeed() : Double.NaN, roll, pitch);
    }

    /** Ticker thread, ten times a second: each new road-speed reading goes to whichever run is armed. */
    void tick(LiveValues v, long now) {
        if (trailOn) trail.publish(v, now);
        if (!powerArmed() && !brakeArmed()) { lastSpeedAt = Long.MIN_VALUE; return; }
        Long at = v.timeOf("speed");
        if (at == null || at == lastSpeedAt) return;
        Double mph = v.get("speed", at);
        if (mph == null || !at.equals(v.timeOf("speed"))) return;
        lastSpeedAt = at;
        long wall = System.currentTimeMillis();
        if (powerArmed()) {
            Double rpm = v.get("rpm", now), gps = v.get("gps_mph", now);
            double grade = trail.grade();
            PowerRun.Result r = power.sample(at, wall, mph, rpm, gps, Double.isNaN(grade) ? null : grade);
            if (r != null) finishedPower(r);
            else if (power.state() == PowerRun.State.ABORTED) readListChanged.run();
        } else {
            Double g = v.get("g_force", now);
            BrakeTest.Result r = brake.sample(at, wall, mph, g);
            if (r != null) finishedBrake(r);
            else if (brake.state() == BrakeTest.State.ABORTED) readListChanged.run();
        }
    }

    private void finishedPower(PowerRun.Result r) {
        prefs.edit().putString(k(POWER_PREF), r.line()).apply();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String name = LogNames.named(Catalog.vehicle(), "power-run-" + stamp + ".csv");
        Uri u = DriveLogStore.saveText(ctx, name, r.csv(Catalog.vehicle()), "text/comma-separated-values");
        if (u != null) DriveShare.kick(ctx);
        Diag.info("POWER", "power run finished: " + r.head() + (u == null ? " (CSV not saved)" : ", saved " + name));
        card = new Card("Power run: " + r.head(), join(r.lines()) + (u == null ? "\nCould not save the CSV." : "\nSaved as " + name), u);
        readListChanged.run();
    }

    private void finishedBrake(BrakeTest.Result r) {
        prefs.edit().putString(k(BRAKE_PREF), r.line()).apply();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String name = LogNames.named(Catalog.vehicle(), "brake-test-" + stamp + ".csv");
        Uri u = DriveLogStore.saveText(ctx, name, r.csv(Catalog.vehicle()), "text/comma-separated-values");
        if (u != null) DriveShare.kick(ctx);
        Diag.info("BRAKE", "brake test finished: " + r.head() + (u == null ? " (CSV not saved)" : ", saved " + name));
        card = new Card("Brake test: " + r.head(), join(r.lines()) + (u == null ? "\nCould not save the CSV." : "\nSaved as " + name), u);
        readListChanged.run();
    }

    private static String join(java.util.List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(sb.length() == 0 ? "" : "\n").append(l);
        return sb.toString();
    }
}
