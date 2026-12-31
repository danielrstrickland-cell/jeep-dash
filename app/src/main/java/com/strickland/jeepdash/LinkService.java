package com.strickland.jeepdash;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.AudioManager;
import android.os.Binder;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.GmScan;
import com.strickland.jeepdash.core.SilveradoProbe;
import com.strickland.jeepdash.core.SilveradoProtocol;
import com.strickland.jeepdash.core.SilveradoRunner;
import com.strickland.jeepdash.core.Vehicle;
import com.strickland.jeepdash.core.DongleSession;
import com.strickland.jeepdash.core.DriveLogWriter;
import com.strickland.jeepdash.core.EngineComputer;
import com.strickland.jeepdash.core.FuelUse;
import com.strickland.jeepdash.core.Gears;
import com.strickland.jeepdash.core.ProfileRoute;
import com.strickland.jeepdash.core.RouteWatch;
import com.strickland.jeepdash.core.DiagLog;
import com.strickland.jeepdash.core.KeepAlive;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.Motion;
import com.strickland.jeepdash.core.MisfireCodes;
import com.strickland.jeepdash.core.NormalReadings;
import com.strickland.jeepdash.core.Param;
import com.strickland.jeepdash.core.PauseGate;
import com.strickland.jeepdash.core.RollingCapture;
import com.strickland.jeepdash.core.KwpRunner;
import com.strickland.jeepdash.core.PollRunner;
import com.strickland.jeepdash.core.Poller;
import com.strickland.jeepdash.core.PollScheduler;
import com.strickland.jeepdash.core.SciCodes;
import com.strickland.jeepdash.core.TruckTest;
import com.strickland.jeepdash.core.SpeedCorrection;
import com.strickland.jeepdash.core.SpeedVolume;
import com.strickland.jeepdash.core.TimingPulled;
import com.strickland.jeepdash.core.LabQueue;
import com.strickland.jeepdash.core.LabSource;
import com.strickland.jeepdash.core.Trace;
import com.strickland.jeepdash.core.ActuatorTests;
import com.strickland.jeepdash.core.ValueScan;
import com.strickland.jeepdash.core.CrossCheck;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the dongle connection alive in the background: connects, runs the read loop, reconnects on its own,
 * and writes the drive log. Read-only toward either car, except for clearing stored codes when the owner asks
 * (see PollRunner / Protocols).
 */
public class LinkService extends Service {

    public enum Status { SEARCHING, CONNECTING, SETTING_UP, LIVE, RECONNECTING, BUSY, NO_PERMISSION, PAUSED }

    /** Both callbacks arrive on the main thread. onValues comes about ten times a second. */
    public interface Listener {
        void onValues(LiveValues v);
        void onStatus(Status s, String detail);
    }

    /** Answer to a codes request, on the main thread. codes is null when the engine computer gave no list. */
    public interface CodesListener {
        void onCodes(List<Integer> codes, SciCodes.Outcome cleared);
    }

    private static final class CodesJob {
        final boolean clear;
        final CodesListener listener;
        CodesJob(boolean clear, CodesListener listener) { this.clear = clear; this.listener = listener; }
    }

    public final class LocalBinder extends Binder {
        public LinkService service() { return LinkService.this; }
    }

    static final String ACTION_STOP = "com.strickland.jeepdash.STOP";
    static final String BUSY_DETAIL =
            "Can't reach the dongle. Check it's plugged in, then close the GearWrench app and turn off your iPhone's Bluetooth.";
    static final String KEY_OFF_DETAIL = "Waiting for the engine computer. Turn the key on.";

    /** Shown on the dash while the Jeep Tune app has the dongle. */
    static final String PAUSED_DETAIL = "Paused \u2014 Jeep Tune reading";

    // ---------------- pause while Jeep Tune reads (see BusyReceiver and core PauseGate) ----------------

    /**
     * Jeep Tune's busy broadcasts land here, in this process even when the service is not running, so the
     * state is already right when the service starts. The 90 s failsafe is in the gate.
     */
    private static final PauseGate GATE = new PauseGate(LinkService::now);
    private static volatile LinkService instance;

    /** The running service, or null when it is not running (the Kindle board reads live values from it). */
    static LinkService current() { return instance; }

    /** True while Jeep Tune has the dongle: nothing here may talk to it. */
    static boolean tunePaused() { return GATE.isPaused(); }

    /** The running service, or null: for the navigation, which outlives any one screen. */
    static LinkService running() { return instance; }

    static void onTuneBusy(boolean busy) {
        GATE.onBusy(busy);
        LinkService s = instance;
        if (s != null) s.note("Jeep Tune busy=" + busy);
    }

    private static final String CHANNEL = "link";
    private static final int NOTIFICATION_ID = 1;
    private static final long OTHER_LINE_EVERY_MS = 60000;
    private static final long RETRY_MS = 3000;
    /** Shown when the dongle is not paired and the app may not look for it yet; the dash asks when it sees this. */
    static final String NEED_SCAN_DETAIL = "Allow the permission so the app can find the dongle";
    private static final int SCAN_SECONDS = 13;
    private static final long IDLE_STOP_MS = 120000;       // dash closed and no data from the Jeep: let go of the dongle
    private static final long DATA_GAP_MS = 30000;         // rows keep going through short gaps (generic blocks, stalls)
    private static final long LOG_CLOSE_MS = 90000;        // 90 s without data ends the drive's log (it is shared as soon as it closes)

    /** The clock every reading is stamped with. Use this (not wall time) when asking LiveValues for a value. */
    public static long now() { return SystemClock.elapsedRealtime(); }

    // When the current drive started (on the now() clock), 0 before the first: the same moment the drive log
    // starts, when the engine computer answers after 5 minutes or more of silence. "This drive" gauges use it.
    private static volatile long driveStartedMs;
    private boolean driving;

    public static long driveStartedMs() { return driveStartedMs; }

    private final LocalBinder binder = new LocalBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final LiveValues values = new LiveValues();
    private volatile boolean dongleHold;
    private boolean countedViaCable;
    private CableLink cableLink;               // the Durametric cable as a second way in on the Cayenne (off unless switched on)
    private final Trace trace = new Trace(2000);
    // Misfire catcher: the last 30 s of readings, kept in memory; see MisfireCodes and RollingCapture.
    private RollingCapture misfire;

    private volatile Set<String> active = new LinkedHashSet<>();
    private volatile Set<String> requested = new LinkedHashSet<>();     // what the screen in front asked for
    private volatile boolean recordAll;                     // "Record everything": every value read, for the drive log
    private volatile Set<String> dashShown = new LinkedHashSet<>();     // the dash's gauges, in front or not
    private boolean fuelCounting;
    private FuelUse fuel;                   // the one fuel counter (see FuelStore); fed here, every tick
    private NormalReadings normal;          // the learning alerts (see NormalStore); fed here once a second
    private volatile boolean learnNearIdle, learnStoppedWarm;      // what it needs read right now (refreshActive)
    private final TimingPulled timing = new TimingPulled();        // the Jeep's "Timing pulled" gauge
    private volatile ValueScan scan;        // "Scan all values": the one under way, or the last one
    private volatile boolean scanOpen;      // a scan is under way: live data waits for it
    private volatile CrossCheck cross;      // "Get cross-check data" (Cayenne): the one under way, or the last one
    private volatile boolean crossOpen;     // it is under way (scanOpen is set too, so live data waits)
    private volatile Uri crossUri;
    private volatile String crossName, crossCsv;
    private volatile Uri scanUri;           // where the last scan was saved (null if it could not be)
    private volatile String scanName, scanCsv;
    private volatile SpeedVolume.Strength volumeStrength = SpeedVolume.Strength.OFF;   // volume follows speed
    // Gear, pull/braking and the 0-60 timer come from the car's readings alone, so they are worked out here and
    // keep going (and reach the drive log) whichever screen is in front. The screen's sensors add to carMotion:
    // the first shove of a launch and GPS speed standing in (see TabletSensors).
    private final Motion carMotion = new Motion();
    // the Cayenne's health watches and timers, and its oil-change countdown (see CayenneWatch, ServiceCountdown)
    private final com.strickland.jeepdash.core.CayenneWatch cayenne = new com.strickland.jeepdash.core.CayenneWatch();
    private com.strickland.jeepdash.core.DriveReport.Recorder driveRec = new com.strickland.jeepdash.core.DriveReport.Recorder();
    static final String DRIVE_REPORTS_PREF = "drive_reports_p";
    /** The Jeep's last ten drives (see JeepDriveReport), one line each, newest first. */
    static final String JEEP_DRIVE_REPORTS_PREF = "drive_reports_j";
    /** The tune label every Jeep drive is stamped with (set in the drive report), and the drives kept per label (see TuneCompare). */
    static final String TUNE_LABEL_PREF = "tune_label_j", TUNE_DRIVES_PREF = "tune_drives_j";
    private com.strickland.jeepdash.core.JeepDriveReport.Recorder jeepRec = new com.strickland.jeepdash.core.JeepDriveReport.Recorder();
    private volatile java.util.List<com.strickland.jeepdash.core.JeepDriveReport> jeepDrives;
    private final com.strickland.jeepdash.core.CodeSnapshots.Ring codeRing = new com.strickland.jeepdash.core.CodeSnapshots.Ring();
    /** When the codes are read by themselves during a drive (at a standstill only), so each drive log has its own reads. */
    private final com.strickland.jeepdash.core.CodeReadPlan codePlan = new com.strickland.jeepdash.core.CodeReadPlan();
    private final com.strickland.jeepdash.core.KeyOnCheck keyOn = new com.strickland.jeepdash.core.KeyOnCheck();
    private boolean engineRunning;

    // ---------------- release 3: learned trim map, idle control health, parked drain, cranking test (reads only) ----------------

    static final String TRIM_PREF = "trim_cells_j", PARKED_PREF = "parked_volts_j", CRANK_PREF = "crank_last_j";
    private com.strickland.jeepdash.core.LearnedTrim trim;
    private final com.strickland.jeepdash.core.IdleHealth idleHealth = new com.strickland.jeepdash.core.IdleHealth();
    private com.strickland.jeepdash.core.ParkedDrain parked;
    private com.strickland.jeepdash.core.CrankTest crank;
    private boolean atIdle;
    private long silentSince = -1, trimSavedAt, lastParkSockAt = -1;
    private int parkedSavedCount = -1;

    /** Loads what release 3 keeps across drives (once). */
    private synchronized void release3() {
        if (trim != null) return;
        android.content.SharedPreferences p = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        trim = com.strickland.jeepdash.core.LearnedTrim.parse(p.getString(TRIM_PREF, ""));
        parked = com.strickland.jeepdash.core.ParkedDrain.parse(p.getString(PARKED_PREF, ""));
        parkedSavedCount = parked.count();
        crank = new com.strickland.jeepdash.core.CrankTest(com.strickland.jeepdash.core.CrankTest.parse(p.getString(CRANK_PREF, "")));
    }

    private void saveTrim() {
        if (trim == null || !trim.takeDirty()) return;
        getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).edit().putString(TRIM_PREF, trim.serialize()).apply();
        trimSavedAt = now();
    }

    /** Ticker thread, ten times a second (Jeep): times a start, and has the runner read the socket volts at full speed while it lasts. */
    private void watchCrank() {
        if (!jeep() || status != Status.LIVE) return;
        release3();
        com.strickland.jeepdash.core.CrankTest.Result r = crank.feed(values, now(), System.currentTimeMillis());
        Poller p = runner;
        if (p instanceof PollRunner) ((PollRunner) p).setCranking(crank.cranking());
        if (r != null) {
            note("-- " + r.text());
            getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).edit().putString(CRANK_PREF, r.line()).apply();
            jeepRec.crank(r);
        }
    }

    /** Ticker thread, once a second (Jeep): idle control, trim map, and the parked battery watch (see ParkedDrain). */
    private void watchRelease3(long t) {
        release3();
        long wall = System.currentTimeMillis();
        boolean idleNow = com.strickland.jeepdash.core.IdleHealth.warmIdle(values, t);
        if (idleNow != atIdle) {
            atIdle = idleNow;
            refreshActive();                    // the idle values are read only at warm idle
        }
        String ih = idleHealth.sample(values, t);
        if (ih != null) { note("-- warning: " + ih); jeepAlerts.raise(ih, dashFront); }
        trim.sample(values, t);
        if (t - trimSavedAt > 60_000) saveTrim();

        Poller poller = runner;
        PollRunner pr = poller instanceof PollRunner ? (PollRunner) poller : null;
        if (pr == null) return;
        if (pr.vehicleAnswering()) {
            silentSince = -1;
            parked.spellOver();
            if (pr.parked()) pr.setParked(false);
            return;
        }
        if (silentSince < 0) silentSince = t;
        if (t - silentSince < com.strickland.jeepdash.core.ParkedDrain.PARK_AFTER_MS) return;
        if (!pr.parked()) {                     // key off for a while: from here only the dongle's volts are read
            pr.setParked(true);
            parked.parkBegins();
            note("-- parked: engine computer silent, only the dongle's volts are read now");
            refreshActive();
        }
        Double sv = values.get(Catalog.SOCKET_V, t);
        Long svAt = values.timeOf(Catalog.SOCKET_V);
        String w = parked.sample(true, sv, wall);
        if (w != null) { note("-- warning: " + w); jeepAlerts.raise(w, dashFront); }
        if (parked.count() != parkedSavedCount) {
            parkedSavedCount = parked.count();
            getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).edit().putString(PARKED_PREF, parked.serialize()).apply();
        }
        if (sv != null && svAt != null && svAt != lastParkSockAt) {
            lastParkSockAt = svAt;
            if (parked.wakeCheck(sv)) {
                note(String.format(java.util.Locale.US, "-- parked: volts %.2f show the key or engine came on, asking the engine computer again", sv));
                pr.setParked(false);
                silentSince = t;
            }
        }
    }

    /** Ends the drive being recorded (key off, or a new drive starting) and keeps its summary when it was worth keeping. */
    private void saveDriveReport() {
        if (driveTools != null) driveTools.driveEnded();
        com.strickland.jeepdash.core.DriveReport.Recorder rec = driveRec;
        driveRec = new com.strickland.jeepdash.core.DriveReport.Recorder();
        com.strickland.jeepdash.core.JeepDriveReport.Recorder jrec = jeepRec;
        jeepRec = new com.strickland.jeepdash.core.JeepDriveReport.Recorder();
        if (jeep()) {
            saveTrim();
            com.strickland.jeepdash.core.JeepDriveReport j = jrec.finish();
            if (j != null) {
                android.content.SharedPreferences jp = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
                String text = com.strickland.jeepdash.core.JeepDriveReport.add(jp.getString(JEEP_DRIVE_REPORTS_PREF, ""), j);
                jp.edit().putString(JEEP_DRIVE_REPORTS_PREF, text)
                        .putString(TUNE_DRIVES_PREF, com.strickland.jeepdash.core.TuneCompare.add(jp.getString(TUNE_DRIVES_PREF, ""), j)).apply();
                jeepDrives = com.strickland.jeepdash.core.JeepDriveReport.parseAll(text);
            }
            return;
        }
        if (!Catalog.porsche()) return;
        com.strickland.jeepdash.core.DriveReport r = rec.finish();
        if (r == null) return;
        android.content.SharedPreferences p = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        p.edit().putString(DRIVE_REPORTS_PREF, com.strickland.jeepdash.core.DriveReport.add(p.getString(DRIVE_REPORTS_PREF, ""), r)).apply();
    }
    private com.strickland.jeepdash.core.ServiceCountdown oil;
    private long oilTickAt = -1;
    private static final String OIL_PREF = "oil_countdown_p";
    private final Gears gears = Catalog.silverado() ? Gears.silverado() : Catalog.porsche() ? Gears.porsche() : Gears.jeep();
    private static final String GEARING_KEY = Catalog.vehicle().key("gearing");
    private static final long RPM_WITHIN_MS = 1500;        // engine and road speed this close in time make a pair
    private double savedGearing;                            // ticker thread: the learned gearing as last saved
    private long lastSpeedAt = Long.MIN_VALUE;              // ticker thread: the speed reading carMotion had last
    private final SpeedCorrection.Gps speedGps = new SpeedCorrection.Gps();
    private volatile double speedCorrection;                // percent, this car's
    private volatile boolean activeDirty;
    private volatile Status status = Status.SEARCHING;
    private volatile String detail = "";
    private volatile boolean running;
    private volatile int generation;        // each worker thread has its own; an old one stops when it changes
    private volatile boolean anyBound;
    private volatile boolean soundOnly;                     // dash closed, dongle let go, alive only for the DSP or the player
    private volatile boolean foreground;
    private volatile DongleSession session;
    private volatile Poller runner;
    private volatile int readsPerSec;
    private volatile CodesJob codesJob;
    private Thread worker;
    private ScheduledExecutorService ticker;

    // ticker-thread state
    private Poller countedRunner;
    private int countedReads;
    private long lastUsefulMs;
    private volatile DriveLogWriter log;
    private long logStartMs, lastDataMs, logRetryAfterMs, logStartWallMs, driveWallMs;
    private int rowsSinceFlush;
    private SpeedVolume volume;             // set while it is raising the volume; null otherwise
    private SpeedVolume.Strength volumeFor; // the strength that one was made for

    // ---------------- what the dash uses ----------------

    public void addListener(Listener l) {
        listeners.add(l);
        l.onStatus(status, detail);
    }

    public void removeListener(Listener l) { listeners.remove(l); }

    /**
     * The values on screen right now; only these are read from the Jeep, plus what the fuel counter needs
     * (see FuelUse.withInputs), so fuel is counted for the whole drive whichever screen is in front.
     */
    public void setActiveParams(Set<String> ids) {
        requested = new LinkedHashSet<>(ids);
        refreshActive();
    }

    /** The gauges on the dash: its fuel gauges keep the fuel counter going while another screen is in front. */
    public void setDashGauges(Set<String> ids) {
        dashShown = new LinkedHashSet<>(ids);
        refreshActive();
    }

    /** Works the read list out again (also after a fill-up was marked). */
    public void refreshActive() {
        if (stallOn && jeep()) {            // hot stall watch: only its few values, so each updates faster
            active = com.strickland.jeepdash.core.StallWatch.idSet();
            activeDirty = true;
            return;
        }
        FuelUse f = fuel;
        Set<String> ids = FuelUse.withInputs(wanted(), dashShown, Catalog.vehicle(), f != null && f.counting());
        ids = Motion.withCarInputs(ids, dashShown);              // gear, pull and 0-60 behind another screen
        ids = TimingPulled.withInputs(ids, dashShown, Catalog.vehicle());     // timing pulled, likewise
        if (jeep() && !ids.isEmpty()) {                          // overheat guard and charging check watch behind every screen
            ids = com.strickland.jeepdash.core.OverheatGuard.withInputs(ids);
            ids = com.strickland.jeepdash.core.ChargingCheck.withInputs(ids);
            ids = com.strickland.jeepdash.core.JeepPanels.driveInputs(ids);            // the drive report records every drive
            ids = com.strickland.jeepdash.core.JeepPanels.inputs(ids);                 // converter and charging gauges
            ids = com.strickland.jeepdash.core.KeyOnCheck.withInputs(ids, engineRunning);   // the key-on check, engine off only
            ids = com.strickland.jeepdash.core.LearnedTrim.withInputs(ids);            // the learned trim map keeps filling behind every screen
            ids = com.strickland.jeepdash.core.IdleHealth.withInputs(ids, atIdle);     // the idle watch (its values only at warm idle)
            ids = com.strickland.jeepdash.core.ParkedDrain.withInputs(ids, engineRunning);   // socket volts while the engine is off (parked drain, cranking)
            ids = com.strickland.jeepdash.core.TransLog.withInputs(ids, engineRunning);      // trans temp and governor pressure for every drive log
        }
        // the learning alerts: engine speed, then road speed and coolant near idle, the idle values at warm idle
        if (normal != null) ids = NormalReadings.withInputs(ids, Catalog.vehicle(), learnNearIdle, learnStoppedWarm);
        if (Catalog.porsche()) ids = com.strickland.jeepdash.core.CayenneWatch.withInputs(ids, learnStoppedWarm);
        if (jeep()) ids = tools().withInputs(ids);                // road and engine speed while a power run or brake test is armed
        if (jeep()) ids = com.strickland.jeepdash.core.TransSniff.withInputs(ids, sniff.running());   // rpm, mph and throttle beside every sniff answer
        ids = SpeedVolume.withSpeed(ids, volumeStrength);         // speed is read while volume follows it
        ids = SoundEngine.withInputs(ids, this, !jeep());        // and what the Sound hub's DSP follows
        // the Silverado: only the standard readings are ever asked of the truck; GM extras wait to be confirmed
        active = Catalog.silverado() ? com.strickland.jeepdash.core.SilveradoCatalog.pollable(ids) : ids;
        activeDirty = true;
        CableLink cl = cableLink;
        if (cl != null) cl.setActive(active);
    }

    /** The cable test runs: the dongle stays off the car's plug until it is over. */
    void holdDongle(boolean on) { dongleHold = on; }

    /** The dongle is reading the engine right now (the cable then leaves the engine alone). */
    private boolean dongleLive() {
        Poller r = runner;
        return status == Status.LIVE && r != null && r.vehicleAnswering();
    }

    /** True while the Durametric cable is the source for the engine values (the dongle then stays out of the way). */
    private boolean cableEngineLive() {
        CableLink cl = cableLink;
        return cl != null && cl.engineLive();
    }

    /** Why a dongle-only tool (Lab, value scan, cross-check) can't run: the cable may be the source, or the dongle is not connected. */
    public String noDongleWhy() {
        return cableEngineLive()
                ? "The Durametric cable is reading the engine right now, and this tool works through the dongle only. Unplug the cable or turn off Cable gauges and codes (USB cable test screen), then try again."
                : ramComputer() ? EngineComputer.NOT_ON_RAM : "The dongle is not connected to the car yet.";
    }

    /** Where the engine values come from right now: "Durametric cable", "dongle", or "" when nothing is live. */
    public String sourceName() {
        if (cableEngineLive()) return "Durametric cable";
        return status == Status.LIVE && runner != null ? "dongle" : "";
    }

    /** How old the cluster and transmission values are (cable only), as text; empty when none are read. */
    public String cableAgeText() {
        CableLink cl = cableLink;
        return cl == null ? "" : cl.otherAge();
    }

    // ---------------- gear, pull/braking, 0-60 ----------------

    /** For the screen's sensors to add the first shove of a launch and GPS speed (see TabletSensors). */
    public Motion carMotion() { return carMotion; }

    private TabletHealth tablet;

    // release 4: power run, brake test, trail log (reads only; see DriveTools)
    private DriveTools driveTools;

    /** The power run, brake test and trail log (created on first use). */
    synchronized DriveTools tools() {
        if (driveTools == null) driveTools = new DriveTools(this, this::refreshActive);
        return driveTools;
    }

    /** The tablet's heat and battery watch (Jeep only; null on the Porsche and the Silverado). */
    TabletHealth tablet() { return tablet; }

    /** The dash is in front: it shows the tablet's alerts itself, so no notification. */
    void setDashInFront(boolean front) {
        dashFront = front;
        if (tablet != null) tablet.setDashInFront(front);
    }

    // ---------------- Jeep warnings: overheat guard, trans temp, charging check (reads only) ----------------

    private volatile boolean dashFront;
    private final com.strickland.jeepdash.core.OverheatGuard overheat = new com.strickland.jeepdash.core.OverheatGuard();
    private final com.strickland.jeepdash.core.ChargingCheck charging = new com.strickland.jeepdash.core.ChargingCheck();
    private JeepAlerts jeepAlerts;

    /** Ticker thread, once a second: feeds the Jeep's guards and raises a message when a new warning begins. */
    private void watchJeep() {
        if (!jeep() || status != Status.LIVE) return;
        long t = now();
        Double cool = values.get("coolant", t);
        if (cool != null && (Double.isNaN(tripMaxCoolantF) || cool > tripMaxCoolantF)) tripMaxCoolantF = cool;
        if (jeepAlerts == null) jeepAlerts = new JeepAlerts(this);
        com.strickland.jeepdash.core.OverheatGuard.Alert a = overheat.sample(values, t);
        String c = charging.sample(values, t);
        if (a != null) {
            note("-- warning: " + a.message);
            jeepAlerts.raise(a.message, dashFront);
            if (cool != null) Nav.get(this).alert(com.strickland.jeepdash.core.ButlerPhrases.coolant(cool, a.kind == com.strickland.jeepdash.core.OverheatGuard.Kind.CLIMBING));   // spoken only in Butler mode
        }
        if (c != null) { note("-- warning: " + c); jeepAlerts.raise(c, dashFront); }

        // release 2: the drive report, the key-on check and the panel gauges (all from readings already taken)
        if (!jeepRec.started()) jeepRec.tune(getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).getString(TUNE_LABEL_PREF, com.strickland.jeepdash.core.TuneCompare.STOCK));
        jeepRec.tick(System.currentTimeMillis(), t, values);
        codeRing.add(com.strickland.jeepdash.core.CodeSnapshots.sample(values, t, System.currentTimeMillis()));     // the last minute, in memory, for a code that sets
        String k = keyOn.sample(values, t);
        if (k != null) note("-- " + k);
        if (keyOn.needsCodes() && codesJob == null) {
            askCodes(new CodesJob(false, (codes, o) -> keyOn.codesRead(codes == null ? null : com.strickland.jeepdash.core.RamCodes.storedCount(codes))));
        }
        if (log != null && codesJob == null && codePlan.want(t, values.get("rpm", t), values.get("speed", t))) {
            note("-- reading stored codes for this drive's code record (stopped)");
            askCodes(new CodesJob(false, (codes, o) -> { }));
        }
        boolean running = com.strickland.jeepdash.core.KeyOnCheck.engineRunning(values.get("rpm", t));
        if (running != engineRunning) {
            engineRunning = running;
            refreshActive();                    // the key-on inputs are read only while the engine is off
        }
        if (jeepDrives == null)
            jeepDrives = com.strickland.jeepdash.core.JeepDriveReport.parseAll(getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).getString(JEEP_DRIVE_REPORTS_PREF, ""));
        watchRelease3(t);
        com.strickland.jeepdash.core.JeepPanels.publish(values, t, gears, jeepDrives, CodeHistoryStore.countSince(this, System.currentTimeMillis() - 30L * 86400000L), keyOn,
                trim, parked, crank);
        DriveTools dt = tools();
        com.strickland.jeepdash.core.JeepPanels.publishRelease4(values, t, dt.power.last(), dt.brake.last(), dt.trail());
    }

    /** The Jeep warning standing now, for the dash's notice line ("" when none). */
    String jeepAlertLine() {
        String o = overheat.line();
        if (!o.isEmpty()) return o;
        String c = charging.line();
        if (!c.isEmpty()) return c;
        String i = idleHealth.line();
        if (!i.isEmpty()) return i;
        com.strickland.jeepdash.core.ParkedDrain pd = parked;
        String pk = pd == null ? "" : pd.line();
        return !pk.isEmpty() ? pk : keyOn.line(now());
    }

    /** Ticker thread: hands carMotion and the gear indicator each new speed reading once, then puts their figures. */
    private void workOutMotion() {
        if (!Motion.carWanted(wanted(), dashShown)) return;
        Long at = values.timeOf("speed");
        if (at != null && at != lastSpeedAt) {
            Double mph = values.get("speed", at);              // corrected (see SpeedCorrection)
            if (mph != null && at.equals(values.timeOf("speed"))) {
                lastSpeedAt = at;
                carMotion.dash(mph, at);
                Long rpmAt = values.timeOf("rpm");
                Double rpm = rpmAt == null ? null : values.get("rpm", rpmAt);
                if (rpm != null && Math.abs(at - rpmAt) <= RPM_WITHIN_MS) {
                    gears.sample(rpm, mph, at);
                    keepGearing();
                }
            }
        }
        long now = now();
        putIf("g_accel", carMotion.gAccel(now), now);
        putIf("zero_sixty", carMotion.zeroSixty(now), now);
        putIf("quarter_mile", carMotion.quarterMile(now), now);
        putIf("quarter_trap", carMotion.quarterTrap(now), now);
        Double fromComputer = Catalog.silverado() ? values.get(com.strickland.jeepdash.core.SilveradoCatalog.GEAR_FROM_COMPUTER, now) : null;
        if (fromComputer != null && fromComputer >= 1 && fromComputer <= 4) values.put("gear", fromComputer, now);   // the computer's own gear (mode 22 199A) wins
        else putIf("gear", gears.gear(now), now);
        Long rpmAt = values.timeOf("rpm"), mphAt = values.timeOf("speed");
        Double slip = rpmAt != null && mphAt != null && Math.abs(rpmAt - mphAt) <= RPM_WITHIN_MS
                ? gears.slip(values.get("rpm", now), values.get("speed", now)) : null;
        if (slip != null) values.put(Gears.SLIP, slip, now);
        else values.remove(Gears.SLIP);                         // under 30 mph, or the readings are not together
    }

    // ---------------- record everything ----------------

    /** What the screen asked for, plus every value of this car while "Record everything" is on. */
    private Set<String> wanted() {
        if (!recordAll) return requested;
        Set<String> all = new LinkedHashSet<>(requested);
        for (Param p : Catalog.all()) all.add(p.id);
        return all;
    }

    /** "Record everything" (kept for the next start): the drive log gets every value, not only those on screen. */
    public boolean recordAll() { return recordAll; }

    public void setRecordAll(boolean on) {
        recordAll = on;
        getSharedPreferences("link", MODE_PRIVATE).edit().putBoolean("record_all", on).apply();
        note("-- record everything " + (on ? "on: every value read for the drive log" : "off"));
        refreshActive();
    }

    /** Saves the learned gearing when it has moved by more than half a percent since it was last saved. */
    private void keepGearing() {
        double top = gears.topRpmPerMph();
        if (savedGearing > 0 && Math.abs(top / savedGearing - 1) < 0.005) return;
        if (savedGearing == 0 && !gears.learned()) return;      // nothing learned yet: do not store the stock guess
        savedGearing = top;
        getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).edit().putFloat(GEARING_KEY, (float) top).apply();
    }

    // ---------------- speed correction ----------------

    private static String correctionKey() { return Catalog.vehicle().key("speed_corr"); }

    /** The Jeep-line things (fast refresh, hot stall watch, Sound hub, timing pulled) exist on the Jeep only. */
    private static boolean jeep() { return Catalog.vehicle() == Vehicle.JEEP; }

    /** This car's speed correction in percent (0 when none). */
    public double speedCorrection() { return speedCorrection; }

    /** GPS against the car's raw speed, collected while the screen's GPS runs, for "Set from GPS". */
    public SpeedCorrection.Gps speedGps() { return speedGps; }

    /**
     * Sets this car's correction, kept for the next start. Every speed reading from now on is corrected as it
     * comes in; the gear indicator's learned rpm per mph is rescaled to match, so it does not go wrong meanwhile.
     */
    public void setSpeedCorrection(double pct) {
        final double old = speedCorrection, now = SpeedCorrection.clamp(pct);
        speedCorrection = now;
        getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).edit().putFloat(correctionKey(), (float) now).apply();
        values.setScale("speed", SpeedCorrection.factor(now));
        if (ticker != null) ticker.execute(() -> {
            if (!gears.learned()) return;
            gears.restore(SpeedCorrection.rescaleTop(gears.topRpmPerMph(), old, now));
            savedGearing = 0;
            keepGearing();
        });
    }

    /** A line from a screen for the link log (which motion sensor the tablet has, for one). */
    public void noteFromScreen(String line) { note(line); }

    // ---------------- volume follows speed (experimental) ----------------

    private static final String VOLUME_PREF = "volume_speed";

    public SpeedVolume.Strength volumeFollowsSpeed() { return volumeStrength; }

    /** Off, low, medium or high; kept for the next start. Turning it off puts the owner's level back. */
    public void setVolumeFollowsSpeed(SpeedVolume.Strength s) {
        getSharedPreferences("link", MODE_PRIVATE).edit().putString(VOLUME_PREF, s.name()).apply();
        volumeStrength = s;
        refreshActive();
    }

    /**
     * Ticker thread, twice a second: while the link is up and the setting is on, sets the media volume
     * SpeedVolume asks for; otherwise gives back the owner's own level once.
     */
    // ---------------- the Sound hub's tablet DSP ----------------

    private final SoundEngine sound = new SoundEngine();

    SoundEngine sound() { return sound; }

    /** A Sound hub setting changed: read what it now needs and re-apply at once. */
    void soundChanged() {
        refreshActive();
        LosslessPlayer p = player;
        if (p != null) p.refilter();
        // opening the effect and setting its bands takes up to half a second: not on the screen's thread
        java.util.concurrent.ScheduledExecutorService t = ticker;
        try {
            if (t != null) { t.execute(() -> sound.tick(this, values, now())); return; }
        } catch (java.util.concurrent.RejectedExecutionException e) { /* the service is closing: do it here */ }
        sound.tick(this, values, now());
    }

    /** Road speed right now in mph, or null without a fresh reading from the dongle. */
    Double liveSpeed() { return values.get("speed", now()); }

    // ---------------- the lossless player ----------------

    private volatile LosslessPlayer player;

    /** The local lossless player; made the first time it is asked for, and it plays on behind every screen. */
    synchronized LosslessPlayer player() {
        if (player == null) player = new LosslessPlayer(this, sound, () -> sound.tick(this, values, now()));
        return player;
    }

    private void followSpeed() {
        SpeedVolume.Strength s = volumeStrength;
        if (s == SpeedVolume.Strength.OFF || status != Status.LIVE || runner == null) {
            releaseVolume();
            return;
        }
        AudioManager am = getSystemService(AudioManager.class);
        if (am == null) return;
        if (volume != null && volumeFor != s) releaseVolume();      // strength changed: start from the owner's level
        if (volume == null) {
            volume = new SpeedVolume(s);
            volumeFor = s;
        }
        long now = now();
        int current = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int want = volume.step(current, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), values.get("speed", now), now);
        if (want != current) setMusicVolume(am, want);
    }

    /** Puts the owner's own level back (link dropped, setting changed or off, service stopping). */
    private void releaseVolume() {
        SpeedVolume v = volume;
        if (v == null) return;
        volume = null;
        AudioManager am = getSystemService(AudioManager.class);
        if (am == null) return;
        int current = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        Integer back = v.release(current);
        if (back != null && back != current) setMusicVolume(am, back);
    }

    private void setMusicVolume(AudioManager am, int step) {
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0);
        } catch (SecurityException e) {
            note("volume not changed: " + e.getMessage());      // Do Not Disturb, for one
        }
    }

    private boolean fuelWanted() {
        return fuel != null && (FuelUse.needsInputs(wanted(), fuel.counting()) || FuelUse.needsInputs(dashShown, false));
    }

    /** Ticker thread: hands the fuel counter the latest readings, and puts its figures with the others. */
    private void countFuel() {
        boolean counting = fuel != null && fuel.counting();
        if (counting != fuelCounting) { fuelCounting = counting; refreshActive(); }     // a level was just entered
        if (!fuelWanted()) return;
        long now = now();
        FuelUse f = fuel;
        f.drive(driveStartedMs);
        if (Catalog.silverado())
            f.silverado(FuelUse.fresh(values, "maf", now), FuelUse.fresh(values, "speed", now), now);
        else if (Catalog.porsche())
            f.porsche(FuelUse.fresh(values, "maf", now), FuelUse.fresh(values, "lambda_r", now),
                    FuelUse.fresh(values, "lambda_l", now), FuelUse.fresh(values, "speed", now), now);
        else
            f.jeepAir(FuelUse.fresh(values, "rpm", now), FuelUse.fresh(values, "map_kpa", now),
                    FuelUse.fresh(values, "iat", now), FuelUse.fresh(values, "throttle", now),
                    FuelUse.fresh(values, "speed", now), now);
        putIf("mpg", f.mpgNow(now), now);
        putIf("mpg_avg", f.driveMpg(), now);
        putIf("fuel_used", f.driveGallons(), now);
        putIf("fuel_gph", f.gph(now), now);
        FuelStore.keep(now);
    }

    private void putIf(String id, Double v, long now) { if (v != null) values.put(id, v, now); }

    // ---------------- the Cayenne's watches and service countdown ----------------

    public com.strickland.jeepdash.core.CayenneWatch cayenne() { return cayenne; }

    /** The oil-change countdown (Cayenne), loaded on first use. */
    public synchronized com.strickland.jeepdash.core.ServiceCountdown oilCountdown() {
        if (oil == null) oil = com.strickland.jeepdash.core.ServiceCountdown.parse(
                getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).getString(OIL_PREF, null));
        return oil;
    }

    public void saveOilCountdown() {
        getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).edit().putString(OIL_PREF, oilCountdown().format()).apply();
    }

    /** Ticker thread: the watches read the latest values; road speed counts miles toward the oil change. */
    private void watchCayenne() {
        if (!Catalog.porsche()) return;
        long now = now();
        cayenne.tick(values, now);
        driveRec.tick(System.currentTimeMillis(), now, values.get("coolant", now), values.get("oil_temp", now), values.get("rpm", now),
                values.get("speed", now), values.get("boost_c", now), values.get("boost_set", now), values.get("trim_1", now),
                values.get("trim_2", now), values.get(com.strickland.jeepdash.core.CayenneWatch.BANK_GAP, now),
                values.get(com.strickland.jeepdash.core.CayenneWatch.CAM_GAP, now));
        com.strickland.jeepdash.core.ServiceCountdown c = oilCountdown();
        Double mph = values.get("speed", now);
        if (mph != null && oilTickAt >= 0 && c.add(mph, (now - oilTickAt) / 1000.0)) saveOilCountdown();
        oilTickAt = now;
        if (MaintStore.get(this).oilLeft() == null) values.put(com.strickland.jeepdash.core.ServiceCountdown.GAUGE, c.milesLeft(), now);   // the Maintenance tracker's oil item wins once the odometer is set
    }

    // ---------------- Home's trip and ten-minute graph ----------------

    private final com.strickland.jeepdash.core.TripMeter trip = new com.strickland.jeepdash.core.TripMeter();
    private final com.strickland.jeepdash.core.HomeSeries rpmSeries = new com.strickland.jeepdash.core.HomeSeries(),
            battSeries = new com.strickland.jeepdash.core.HomeSeries();

    /** Ticker thread, once a second: real rpm and road speed for the Trip card, rpm and battery for the graph. */
    private void feedHome(long t) {
        Double rpm = values.get("rpm", t), mph = values.get("speed", t), volts = values.get("batt_v", t);
        if (volts == null) volts = values.get("dongle_v", t);
        trip.add(rpm, mph, t);
        rpmSeries.add(rpm, t);
        battSeries.add(volts, t);
    }

    public com.strickland.jeepdash.core.TripMeter trip() { return trip; }
    public com.strickland.jeepdash.core.HomeSeries rpmSeries() { return rpmSeries; }
    public com.strickland.jeepdash.core.HomeSeries battSeries() { return battSeries; }

    // ---------------- maintenance odometer (Jeep) ----------------

    private long maintTickAt = -1;

    /** Ticker thread: road speed (already speed-corrected) adds miles to the Maintenance odometer; the Oil due gauge follows. */
    private void watchMaint() {
        if (!jeep() && !Catalog.porsche()) return;
        long now = now();
        MaintStore s = MaintStore.get(this);
        Double mph = values.get("speed", now);
        if (mph != null && maintTickAt >= 0) s.add(mph, (now - maintTickAt) / 1000.0);
        maintTickAt = now;
        Double left = s.oilLeft();
        if (left != null) values.put(com.strickland.jeepdash.core.ServiceCountdown.GAUGE, left, now);
        else if (jeep()) values.remove(com.strickland.jeepdash.core.ServiceCountdown.GAUGE);      // the Cayenne falls back to its own oil countdown (watchCayenne)
    }

    // ---------------- timing pulled (Jeep) ----------------

    /** Ticker thread: while the gauge is on screen or on the dash, works it out; blank at once when it means nothing. */
    private void workOutTiming() {
        if (!jeep() || !(TimingPulled.needsInputs(wanted()) || TimingPulled.needsInputs(dashShown))) return;
        long now = now();
        Double pulled = timing.update(values, now);
        if (pulled != null) values.put(TimingPulled.GAUGE, pulled, now);
        else values.remove(TimingPulled.GAUGE);
    }

    // ---------------- learning alerts ----------------

    /**
     * Ticker thread, once a second: hands the learning alerts this drive and the latest readings, and changes
     * the read list when it needs road speed and coolant (near idle) or the idle values (stopped and warm).
     */
    private void learnNormal(long t) {
        NormalReadings n = normal;
        if (n == null || scanOpen) return;          // a scan leaves the gauges blank: nothing to learn meanwhile
        long wall = System.currentTimeMillis();
        n.drive(driveStartedMs, wall);
        n.update(values, t, wall);
        boolean near = n.nearIdle(t), warm = n.stoppedWarm();
        if (near != learnNearIdle || warm != learnStoppedWarm) {
            learnNearIdle = near;
            learnStoppedWarm = warm;
            refreshActive();
        }
        NormalStore.keep(t);
    }

    // ---------------- check computer matches backup (Jeep, engine off, reads only; see FlashCheck) ----------------

    private volatile boolean flashWanted, flashRunning;
    private volatile com.strickland.jeepdash.core.FlashCheck.Result flashResult;
    private volatile Uri flashUri;

    /** True when the backup check can run: the Jeep, with the dongle linked. */
    public boolean flashCheckAvailable() { return jeep() && runner instanceof PollRunner; }

    /** Asks the link thread to run the check between two live-data reads; false when it cannot run now. */
    public boolean startFlashCheck() {
        if (!flashCheckAvailable() || flashWanted || flashRunning) return false;
        flashResult = null;
        flashUri = null;
        flashWanted = true;
        return true;
    }

    public boolean flashCheckRunning() { return flashWanted || flashRunning; }

    public com.strickland.jeepdash.core.FlashCheck.Result flashCheckResult() { return flashResult; }

    private volatile long flashAtMs;

    /** When the last backup check finished (wall clock), 0 when none has run since the app started. */
    public long flashCheckAtMs() { return flashAtMs; }

    // ---------------- what the Jeep Center's System tab shows ----------------

    private volatile String dongleName;
    private volatile double tripMaxCoolantF = Double.NaN;
    private volatile int stallCount, glitchCount;

    /** Reads that got no answer in the last windowMs; null when the Jeep line is not the one running. */
    public Integer missedSince(long windowMs) {
        Poller r = runner;
        return r instanceof PollRunner ? ((PollRunner) r).missedSince(windowMs) : null;
    }

    /** "SCI 7812 slow / fast 62500 off", "generic OBD2 (blocks)" and so on: which line the reads go over. */
    public String lineText() {
        Poller r = runner;
        if (!(r instanceof PollRunner)) return Catalog.porsche() ? "KWP (Cayenne)" : Catalog.silverado() ? "J1850 VPW (Silverado)" : "--";
        PollRunner p = (PollRunner) r;
        if (p.onGenericLine()) return "generic OBD2 (ISO), SCI visits";
        return "SCI 7812 / fast 62500 " + (p.fastRefresh() == PollRunner.Fast.ON ? "on" : p.fastRefresh() == PollRunner.Fast.BACKED_OFF ? "backed off" : "off");
    }

    /** The dongle's Bluetooth name as the tablet knows it (no address), null before it has been found. */
    public String dongleName() { return dongleName; }

    /** Highest coolant since this drive's log opened (Fahrenheit), NaN before a reading. */
    public double tripMaxCoolantF() { return tripMaxCoolantF; }

    /** Stalls caught since the app started (key-offs are not counted), and read glitches (dongle resets) seen. */
    public int stallsCaught() { return stallCount; }

    public int glitches() { return glitchCount; }

    /** Writes a line into the app's diagnostics log and the link trace (the Jeep Center's own actions are logged this way). */
    public void logCenter(String line) {
        Diag.info("CENTER", line);
        note("-- center: " + line);
    }

    public Uri flashCheckUri() { return flashUri; }

    /** The cable link's engine tools: the code read (engine codes only), Lab reads and the value scan, all read only, on the cable thread. */
    private final CableLink.Tools cableTools = new CableLink.Tools() {
        @Override public boolean step(com.strickland.jeepdash.core.CableEngine e) throws IOException {
            CodesJob job = codesJob;
            if (job != null) {
                codesJob = null;
                if (job.clear) { answerCodes(job, null, SciCodes.Outcome.NOT_ANSWERING); return true; }      // clearing stays off on the cable
                List<Integer> codes = e.readCodes();
                codePlan.done(now(), codes != null);
                CodeHistoryStore.record(LinkService.this, codes);
                String m = MisfireCodes.first(codes, Catalog.vehicle());
                if (m != null && misfire != null) misfire.trigger(now(), m);
                answerCodes(job, codes, null);
                return true;
            }
            ValueScan sc = scan;
            if (scanOpen && sc != null) {
                int id = sc.next();
                if (id < 0) { endScan(sc); return true; }
                if (sc.done() == 0) note("-- value scan (cable): every live-data id from 01, " + sc.total() + " reads");
                sc.record(id, e.groupAsDongleFrame(id), false);
                setStatus(Status.LIVE, "Scanning all values: " + sc.progress());
                return true;
            }
            LabSource src = lab.next(now(), true);
            if (src == null) return false;
            lab.record(src, src.kind == LabSource.Kind.GROUP ? e.groupAsDongleFrame(src.addr) : null, now());
            return true;
        }

        @Override public void lost() {
            ValueScan sc = scan;
            if (scanOpen && sc != null) endScan(sc);              // keep what was read
            CodesJob waiting = codesJob;
            if (waiting != null) { codesJob = null; answerCodes(waiting, null, waiting.clear ? SciCodes.Outcome.NOT_ANSWERING : null); }
        }
    };

    /** Link thread: the backup check, in place of a live-data read; false when none is wanted. */
    private boolean flashStep(Poller r) throws IOException {
        if (!flashWanted || !(r instanceof PollRunner)) return false;
        flashWanted = false;
        flashRunning = true;
        setStatus(Status.LIVE, "Checking the computer against the backup");
        try {
            com.strickland.jeepdash.core.FlashCheck.Result res = ((PollRunner) r).checkFlash();
            flashResult = res;
            flashAtMs = System.currentTimeMillis();
            Diag.info("CENTER", "backup check: " + res.summary());
            note("-- backup check: " + res.summary());
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date());
            flashUri = DriveLogStore.saveText(this, com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(), "backup-check-" + stamp + ".txt"), res.report());
            if (flashUri != null) DriveShare.kick(this);
        } finally {
            flashRunning = false;
            activeDirty = true;                     // live data sets its read list up again
        }
        return true;
    }

    // ---------------- Jeep Center Lab tab (Jeep, reads only; see LabQueue, Protocols.allowedLab) ----------------

    private final LabQueue lab = new LabQueue();

    /** What the Lab tab wants read; the screen sets it and renews its lease while it is showing. */
    public LabQueue lab() { return lab; }

    /** True when Lab reads can run: the Jeep, with the dongle linked. */
    public boolean labAvailable() { return (jeep() && runner instanceof PollRunner && !ramComputer()) || (Catalog.porsche() && (runner instanceof KwpRunner || cableEngineLive())); }

    /** The link trace as text (what the Lab's trace viewer shows). */
    public String traceText() { return trace.snapshot(); }

    /** Starts a one-pass F4 sweep (ids 01 to ef) as a Lab snapshot; false when it cannot run now. Read it with {@link #scan()} when {@link #scanRunning()} is false. */
    public boolean startLabSweep() {
        if (!labAvailable() || scanOpen) return false;
        scanUri = null;
        scanName = null;
        scanCsv = null;
        scan = ValueScan.singlePass();
        scanOpen = true;
        return true;
    }

    /** Link thread: one Lab read between two live-data reads when one is due (1 to 2 a second at most); false when none. */
    private boolean labStep(Poller r) throws IOException {
        if (r instanceof KwpRunner) {                      // the Cayenne: measured-value groups, read one by one between live-data reads
            LabSource src = lab.next(now(), true);
            if (src == null) return false;
            lab.record(src, ((KwpRunner) r).labRead(src), now());
            return true;
        }
        if (!(r instanceof PollRunner)) return false;
        PollRunner p = (PollRunner) r;
        LabSource src = lab.next(now(), !p.onGenericLine());
        if (src == null) return false;
        byte[] reply = p.labRead(src);
        lab.record(src, reply, now());
        return true;
    }

    // ---------------- trans sniff drive (Jeep, reads only; see TransSniff, the same frames as the Lab) ----------------

    private final com.strickland.jeepdash.core.TransSniff sniff = new com.strickland.jeepdash.core.TransSniff();

    public com.strickland.jeepdash.core.TransSniff sniff() { return sniff; }

    /** The sniff drives in order (wide, then sections of 12, 6 and 3), kept in pref {@code lab}. */
    public synchronized com.strickland.jeepdash.core.SniffCampaign sniffCampaign() {
        return com.strickland.jeepdash.core.SniffCampaign.load(getSharedPreferences("lab", MODE_PRIVATE).getString("sniff_campaign", null));
    }

    /** Forgets the sniff drives so far: the wide drive is next again. */
    public synchronized void resetSniffCampaign() {
        getSharedPreferences("lab", MODE_PRIVATE).edit().remove("sniff_campaign").apply();
        logCenter("Sniff drives reset");
    }

    /** Ends a recording whose time is up (5 minutes of key off, 90 minutes), also when the link thread is not running to notice. */
    public void sniffCheck() {
        String due = sniff.due(now());
        if (due != null) stopSniff(due);
    }

    /** Starts a sniff recording with this plan; it carries on behind every screen until {@link #stopSniff}, 90 minutes, or 5 minutes of key off. */
    public boolean startSniff(com.strickland.jeepdash.core.TransSniff.Plan plan) {
        sniffCheck();
        if (plan == null || !labAvailable() || sniff.running()) return false;
        sniff.start(now(), System.currentTimeMillis(), gears.learned() ? gears.topRpmPerMph() : 0, plan);
        refreshActive();
        logCenter("Sniff started: " + plan.title + ", " + plan.sources().size() + " values");
        return true;
    }

    /** One tap (Home's Sniff button, the Lab's Record next): stops and saves a recording under way, else starts the next drive of the campaign. What to tell the owner. */
    public String sniffToggle() {
        sniffCheck();
        if (sniff.running()) {
            stopSniff(null);
            return "Sniff saved. " + sniffOutcome;
        }
        com.strickland.jeepdash.core.SniffCampaign c = sniffCampaign();
        com.strickland.jeepdash.core.TransSniff.Plan plan = c.next();
        if (plan == null) return c.nextLine();
        if (!startSniff(plan)) return "Sniff needs the Jeep's dongle linked";
        return String.format(java.util.Locale.US, "Sniff recording: %s, %d values. It stops by itself after key off.", plan.title, plan.sources().size());
    }

    private volatile String sniffOutcome = "";

    /** Ends the recording, saves the CSV and the report to Downloads/JeepDash and moves the campaign on; the report text, or null when none was running. */
    public synchronized String stopSniff(String why) {
        if (!sniff.running()) return null;
        sniff.stop(now(), why);
        refreshActive();
        com.strickland.jeepdash.core.Vehicle v = Catalog.vehicle();
        com.strickland.jeepdash.core.TransSniff.Plan plan = sniff.plan();
        String csv = sniff.csv(v);
        com.strickland.jeepdash.core.TransSniffReport rep = com.strickland.jeepdash.core.TransSniffReport.analyze(csv);
        com.strickland.jeepdash.core.SniffCampaign c = sniffCampaign();
        sniffOutcome = c.apply(plan, rep);
        android.content.SharedPreferences lab = getSharedPreferences("lab", MODE_PRIVATE);
        if (!sniffOutcome.isEmpty()) lab.edit().putString("sniff_campaign", c.save()).apply();
        java.util.TimeZone tz = java.util.TimeZone.getDefault();
        String name = com.strickland.jeepdash.core.TransSniff.fileName(v, plan.tag, sniff.startWall(), tz, "csv");
        String report = com.strickland.jeepdash.core.LogNames.commentLine(v) + name + "\n" + sniff.status(now()) + "\n"
                + (sniffOutcome.isEmpty() ? "" : sniffOutcome + "\n") + "\n" + rep.text(plan.title + " sniff report")
                + (sniffOutcome.isEmpty() ? "" : "\n" + c.summary());
        if (sniff.size() > 0) {
            DriveLogStore.saveText(this, name, csv, "text/comma-separated-values");
            DriveLogStore.saveText(this, com.strickland.jeepdash.core.TransSniff.fileName(v, plan.tag, sniff.startWall(), tz, "txt"), report);
            DriveShare.kick(this);
        }
        lab.edit().putString("sniff_report", report).apply();
        logCenter("Sniff ended (" + (why == null ? "Stop" : why) + "): " + plan.title + ", " + sniff.size() + " answers. " + sniffOutcome);
        return report;
    }

    /** Link thread: one sniff read between two live-data reads when one is due (about two a second); false when none. */
    private boolean sniffStep(Poller r) throws IOException {
        if (!sniff.running() || !(r instanceof PollRunner)) return false;
        long t = now();
        String due = sniff.due(t);
        if (due != null) { stopSniff(due); return false; }
        PollRunner p = (PollRunner) r;
        LabSource src = sniff.next(t, !p.onGenericLine());
        if (src == null) return false;
        byte[] reply = p.labRead(src);
        t = now();
        sniff.record(src, com.strickland.jeepdash.core.LabDecode.data(src, reply), t, values.get("rpm", t), values.get("speed", t),
                values.get("throttle", t), values.get("map_kpa", t), values.get("coolant", t));
        return true;
    }

    // ---------------- cross-check data (Cayenne) ----------------

    /** True when the cross-check can run: the Cayenne, with the dongle linked. */
    public boolean crossAvailable() { return runner instanceof KwpRunner; }

    /** Starts the guided cross-check recording; false when it cannot run now. */
    public boolean startCross() { return startCross(false); }

    /** idleOnly: no blips and no holds (the engine cannot be revved); two idle looks instead. */
    public boolean startCross(boolean idleOnly) {
        if (!crossAvailable() || scanOpen) return false;
        crossUri = null;
        crossName = null;
        crossCsv = null;
        cross = new CrossCheck(idleOnly);
        crossOpen = true;
        scanOpen = true;
        return true;
    }

    public void cancelCross() {
        CrossCheck c = cross;
        if (c != null) c.cancel();
    }

    public CrossCheck cross() { return cross; }

    /** The owner cannot do this step: skip it (noted in the file). */
    public boolean crossSkip(String why) {
        CrossCheck c = cross;
        return crossOpen && c != null && c.skip(System.currentTimeMillis(), why);
    }

    /** A note stamped into the run ("could not hold the rpm"). */
    public void crossNote(String text) {
        CrossCheck c = cross;
        if (crossOpen && c != null) c.note(System.currentTimeMillis(), text);
    }

    /**
     * "Debug test": saves everything needed to diagnose the link in one text file (the link log with the Bluetooth snapshot,
     * every connect try and the last frames, the status, the live values, the cross-check state) and, when the dongle is
     * linked and nothing else is running, starts the read-only value scan too. Returns the file's name, or null if it could not be saved.
     */
    public String saveCrossDebug(String why) {
        CrossCheck c = cross;
        StringBuilder sb = new StringBuilder("Cayenne cross-check debug (" + why + ")\n");
        sb.append("Linked for reads: ").append(crossAvailable()).append(", status ").append(status).append(' ').append(detail).append('\n');
        if (c != null) sb.append("Cross-check: ").append(c.progress(System.currentTimeMillis())).append(", ").append(c.reads()).append(" reads, ").append(c.responders()).append(" groups answered\n");
        try {
            long now = System.currentTimeMillis();
            sb.append("Live values now:");
            for (com.strickland.jeepdash.core.Param p : com.strickland.jeepdash.core.PorscheCatalog.all()) {
                Double v = values.get(p.id, now);
                sb.append(' ').append(p.id).append('=').append(v == null ? "-" : String.format(java.util.Locale.US, "%.2f", v));
            }
            sb.append('\n');
        } catch (RuntimeException ignored) {
            // the values line is a bonus
        }
        sb.append("\n").append(linkLog());
        String name = com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(), "cross-debug-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".txt");
        Uri uri = DriveLogStore.saveText(this, name, sb.toString(), "text/plain");
        if (uri != null) DriveShare.kick(this);
        return uri == null ? null : name;
    }

    public boolean crossRunning() { return crossOpen; }

    public Uri crossUri() { return crossUri; }

    public String crossName() { return crossName; }

    public String crossCsv() { return crossCsv; }

    /** Link thread: one read of the cross-check under way, in place of a live-data read; false when there is none. */
    private boolean crossStep(Poller r) throws IOException {
        CrossCheck c = cross;
        if (!crossOpen || c == null) return false;
        long now = System.currentTimeMillis();
        int g = c.next(now);
        if (g < 0 || !(r instanceof KwpRunner)) {
            endCross(c);
            return true;
        }
        if (c.reads() == 0) note("-- cross-check: sweep of groups 01-ff, then the answering groups, " + CrossCheck.totalSeconds() + " s of steps");
        byte[] a = ((KwpRunner) r).scanRead(g);
        c.record(g, a, System.currentTimeMillis());
        setStatus(Status.LIVE, "Cross-check: " + c.stepName(System.currentTimeMillis()));
        return true;
    }

    private void endCross(CrossCheck c) {
        if (!crossOpen) return;
        c.cancel();                                 // does nothing to a finished run
        String csv = c.csv(com.strickland.jeepdash.core.ValueScan.knownAsCayenne(), Catalog.vehicle());
        String name = com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(), "cross-check-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".csv");
        Uri uri = DriveLogStore.saveText(this, name, csv, "text/comma-separated-values");
        if (uri != null) DriveShare.kick(this);     // goes to the Drive folder by itself when one is set up (retried when a network returns)
        note("-- cross-check ended: " + c.progress(System.currentTimeMillis()) + (uri == null ? "; could not save the file" : "; saved as " + name));
        saveCrossDebug(c.stoppedSilent() || c.reads() == 0 || c.responders() == 0 ? "run had trouble" : "run ended");
        crossCsv = csv;
        crossName = name;
        crossUri = uri;
        crossOpen = false;
        scanOpen = false;
        activeDirty = true;
    }

    // ---------------- scan all values (Jeep) ----------------

    /** True when the value scan can run: the Jeep, with the dongle linked. */
    public boolean scanAvailable() { return (runner instanceof PollRunner && !ramComputer()) || runner instanceof KwpRunner || (Catalog.porsche() && cableEngineLive()); }

    /** Starts a value scan between two live-data reads; false when it cannot run now. */
    public boolean startScan() {
        if (!scanAvailable() || scanOpen) return false;
        scanUri = null;
        scanName = null;
        scanCsv = null;
        scan = (runner instanceof KwpRunner || (Catalog.porsche() && cableEngineLive())) ? ValueScan.cayenne() : new ValueScan();
        scanOpen = true;
        return true;
    }

    /** Stops the scan under way; what was read is still saved. */
    public void cancelScan() {
        ValueScan s = scan;
        if (s != null) s.cancel();
    }

    /** The scan under way or the last one (null before the first). */
    public ValueScan scan() { return scan; }

    /** True while a scan is under way (live data waits). */
    public boolean scanRunning() { return scanOpen; }

    /** Where the last scan was saved, its file name and its text (for sharing); null until it has ended. */
    public Uri scanUri() { return scanUri; }

    public String scanName() { return scanName; }

    public String scanCsv() { return scanCsv; }

    /**
     * Link thread: one read of the scan under way, in place of a live-data read; false when there is none.
     * Live data picks up again where it left off once the scan has ended.
     */
    private boolean scanStep(Poller r) throws IOException {
        ValueScan s = scan;
        if (!scanOpen || s == null) return false;
        int id = s.next();
        if (id < 0 || !(r instanceof PollRunner || r instanceof KwpRunner)) {
            endScan(s);
            return true;
        }
        if (s.done() == 0) note("-- value scan: every live-data id from 01 (00 is skipped), " + s.total() + " reads");
        if (r instanceof KwpRunner) {
            byte[] a = ((KwpRunner) r).scanRead(id);
            s.record(id, a, false);
        } else {
            PollRunner.ScanAnswer a = ((PollRunner) r).scanReadRetrying(id);
            s.record(id, a.data, a.retried);
        }
        setStatus(Status.LIVE, "Scanning all values: " + s.progress());
        return true;
    }

    /** The scan has ended (finished, cancelled, or the link went): saves the CSV and lets live data go on. */
    private void endScan(ValueScan s) {
        if (!scanOpen) return;
        s.cancel();                                 // does nothing to a finished scan
        String csv = s.csv(Catalog.porsche() ? ValueScan.knownAsCayenne() : ValueScan.knownAs(Catalog.all()), Catalog.vehicle());
        String name = com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(), "value-scan-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".csv");
        Uri uri = DriveLogStore.saveText(this, name, csv, "text/comma-separated-values");
        if (uri != null && Catalog.porsche()) DriveShare.kick(this);      // the Cayenne's scan goes to the Drive folder by itself
        note("-- value scan ended: " + s.progress() + (uri == null ? "; could not save the file" : "; saved as " + name));
        scanCsv = csv;
        scanName = name;
        scanUri = uri;
        scanOpen = false;
        activeDirty = true;
    }

    public int readsPerSecond() { return readsPerSec; }

    /** True while a drive log is being written (the Silverado strip's REC). */
    public boolean recording() { return log != null; }

    public LiveValues values() { return values; }

    /** The Durametric cable link, or null when it is off. */
    CableLink cableLink() { return cableLink; }

    /** Switches the cable link on or off (Cayenne only); the dongle side is untouched. */
    synchronized void setCableLink(boolean on) {
        CableLink.setEnabled(this, on);
        if (on && Catalog.porsche()) {
            if (cableLink == null) { cableLink = new CableLink(this, values, this::dongleLive); cableLink.setTools(cableTools); }
            cableLink.setActive(active);
            cableLink.start();
        } else if (cableLink != null) {
            cableLink.stop();
            cableLink = null;
        }
    }

    // ---------------- position: drive logs, the Map tab and the map gauge ----------------

    private GpsFeed posFeed;
    private final java.util.Set<String> posOwners = new java.util.HashSet<>();
    private volatile com.strickland.jeepdash.core.TrailLog wayBack = new com.strickland.jeepdash.core.TrailLog();

    /** The current drive's GPS path (new at each drive log start), for the Map's way back line. */
    public com.strickland.jeepdash.core.TrailLog wayBack() { return wayBack; }

    /**
     * Keeps the tablet's GPS running for the position values (gps_lat, gps_lon, gps_alt_m, gps_bearing) while any owner
     * ("log", "map", "gauge") wants it. False when there is no location permission or no GPS (the values then stay blank).
     */
    public synchronized boolean wantPosition(String owner, boolean on) {
        if (on) posOwners.add(owner);
        else posOwners.remove(owner);
        if (posOwners.isEmpty()) {
            if (posFeed != null) posFeed.stop();
            posFeed = null;
            return false;
        }
        if (posFeed == null) {
            GpsFeed f = new GpsFeed();
            if (!f.start(this, values, l -> wayBack.fix(l.getTime() > 0 ? l.getTime() : System.currentTimeMillis(), l.getLatitude(), l.getLongitude(),
                    l.hasAltitude() ? l.getAltitude() : Double.NaN, l.hasAccuracy() ? l.getAccuracy() : Double.NaN,
                    l.hasSpeed() ? l.getSpeed() : Double.NaN, Double.NaN, Double.NaN))) return false;
            posFeed = f;
        }
        // only keeping warm: a fix every 5 s holds the lock at a fraction of the battery
        posFeed.setInterval(posOwners.size() == 1 && posOwners.contains(WARM) ? 5000 : 1000);
        return true;
    }

    private static final String WARM = "warm";
    private android.net.ConnectivityManager.NetworkCallback assistWatch;

    /**
     * Keeps the GPS running while the dash app runs, so the Map opens already locked. Android only delivers fixes while
     * the app is on screen, so this costs nothing in the background. Main thread.
     */
    private void warmGps() {
        if (!posOwners.contains(WARM) && GpsFeed.usable(this)) wantPosition(WARM, true);
    }

    public Status status() { return status; }

    public String statusDetail() { return detail; }

    /** True when the experimental fast refresh exists for this vehicle (the Jeep line for now). */
    public boolean fastRefreshAvailable() { return jeep(); }

    /** OFF, ON, or BACKED_OFF when it was dropped again because readings went missing. */
    public PollRunner.Fast fastRefresh() {
        Poller r = runner;
        if (r instanceof PollRunner) return ((PollRunner) r).fastRefresh();
        if (!jeep()) return PollRunner.Fast.OFF;       // the Jeep line only
        return getSharedPreferences("link", MODE_PRIVATE).getBoolean("fast", false) ? PollRunner.Fast.ON : PollRunner.Fast.OFF;
    }

    // ---------------- which engine computer is in the Jeep (see EngineComputer) ----------------

    static final String P_COMPUTER = "engine_computer", P_COMPUTER_LAST = "engine_computer_last";
    private String computerSaid = "";

    /** Settings: AUTO, ZJ or RAM; used at once. */
    public void setEngineComputer(String choice) {
        android.content.SharedPreferences p = getSharedPreferences("link", MODE_PRIVATE);
        p.edit().putString(P_COMPUTER, choice).apply();
        Poller r = runner;
        if (r instanceof PollRunner) {
            EngineComputer last = EngineComputer.of(p.getString(P_COMPUTER_LAST, "ZJ"));
            new Thread(() -> ((PollRunner) r).setComputer(EngineComputer.Choice.of(choice), last), "engine-computer").start();   // it waits for a read to finish
        }
    }

    /** " · Ram 5.9 computer 56040273AG, found by its part number" for the status line; empty until it is told. */
    public String engineComputerText() {
        Poller r = runner;
        if (!(r instanceof PollRunner) || ((PollRunner) r).computerHow().isEmpty()) return "";
        EngineComputer c = EngineComputer.current();
        return " · " + c.name + " computer " + c.part + ", " + ((PollRunner) r).computerHow();
    }

    /** Link thread: notes a newly told computer and keeps it for a time its part number cannot be read. */
    private void rememberComputer(Poller r) {
        if (!(r instanceof PollRunner) || ((PollRunner) r).computerHow().isEmpty()) return;
        String said = engineComputerText();
        if (said.equals(computerSaid)) return;
        computerSaid = said;
        getSharedPreferences("link", MODE_PRIVATE).edit().putString(P_COMPUTER_LAST, EngineComputer.current().name()).apply();
        Diag.info("LINK", "engine computer" + said);
    }

    /** True when the Ram computer is in: the scans, Lab and tests are the 5.9's and stay off. */
    private boolean ramComputer() { return runner instanceof PollRunner && EngineComputer.ram(); }

    /** Turns the fast refresh on or off, now and for the next time the app starts. */
    public void setFastRefresh(boolean on) {
        getSharedPreferences("link", MODE_PRIVATE).edit().putBoolean("fast", on).apply();
        Poller r = runner;
        if (r instanceof PollRunner) ((PollRunner) r).setFastRefresh(on);
    }

    // ---------------- engine tests (diagnosis only, Jeep) ----------------

    /** Seconds between cylinders in "all 8 in a row", so the idle settles. */
    static final long TEST_GAP_MS = 20000;

    private final java.util.ArrayDeque<ActuatorTests.Test> testQueue = new java.util.ArrayDeque<>();
    private volatile boolean testPark, testStop;
    private volatile long testNextAt;
    private volatile com.strickland.jeepdash.core.ActuatorRun testRun;           // the one under way or the last one
    private final java.util.Map<String, com.strickland.jeepdash.core.ActuatorRun> testResults = new java.util.concurrent.ConcurrentHashMap<>();

    /** True when engine tests can run: the Jeep, with the dongle linked. */
    public boolean testsAvailable() { return runner instanceof PollRunner; }

    /**
     * Queues tests to run one after another on the link thread (live data pauses while each runs). Nothing is
     * sent unless the dash's checks pass; see ActuatorTests. False when tests cannot run now or some are queued.
     */
    public synchronized boolean startTests(java.util.List<ActuatorTests.Test> tests, boolean parkConfirmed) {
        if (!testsAvailable() || !testQueue.isEmpty() || testRunning() || toolBusy()) return false;
        lastWasTool = false;
        testPark = parkConfirmed;
        testStop = false;
        testNextAt = 0;
        testQueue.addAll(tests);
        return true;
    }

    /** Stops the test under way and drops any still queued; the output is always handed back. */
    public synchronized void stopTests() {
        testStop = true;
        testQueue.clear();
        toolStop = true;                // an engine tool too: leaving the screen gives everything back
        toolReq = null;
    }

    /** True while a test is running or more are queued. */
    public boolean testsBusy() { return testRunning() || !testQueue.isEmpty(); }

    private volatile boolean testActive;              // runTest is under way on the link thread

    private boolean testRunning() { return testActive; }

    /** The test under way or the last one; null before the first. */
    public com.strickland.jeepdash.core.ActuatorRun testRun() { return testRun; }

    /** The latest finished run of each test, by test id. */
    public java.util.Map<String, com.strickland.jeepdash.core.ActuatorRun> testResults() { return testResults; }

    /** Millis until the next queued test starts; 0 when none is waiting. */
    public long testWaitMs() { return testQueue.isEmpty() ? 0 : Math.max(0, testNextAt - now()); }

    /** Link thread: runs the next queued test when its turn has come; false when there is none to run now. */
    private boolean testStep(Poller r) throws IOException {
        ActuatorTests.Test t;
        synchronized (this) {
            if (testQueue.isEmpty() || now() < testNextAt || !(r instanceof PollRunner)) return false;
            t = testQueue.poll();
            testActive = true;
        }
        setStatus(Status.LIVE, "Engine test: " + t.name);
        com.strickland.jeepdash.core.ActuatorRun run;
        try {
            run = ((PollRunner) r).runTest(t, testPark, () -> testStop, (x, sample) -> testRun = x);
        } finally {
            activeDirty = true;                     // live data sets its read list up again
            testActive = false;
        }
        testRun = run;
        if (run.wasStarted()) testResults.put(t.id, run);
        saveTestRun(run);
        synchronized (this) {
            if (!run.wasStarted() || testStop) testQueue.clear();   // a check failed or Stop: the rest waits for the owner
            testNextAt = now() + TEST_GAP_MS;
        }
        return true;
    }

    // ---------------- engine tools (release 5: writes, behind the backup gate; see core EngineTools) ----------------

    private volatile com.strickland.jeepdash.core.EngineTools.Request toolReq;      // confirmed, waiting for the link thread
    private volatile boolean toolPark, toolStop, toolActive, lastWasTool;
    private volatile com.strickland.jeepdash.core.ToolRun toolRun;

    /** True while the backup check has passed in this key cycle (the tools' lock is open). */
    public boolean toolsUnlocked() {
        Poller r = runner;
        return r instanceof PollRunner && ((PollRunner) r).toolGate().open();
    }

    /** One line for the screen: when the backup check passed, or why the tools are locked. */
    public String toolsGateText() {
        Poller r = runner;
        return r instanceof PollRunner ? ((PollRunner) r).toolGate().text() : "The dongle is not connected to the Jeep yet.";
    }

    /**
     * Queues one confirmed tool for the link thread (live data pauses while it runs). False unless the request carries its
     * confirmation, the lock is open and nothing else is running; the runner checks all of it again before sending.
     */
    public synchronized boolean startTool(com.strickland.jeepdash.core.EngineTools.Request req, boolean parkConfirmed) {
        if (req == null || !req.confirmed() || !testsAvailable() || !toolsUnlocked() || toolReq != null || toolActive || testsBusy()) return false;
        toolPark = parkConfirmed;
        toolStop = false;
        lastWasTool = true;
        toolReq = req;
        return true;
    }

    public boolean toolBusy() { return toolReq != null || toolActive; }

    public com.strickland.jeepdash.core.ToolRun toolRun() { return toolRun; }

    /** True when the last thing started on the Engine tests screen was a tool (not a diagnostic test). */
    public boolean lastWasTool() { return lastWasTool; }

    /** Link thread: runs a waiting tool; false when none is waiting. */
    private boolean toolStep(Poller r) throws IOException {
        com.strickland.jeepdash.core.EngineTools.Request req;
        synchronized (this) {
            req = toolReq;
            if (req == null || !(r instanceof PollRunner)) return false;
            toolReq = null;
            toolActive = true;
        }
        final String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date());
        setStatus(Status.LIVE, "Engine tool: " + req.tool.name);
        com.strickland.jeepdash.core.ToolRun run;
        try {
            run = ((PollRunner) r).runTool(req, toolPark, () -> toolStop, (x, sample) -> toolRun = x, before -> saveToolBefore(before, stamp));
        } catch (IOException e) {
            com.strickland.jeepdash.core.ToolRun partial = toolRun;
            if (partial != null && partial.request == req && !partial.finished()) saveToolLog(partial.end("The link was lost."), stamp);
            throw e;
        } finally {
            activeDirty = true;                     // live data sets its read list up again
            toolActive = false;
        }
        toolRun = run;
        saveToolLog(run, stamp);
        return true;
    }

    /** Before a reset is sent: keeps the current values and the trim-cell map in Downloads/JeepDash. False stops the reset. */
    private boolean saveToolBefore(com.strickland.jeepdash.core.ToolRun before, String stamp) {
        release3();
        before.comment("trim_map (the dash's learned-trim cells before) " + trim.serialize());
        Uri u = DriveLogStore.saveText(this, com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(),
                "engine-tool-" + stamp + "-" + before.request.tool.id + "-before.csv"), before.csv(Catalog.vehicle()), "text/comma-separated-values");
        note("-- engine tool: before-values " + (u != null ? "saved" : "NOT saved"));
        return u != null;
    }

    /** Every send, reply and reading of the run, as "Jeep engine-tool-<date>-<tool>.csv" (the trace has the same exchanges). */
    private void saveToolLog(com.strickland.jeepdash.core.ToolRun run, String stamp) {
        Uri u = DriveLogStore.saveText(this, com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(),
                "engine-tool-" + stamp + "-" + run.request.tool.id + ".csv"), run.csv(Catalog.vehicle()), "text/comma-separated-values");
        if (u != null) DriveShare.kick(this);
        note("-- engine tool: " + run.summary());
    }

    /** Saves the run, with every reading, as engine-test-YYYYMMDD-HHMMSS-<test>.csv in the logs folder. */
    private void saveTestRun(com.strickland.jeepdash.core.ActuatorRun run) {
        StringBuilder sb = new StringBuilder();
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date());
        sb.append("# ").append(run.summary()).append('\n');
        sb.append("# vehicle=").append(Catalog.vehicle().logTag()).append('\n');
        sb.append("test,vehicle,phase,ms,rpm,coolant_f,mph,map_kpa,stft\n");
        for (com.strickland.jeepdash.core.ActuatorRun.Sample x : run.samples()) {
            sb.append(run.test.id).append(',').append(Catalog.vehicle().logTag()).append(',').append(x.phase).append(',').append(x.ms).append(',')
                    .append(n(x.rpm)).append(',').append(n(x.coolantF)).append(',').append(n(x.mph)).append(',')
                    .append(n(x.mapKpa)).append(',').append(n(x.stft)).append('\n');
        }
        DriveLogStore.saveText(this, com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(), "engine-test-" + stamp + "-" + run.test.id + ".csv"), sb.toString(), "text/comma-separated-values");
        note("-- engine test: " + run.summary());
    }

    private static String n(Double v) { return v == null ? "" : String.format(java.util.Locale.US, "%.2f", v); }

    // ---------------- hot stall watch (reads only) ----------------

    private volatile boolean stallOn;
    private final com.strickland.jeepdash.core.StallWatch stallWatch = new com.strickland.jeepdash.core.StallWatch();

    public boolean stallWatchAvailable() { return jeep(); }
    public boolean stallWatchOn() { return stallOn; }

    /** Hot stall watch on or off. On: only its values are read, with the fast refresh, until it is turned off. */
    public void setStallWatch(boolean on) {
        if (on == stallOn || !jeep()) return;
        stallOn = on;
        getSharedPreferences("link", MODE_PRIVATE).edit().putBoolean("stall_watch", on).apply();
        Poller r = runner;
        if (r instanceof PollRunner) ((PollRunner) r).setFastRefresh(on || getSharedPreferences("link", MODE_PRIVATE).getBoolean("fast", false));
        refreshActive();
    }

    /** One line for the menu and its dialog: waiting for warm, armed, or what the last event looked like. */
    public String stallWatchStatus() {
        com.strickland.jeepdash.core.StallWatch.Event e = stallWatch.last();
        String now = stallWatch.armed() ? "armed, watching" : "waiting for the engine to warm up (170F)";
        if (e == null) return now;
        return now + "\nLast: " + e.cause.label + " (" + e.trigger + ")" + (e.detail.isEmpty() ? "" : " - " + e.detail)
                + "\n" + e.cause.why;
    }

    /** True when stored codes can be read on this vehicle (both cars now). */
    public boolean codesAvailable() { return true; }

    /** Reads the stored codes between two live-data reads. The answer comes on the main thread. */
    public void readCodes(CodesListener l) { askCodes(new CodesJob(false, l)); }

    /** What the last read of the codes could not get, or empty (see PollRunner.codesNote). */
    public String codesNote() {
        Object r = runner;
        return jeep() && r instanceof PollRunner ? ((PollRunner) r).codesNote() : "";
    }

    /** False on the Ram computer: its codes can be read, clearing them stays off. */
    public boolean codesClearable() { return !(jeep() && ramComputer()); }

    /** Clears the stored codes (the one thing the dash ever changes in the engine computer), then reads them back. */
    public void clearCodes(CodesListener l) { askCodes(new CodesJob(true, l)); }

    private void askCodes(CodesJob job) {
        // no link, or the Cayenne asked to clear (its codes can be read; clearing them stays off until the owner says go)
        boolean kwpRead = (runner instanceof KwpRunner || (Catalog.porsche() && cableEngineLive())) && !job.clear;
        if (!(runner instanceof PollRunner || runner instanceof com.strickland.jeepdash.core.SilveradoRunner || kwpRead)) {
            answerCodes(job, null, job.clear ? SciCodes.Outcome.NOT_ANSWERING : null);
            return;
        }
        codesJob = job;
    }

    private void answerCodes(CodesJob job, List<Integer> codes, SciCodes.Outcome cleared) {
        main.post(() -> job.listener.onCodes(codes, cleared));
    }

    /** Runs a waiting codes request on the link thread, so nothing else talks to the dongle meanwhile. */
    private void doCodes(Poller r) throws IOException {
        CodesJob job = codesJob;
        if (job == null) return;
        codesJob = null;
        try {
            if (job.clear) {
                SciCodes.Cleared c = r.clearCodes();
                answerCodes(job, c.left, c.outcome);
            } else {
                List<Integer> codes = r.readCodes();
                codePlan.done(now(), codes != null);
                if (jeep() && codes != null && log != null)        // tie the read to the open drive log: its start and the time into it
                    CodeDriveStore.record(this, logStartWallMs, System.currentTimeMillis(), Math.max(0, now() - logStartMs), codes);
                if (jeep() || Catalog.porsche()) {
                    List<Integer> fresh = CodeHistoryStore.record(this, codes);
                    if (jeep() && !fresh.isEmpty()) {                 // a code newly set: keep the real values at this moment and the minute before
                        long wall = System.currentTimeMillis();
                        com.strickland.jeepdash.core.CodeSnapshots.Sample at = com.strickland.jeepdash.core.CodeSnapshots.sample(values, now(), wall);
                        List<com.strickland.jeepdash.core.CodeSnapshots.Sample> before = codeRing.before(wall, com.strickland.jeepdash.core.CodeSnapshots.WINDOW_S * 1000L);
                        for (int code : fresh) CodeSnapshotStore.add(this, code, wall, at, before);
                    }
                }
                String m = MisfireCodes.first(codes, Catalog.vehicle());
                if (m != null && misfire != null) misfire.trigger(now(), m);     // misfire code in the list: keep 30 s either side
                answerCodes(job, codes, null);
            }
        } catch (IOException e) {
            if (!job.clear) codePlan.done(now(), false);
            answerCodes(job, null, job.clear ? SciCodes.Outcome.FAILED : null);
            throw e;
        }
    }

    // ---------------- Silverado: Find truck link (see core SilveradoProbe) ----------------

    private volatile boolean probeWanted, probeJustRan;
    private volatile SilveradoProbe probe;
    private volatile String probeLine = "";
    private volatile Uri probeLog;

    /** The saved dongle line setting, or null when Find truck link has not found one. */
    SilveradoProtocol.Link savedLink() {
        return SilveradoProtocol.Link.parse(getSharedPreferences("link", MODE_PRIVATE).getString(SilveradoProtocol.LINK_PREF, null));
    }

    /** Asks the link thread to run the probe on the next dongle connection (Silverado only). */
    public boolean startProbe() {
        if (!Catalog.silverado() || probeWanted || fullWanted) return false;
        probeLine = "Connecting to the dongle";
        probeLog = null;
        probeWanted = true;
        return true;
    }

    public void cancelProbe() {
        SilveradoProbe p = probe;
        if (p != null) p.cancel();
        probeWanted = false;
    }

    /** True from the request until the probe has finished or been cancelled. */
    public boolean probeRunning() { return probeWanted; }

    /** "Trying setting 0x12 (A)... 14 of 118", then the result line when it is over. */
    public String probeLine() { return probeLine; }

    /** The saved log of the last probe, or null. */
    public Uri probeLog() { return probeLog; }

    private void runProbe(DongleSession s) {
        setStatus(Status.SETTING_UP, "Finding the truck link");
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(new java.util.Date());
        SilveradoProbe p = new SilveradoProbe(s::send, LinkService::now, stamp);
        p.setProgress((line, done, total) -> probeLine = line);
        probe = p;
        SilveradoProbe.Outcome o;
        try {
            o = p.run();
        } finally {
            probe = null;
            probeWanted = false;
            probeJustRan = true;
        }
        if (o.end == SilveradoProbe.End.HIT)
            getSharedPreferences("link", MODE_PRIVATE).edit().putString(SilveradoProtocol.LINK_PREF, o.link.toPref()).apply();
        probeLog = DriveLogStore.saveText(this, com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(), "silverado-probe-" + stamp + ".txt"),
                com.strickland.jeepdash.core.LogNames.commentLine(Catalog.vehicle()) + o.report());
        probeLine = o.summary;
        note("Find truck link: " + o.summary);
    }

    // ---------------- Silverado: Scan GM values (see core GmScan) ----------------

    private volatile boolean gmWanted;
    private volatile GmScan gmScan;
    private volatile String gmLine = "";
    private volatile Uri gmLog;

    /** Asks the link thread to run the GM scan on the next dongle connection; needs the saved link setting. */
    public boolean startGmScan() {
        if (!Catalog.silverado() || gmWanted || probeWanted || fullWanted || savedLink() == null) return false;
        gmLine = "Connecting to the dongle";
        gmLog = null;
        gmWanted = true;
        return true;
    }

    public void cancelGmScan() {
        GmScan g = gmScan;
        if (g != null) g.cancel();
        gmWanted = false;
    }

    /** True from the request until the scan has finished or been cancelled. */
    public boolean gmScanRunning() { return gmWanted; }

    /** "Reading 0x1940... 345 of 1536", then the result line when it is over. */
    public String gmScanLine() { return gmLine; }

    /** The saved log of the last scan, or null. */
    public Uri gmScanLog() { return gmLog; }

    private void runGmScan(DongleSession s) {
        SilveradoProtocol.Link saved = savedLink();
        if (saved == null) { gmWanted = false; gmLine = SilveradoProtocol.WAITING_STATUS; return; }
        setStatus(Status.SETTING_UP, "Scanning GM values");
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(new java.util.Date());
        GmScan g = new GmScan(s::send, saved, LinkService::now, stamp);
        g.setProgress((line, done, total) -> gmLine = line);
        gmScan = g;
        GmScan.Outcome o;
        try {
            o = g.run();
        } finally {
            gmScan = null;
            gmWanted = false;
            probeJustRan = true;
        }
        gmLog = DriveLogStore.saveText(this, com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(), "gm-scan-" + stamp + ".txt"),
                com.strickland.jeepdash.core.LogNames.commentLine(Catalog.vehicle()) + o.report());
        gmLine = o.summary;
        note("Scan GM values: " + o.summary);
    }

    // ---------------- Silverado: Full truck test (see core TruckTest) ----------------

    private volatile boolean fullWanted;
    private volatile TruckTest fullTest;
    private volatile String fullLine = "";
    private volatile Uri fullLog;

    /** Asks the link thread to run the Full truck test on the next dongle connection. Works without a saved link setting (it finds one). */
    public boolean startFullTest() {
        if (!Catalog.silverado() || fullWanted || gmWanted || probeWanted) return false;
        fullLine = "Connecting to the dongle";
        fullLog = null;
        fullWanted = true;
        return true;
    }

    public void cancelFullTest() {
        TruckTest t = fullTest;
        if (t != null) t.cancel();
        fullWanted = false;
    }

    /** True from the request until the test has finished or been cancelled. */
    public boolean fullTestRunning() { return fullWanted; }

    /** "Step 3 of 6: reading every gauge...", then the result line when it is over. */
    public String fullTestLine() { return fullLine; }

    /** The saved log of the last test, or null. */
    public Uri fullTestLog() { return fullLog; }

    private void runFullTest(DongleSession s) {
        setStatus(Status.SETTING_UP, "Full truck test");
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(new java.util.Date());
        TruckTest t = new TruckTest(s::send, savedLink(), LinkService::now, stamp);
        t.setProgress((line, step, total) -> fullLine = line);
        fullTest = t;
        TruckTest.Outcome o;
        try {
            o = t.run();
        } finally {
            fullTest = null;
            fullWanted = false;
            probeJustRan = true;
        }
        if (o.linkFound && o.link != null)
            getSharedPreferences("link", MODE_PRIVATE).edit().putString(SilveradoProtocol.LINK_PREF, o.link.toPref()).apply();
        fullLog = DriveLogStore.saveText(this, com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(), "truck-test-" + stamp + ".txt"),
                com.strickland.jeepdash.core.LogNames.commentLine(Catalog.vehicle()) + o.report());
        fullLine = o.result;
        note("Full truck test: " + o.summary());
    }

    /** The screen this app runs on, for the link log: pixels, density and the dp size layouts see (learns a head unit's real resolution). */
    private String screenLine() {
        try {
            android.util.DisplayMetrics m = getResources().getDisplayMetrics();
            android.content.res.Configuration c = getResources().getConfiguration();
            return m.widthPixels + "x" + m.heightPixels + " px, " + m.densityDpi + " dpi (x" + String.format(java.util.Locale.US, "%.2f", m.density)
                    + "), " + c.screenWidthDp + "x" + c.screenHeightDp + " dp, " + (c.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ? "landscape" : "portrait")
                    + String.format(java.util.Locale.US, ", about %.1f in across", Math.hypot(m.widthPixels / m.xdpi, m.heightPixels / m.ydpi));
        } catch (RuntimeException e) {
            return "unknown (" + e + ")";
        }
    }

    /** Everything said to the dongle lately and what came back, for sharing when something misbehaves. */
    public String linkLog() {
        return "Jeep Dash link log\nAndroid " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + "), "
                + Build.MANUFACTURER + " " + Build.MODEL + "\nScreen: " + screenLine() + "\nStatus now: " + status + " " + detail
                + "\nReading: " + active + "\nFast refresh: " + fastRefresh() + ", " + readsPerSec + " readings/s"
                + "\nUSB: " + usbDevices() + "\n\n" + trace.snapshot();
    }

    /** What is plugged into the USB ports, as maker:product numbers (tells one cable's chip from another's). */
    private String usbDevices() {
        try {
            UsbManager usb = getSystemService(UsbManager.class);
            if (usb == null) return "not available";
            StringBuilder sb = new StringBuilder();
            for (UsbDevice d : usb.getDeviceList().values())
                sb.append(String.format(java.util.Locale.US, "%04x:%04x %s; ", d.getVendorId(), d.getProductId(), d.getProductName()));
            return sb.length() == 0 ? "nothing plugged in" : sb.toString();
        } catch (RuntimeException e) {
            return "could not list: " + e;
        }
    }

    private void note(String line) {
        if (line.startsWith("--")) Diag.info("LINK", line.substring(2).trim());       // every event line also goes in the app diagnostics log
        trace.add(String.format(java.util.Locale.US, "%8.2f  %s", now() / 1000.0, line));
    }

    // ---------------- service plumbing ----------------

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Dongle connection", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        lastUsefulMs = now();
        instance = this;
        if (Catalog.porsche() && CableLink.enabled(this)) { cableLink = new CableLink(this, values, this::dongleLive); cableLink.setTools(cableTools); cableLink.setActive(active); cableLink.start(); }
        KindleServer.get(this).startIfWanted();       // the Kindle board runs under this foreground service, so it keeps going with the screen off
        // the tablet's heat and battery: watched behind every screen, layout or not
        if (com.strickland.jeepdash.core.TabletWatch.wanted(Catalog.vehicle())) {
            tablet = new TabletHealth(this, values);
            tablet.start();
        }
        List<String> misfireIds = new ArrayList<>();
        for (Param p : Catalog.all()) misfireIds.add(p.id);
        misfire = new RollingCapture(misfireIds);
        try {
            IntentFilter pairing = new IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST);
            pairing.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
            pairing.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY - 1);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(pairingWatcher, pairing, Context.RECEIVER_EXPORTED);
            else registerReceiver(pairingWatcher, pairing);
        } catch (RuntimeException e) {
            note("cannot watch for pairing requests: " + e);
        }
        fuel = FuelStore.get(this);
        normal = NormalStore.get(this);
        volumeStrength = SpeedVolume.Strength.of(getSharedPreferences("link", MODE_PRIVATE).getString(VOLUME_PREF, null));
        SharedPreferences dash = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        recordAll = getSharedPreferences("link", MODE_PRIVATE).getBoolean("record_all", false);
        stallOn = jeep() && getSharedPreferences("link", MODE_PRIVATE).getBoolean("stall_watch", false);
        savedGearing = dash.getFloat(GEARING_KEY, 0);
        gears.restore(savedGearing);                // what earlier drives taught it about this car
        speedCorrection = SpeedCorrection.clamp(dash.getFloat(correctionKey(), 0));
        values.setScale("speed", SpeedCorrection.factor(speedCorrection));
        try {
            android.media.AudioManager am = getSystemService(android.media.AudioManager.class);
            if (am != null) am.registerAudioDeviceCallback(routeWatcher, main);   // also reports what is there now
        } catch (RuntimeException e) {
            note("cannot watch where the sound goes: " + e);
        }
        ticker = Executors.newSingleThreadScheduledExecutor();
        ticker.scheduleWithFixedDelay(this::safeTick, 100, 100, TimeUnit.MILLISECONDS);
        warmGps();
        assistWatch = GpsAssist.watch(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            shutDown();
            return START_NOT_STICKY;
        }
        if (!hasBluetoothPermission()) {
            setStatus(Status.NO_PERMISSION, "Allow Nearby devices for Jeep Dash");
            return START_NOT_STICKY;
        }
        goForeground();
        startWorker();
        warmGps();          // location may have been allowed since the service started
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        anyBound = true;
        return binder;
    }

    @Override
    public void onRebind(Intent intent) { anyBound = true; }

    @Override
    public boolean onUnbind(Intent intent) {
        anyBound = false;
        return true;
    }

    @Override
    public void onDestroy() {
        if (cableLink != null) cableLink.stop();
        stopSniff("app closed");                    // keep what a recording under way has read
        try {
            android.media.AudioManager am = getSystemService(android.media.AudioManager.class);
            if (am != null) am.unregisterAudioDeviceCallback(routeWatcher);
        } catch (RuntimeException ignored) { }
        LosslessPlayer lp = player;
        if (lp != null) lp.release();
        sound.release();
        if (tablet != null) tablet.stop();
        GpsAssist.unwatch(this, assistWatch);
        synchronized (this) {
            posOwners.clear();
            if (posFeed != null) posFeed.stop();
            posFeed = null;
        }
        stopWorker();
        try {
            unregisterReceiver(pairingWatcher);
        } catch (RuntimeException ignored) {
            // it was never registered
        }
        if (instance == this) instance = null;
        if (ticker != null) {
            ticker.execute(() -> saveMisfire(misfire.finish()));
            ticker.execute(this::closeLog);
            ticker.execute(this::releaseVolume);
            ticker.execute(FuelStore::save);
            ticker.execute(NormalStore::save);
            ticker.shutdown();
        }
        super.onDestroy();
    }

    // ---------------- sound profiles follow where the sound goes ----------------

    private volatile String soundRoute = "";               // the way out right now: ProfileRoute's speaker, bluetooth or other
    private final RouteWatch routeWatch = new RouteWatch();

    /** Where the tablet's sound is going out right now: one of {@link ProfileRoute}'s, or "" if not known yet. */
    String soundRoute() { return soundRoute; }

    private final android.media.AudioDeviceCallback routeWatcher = new android.media.AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] added) { readSoundRoute(); }
        @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] removed) { readSoundRoute(); }
    };

    private void readSoundRoute() {
        android.media.AudioManager am = getSystemService(android.media.AudioManager.class);
        if (am == null) return;
        String route = ProfileRoute.SPEAKER;
        for (android.media.AudioDeviceInfo d : am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
                route = ProfileRoute.BLUETOOTH;
                break;
            }
            if (t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
                    || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET) route = ProfileRoute.OTHER;
        }
        soundRoute = route;
    }

    /**
     * Ticker thread: when the way out has changed since it was last acted on (tablet speakers to the
     * stereo's Bluetooth, or back), the profile set for the new one comes on. Only a change does this, so a
     * profile picked by hand stays until then. The new way out has to hold steady first (Bluetooth blips),
     * and nothing switches under the open Sound hub or in the middle of a measurement: it waits for those.
     */
    private void followSoundRoute() {
        final String route = routeWatch.settled(soundRoute, now());
        final SharedPreferences p = SoundPrefs.of(this);
        if (route == null || route.equals(p.getString(SoundPrefs.LAST_ROUTE, ""))) return;
        if (SoundActivity.showing) return;
        if (p.getBoolean(SoundPrefs.LEARNING, false) || "measuring".equals(sound.state())) return;
        main.post(() -> {
            if (route.equals(p.getString(SoundPrefs.LAST_ROUTE, ""))) return;
            p.edit().putString(SoundPrefs.LAST_ROUTE, route).apply();
            if (!SoundProfiles.followRoute(p, route)) return;
            Diag.info(DiagLog.DSP, "Sound profile switched to " + SoundProfiles.name(p, SoundProfiles.active(p))
                    + ": the sound now goes out by " + route + ".");
            soundChanged();
        });
    }

    /** True while the sound side should outlive the dash: the Tablet DSP is switched on, or the player is playing. */
    private boolean soundWanted() {
        if (Catalog.silverado()) return false;
        LosslessPlayer p = player;
        return SoundPrefs.of(this).getBoolean(SoundPrefs.ENABLED, false) || (p != null && p.playing());
    }

    /**
     * The dash is closed and the Jeep is quiet, but the sound is still wanted: let go of the dongle and stay
     * alive for the DSP, so it carries on over whatever else the tablet plays. Opening the dash starts the
     * dongle link again; Stop on the notification ends this.
     */
    private void keepOnlyTheSound() {
        if (!running || soundOnly) return;
        stopWorker();
        soundOnly = true;
        setStatus(Status.SEARCHING, "Dash closed. The sound is still on.");
        postNotification();
    }

    private void postNotification() {
        if (!foreground) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        try { nm.notify(NOTIFICATION_ID, buildNotification()); } catch (RuntimeException ignored) { }
    }

    private void shutDown() {
        soundOnly = false;
        stopWorker();
        setStatus(Status.SEARCHING, "Stopped. Open Jeep Dash to reconnect.");
        if (foreground) {
            foreground = false;
            stopForeground(STOP_FOREGROUND_REMOVE);
        }
        stopSelf();
    }

    private boolean hasBluetoothPermission() {
        return Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void goForeground() {
        if (foreground) return;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(NOTIFICATION_ID, buildNotification());
            }
            foreground = true;
        } catch (RuntimeException e) {
            // Not allowed right now (app not in front). The link still runs while the dash is open.
            foreground = false;
        }
    }

    private Notification buildNotification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, DashActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, LinkService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("Jeep Dash")
                .setContentText(soundOnly ? "Sound is on. Stop turns it off." : statusLine(status))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Stop", stop).build())
                .build();
    }

    static String statusLine(Status s) {
        switch (s) {
            case LIVE: return "Connected to the dongle";
            case CONNECTING: return "Connecting to the dongle";
            case SETTING_UP: return "Setting up";
            case RECONNECTING: return "Reconnecting";
            case BUSY: return "Can't reach the dongle";
            case NO_PERMISSION: return "Needs the Nearby devices permission";
            case PAUSED: return PAUSED_DETAIL;
            default: return "Looking for the dongle";
        }
    }

    private void setStatus(Status s, String d) {
        final String dd = d == null ? "" : d;
        final Status old = status;
        if (s == old && dd.equals(detail)) return;
        status = s;
        detail = dd;
        note("== " + s + (dd.isEmpty() ? "" : ": " + dd));
        main.post(() -> {
            for (Listener l : listeners) l.onStatus(s, dd);
            if (foreground && s != old) {
                NotificationManager nm = getSystemService(NotificationManager.class);
                if (nm != null) {
                    try { nm.notify(NOTIFICATION_ID, buildNotification()); } catch (RuntimeException ignored) { }
                }
            }
        });
    }

    // ---------------- the connection loop ----------------

    private synchronized void startWorker() {
        if (soundOnly) {
            soundOnly = false;
            postNotification();
        }
        if (running && worker != null && worker.isAlive()) return;
        running = true;
        final int gen = ++generation;
        worker = new Thread(() -> workLoop(gen), "dongle-link");
        worker.setDaemon(true);
        worker.start();
    }

    private synchronized void stopWorker() {
        running = false;
        generation++;
        final DongleSession s = session;
        final Thread w = worker;
        Poller r = runner;
        if (s != null && r != null && r.keepAliveRunning()) {
            // Give the worker a moment to finish its read and turn the dongle's keep-alive off (leave()).
            main.postDelayed(() -> {
                s.close();
                if (w != null) w.interrupt();
            }, 1500);
        } else {
            if (s != null) s.close();
            if (w != null) w.interrupt();
        }
        worker = null;
    }

    private boolean alive(int gen) { return running && gen == generation; }

    private void workLoop(int gen) {
        boolean everLive = false;
        int failures = 0;
        SharedPreferences prefs = getSharedPreferences("link", MODE_PRIVATE);
        while (alive(gen)) {
            try {
                if (GATE.isPaused()) {          // Jeep Tune has the dongle: no connecting, no retries
                    setStatus(Status.PAUSED, PAUSED_DETAIL);
                    pause(500);
                    continue;
                }
                if (dongleHold) {                 // the cable test has the car's plug to itself
                    setStatus(Status.PAUSED, "Paused \u2014 cable test running");
                    pause(500);
                    continue;
                }
                if (cableEngineLive()) {          // the Durametric cable is reading the engine: it has the line, the dongle waits
                    setStatus(Status.LIVE, "Source: Durametric cable");
                    pause(500);
                    continue;
                }
                if (Catalog.silverado() && !probeWanted && !fullWanted && savedLink() == null) {   // no line setting yet: only the probe may connect
                    setStatus(Status.SEARCHING, SilveradoProtocol.WAITING_STATUS);
                    pause(RETRY_MS);
                    continue;
                }
                if (!hasBluetoothPermission()) {
                    setStatus(Status.NO_PERMISSION, "Allow Nearby devices for Jeep Dash");
                    pause(RETRY_MS);
                    continue;
                }
                String[] why = {""};
                BluetoothDevice dev = findDongle(prefs.getString("address", null), why);
                if (dev != null) { try { dongleName = dev.getName(); } catch (SecurityException ignored) { } }
                // Not paired: some car radios can only pair phones, so look for the dongle ourselves.
                if (dev == null && UNPAIRED.equals(why[0])) dev = lookForDongle(why, gen);
                if (dev == null) {
                    setStatus(Status.SEARCHING, why[0]);
                    pause(RETRY_MS);
                    continue;
                }
                if (failures == 0) setStatus(everLive ? Status.RECONNECTING : Status.CONNECTING, "");
                if (!paired(dev)) pair(dev, gen);
                AndroidByteLink link = connect(dev, prefs.getInt("mode", -1), failures, gen);
                if (link != null && GATE.isPaused()) {      // Tune started while this was connecting
                    link.close();
                    continue;
                }
                if (link == null && GATE.isPaused()) continue;
                if (link == null) {
                    failures++; glitchCount++;
                    // An address remembered from an unpaired dongle may be a dongle that is gone: look again.
                    if (failures >= 3 && !paired(dev)) prefs.edit().remove("address").apply();
                    setStatus(everLive ? Status.RECONNECTING : Status.BUSY, (Catalog.porsche()
                            ? "Can't reach the dongle. Check it's plugged in with the key on. If the head unit's own Bluetooth screen shows it as connected, tap it there to disconnect (the dongle takes one connection at a time)."
                            : BUSY_DETAIL)
                            + (lastConnectError.isEmpty() ? "" : " (Bluetooth said: " + lastConnectError + ")"));
                    pause(RETRY_MS);
                    continue;
                }
                failures = 0;
                prefs.edit().putString("address", dev.getAddress()).putInt("mode", link.mode).apply();
                if (runConnection(link, gen)) everLive = true;
                if (Catalog.silverado() && (probeWanted || gmWanted || fullWanted || probeJustRan)) {      // the probe took the connection: just go round again
                    probeJustRan = false;
                    continue;
                }
                if (alive(gen) && !GATE.isPaused()) {
                    setStatus(Status.RECONNECTING, "Lost the dongle. Reconnecting.");
                    pause(RETRY_MS);
                }
            } catch (SecurityException e) {
                setStatus(Status.NO_PERMISSION, "Allow Nearby devices for Jeep Dash");
                pause(RETRY_MS);
            } catch (RuntimeException e) {
                // Never let the link thread die: report and try again.
                setStatus(everLive ? Status.RECONNECTING : Status.SEARCHING, "Link error: " + e);
                pause(RETRY_MS);
            }
        }
    }

    private void pause(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    @SuppressLint("MissingPermission")
    private BluetoothDevice findDongle(String rememberedAddress, String[] why) {
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            why[0] = "Turn Bluetooth on";
            return null;
        }
        BluetoothDevice remembered = null;
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded != null) {
            for (BluetoothDevice d : bonded) {
                String n = d.getName();
                if (n != null && n.startsWith("GWBT-")) return d;
                if (d.getAddress().equals(rememberedAddress)) remembered = d;
            }
        }
        if (remembered != null) return remembered;
        // found by looking last time and never paired: go straight back to it
        if (rememberedAddress != null && BluetoothAdapter.checkBluetoothAddress(rememberedAddress))
            return adapter.getRemoteDevice(rememberedAddress);
        why[0] = UNPAIRED;
        return null;
    }

    private static final String UNPAIRED = "Pair the GWBT dongle in Bluetooth settings";

    @SuppressLint("MissingPermission")
    private static boolean paired(BluetoothDevice d) {
        try {
            return d.getBondState() == BluetoothDevice.BOND_BONDED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean mayLook() {
        if (Build.VERSION.SDK_INT >= 31)
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
        // before Android 12, seeing nearby Bluetooth devices needs the location permission
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED);
    }

    /**
     * Searches nearby Bluetooth devices for the dongle by its name, for a few seconds. It is connected to
     * directly afterwards; the serial link does not need the device to be on the paired list first.
     */
    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private BluetoothDevice lookForDongle(String[] why, int gen) {
        if (!mayLook()) {
            why[0] = NEED_SCAN_DETAIL;
            return null;
        }
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null) return null;
        setStatus(Status.SEARCHING, "Looking for the GWBT dongle nearby");
        final BluetoothDevice[] found = {null};
        final CountDownLatch seen = new CountDownLatch(1);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                String name = intent.getStringExtra(BluetoothDevice.EXTRA_NAME);
                try {
                    if (name == null && d != null) name = d.getName();
                } catch (RuntimeException ignored) {
                    // no name to go by
                }
                if (d != null && name != null && name.startsWith("GWBT-")) {
                    found[0] = d;
                    seen.countDown();
                }
            }
        };
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        else registerReceiver(receiver, filter);
        try {
            adapter.startDiscovery();
            for (int i = 0; i < SCAN_SECONDS * 2 && alive(gen); i++)
                if (seen.await(500, TimeUnit.MILLISECONDS)) break;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            try {
                adapter.cancelDiscovery();      // a search still running would slow the connection down
            } catch (RuntimeException ignored) {
                // nothing to cancel
            }
            unregisterReceiver(receiver);
        }
        if (found[0] == null) why[0] = "No GWBT dongle found nearby. Is it plugged in with the key on?";
        else note("found the dongle by looking (not paired)");
        return found[0];
    }

    /** PINs dongles like this one usually ship with; one is tried per pairing attempt. */
    private static final String[] PINS = {"1234", "0000", "1111", "8888"};
    private int pinTry;
    private volatile String pairingAddress;         // the dongle being paired right now, if any
    private volatile boolean askedForPin, askedForApproval;

    /**
     * Watches every pairing request for the dongle while the service runs, whoever started it. A PIN is
     * answered here. A plain "approve this pairing" can only be approved by the system, so the request is
     * kept away from other apps (one on some car radios cancels it at once) and the system's own pairing
     * box is put on screen for the driver to tap. Every step goes in the link log.
     */
    private final BroadcastReceiver pairingWatcher = new BroadcastReceiver() {
        @Override
        @SuppressLint("MissingPermission")
        @SuppressWarnings("deprecation")
        public void onReceive(Context context, Intent intent) {
            BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (d == null) return;
            String name = null;
            try {
                name = d.getName();
            } catch (RuntimeException ignored) {
                // go by the address alone
            }
            if (!d.getAddress().equals(pairingAddress) && (name == null || !name.startsWith("GWBT-"))) return;
            if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(intent.getAction())) {
                note("pairing state " + intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
                        + " (10 none, 11 pairing, 12 paired)");
                return;
            }
            int kind = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1);
            note("pairing request, kind " + kind);
            try {
                if (kind == BluetoothDevice.PAIRING_VARIANT_PIN) {
                    askedForPin = true;
                    String pin = PINS[pinTry % PINS.length];
                    d.setPin(pin.getBytes());
                    note("answered with PIN " + pin);
                    if (isOrderedBroadcast()) abortBroadcast();
                    return;
                }
                askedForApproval = true;
                if (isOrderedBroadcast()) {
                    abortBroadcast();
                    note("kept the request from other apps");
                }
                note(openSystemPairingBox(d, kind, intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, BluetoothDevice.ERROR)));
            } catch (RuntimeException e) {
                note("could not handle the pairing request: " + e);
            }
        }
    };

    /** Asks the system's own settings app for its "Pair with this device?" box. Says how it went. */
    private String openSystemPairingBox(BluetoothDevice d, int kind, int key) {
        String[] classes = {"com.android.settings.bluetooth.BluetoothPairingDialog", null};
        String last = "";
        for (String cls : classes) {
            Intent box = new Intent(BluetoothDevice.ACTION_PAIRING_REQUEST);
            if (cls != null) box.setClassName("com.android.settings", cls);
            else box.setPackage("com.android.settings");
            box.putExtra(BluetoothDevice.EXTRA_DEVICE, d);
            box.putExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, kind);
            if (key != BluetoothDevice.ERROR) box.putExtra(BluetoothDevice.EXTRA_PAIRING_KEY, key);
            box.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(box);
                setStatus(Status.CONNECTING, "Tap PAIR on the box that just opened");
                return "opened the system pairing box" + (cls == null ? " (by package)" : "");
            } catch (RuntimeException e) {
                last = e.toString();
            }
        }
        return "could not open the system pairing box: " + last;
    }

    /**
     * Pairs with a dongle found by looking. Some car radios have no screen for pairing anything but a
     * phone, so the pairing is started here and the watcher above deals with what the dongle asks for.
     */
    @SuppressLint("MissingPermission")
    private void pair(BluetoothDevice dev, int gen) {
        pairingAddress = dev.getAddress();
        askedForPin = false;
        askedForApproval = false;
        try {
            Thread.sleep(400);                  // let the search wind down before talking to the dongle
            note("pairing started: " + dev.createBond());
            // an approval box needs time for a finger to reach it
            for (int i = 0; i < (askedForApproval ? 70 : 24) && alive(gen); i++) {
                int state = dev.getBondState();
                if (state == BluetoothDevice.BOND_BONDED || (i > 3 && state == BluetoothDevice.BOND_NONE)) break;
                Thread.sleep(500);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            note("pairing could not start: " + e);
        }
        boolean done = paired(dev);
        if (!done && askedForPin) pinTry++;         // next attempt tries the next PIN
        note(done ? "paired with the dongle" : "not paired");
    }

    /** Tries the way that worked last time first; every fourth failed round tries all three ways. */
    private volatile String lastConnectError = "";
    private long attemptStart;
    private long t0Of(int mode) { return attemptStart; }

    /**
     * Full Bluetooth picture for the link log, written before connecting (the first round and every fifth failure):
     * device, permissions, adapter, every paired device, the dongle's bond, type and services, and which Bluetooth
     * profiles the phone or head unit holds open (a connected profile can keep the dongle busy).
     */
    @SuppressLint("MissingPermission")
    private void debugSnapshot(BluetoothDevice dev, int failures) {
        if (failures % 5 != 0) return;
        try {
            note("DEBUG round " + failures + ": " + Catalog.vehicle().id + ", Android " + Build.VERSION.RELEASE + " (API "
                    + Build.VERSION.SDK_INT + "), " + Build.MANUFACTURER + " " + Build.MODEL + ", " + Build.DEVICE);
            note("DEBUG screen: " + screenLine());
            if (Build.VERSION.SDK_INT >= 31)
                note("DEBUG permissions: CONNECT=" + (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
                        + " SCAN=" + (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED));
            BluetoothManager bm = getSystemService(BluetoothManager.class);
            BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
            if (ad == null) { note("DEBUG no Bluetooth adapter"); return; }
            note("DEBUG adapter on=" + ad.isEnabled() + " state=" + ad.getState() + " discovering=" + ad.isDiscovering()
                    + " headset=" + ad.getProfileConnectionState(android.bluetooth.BluetoothProfile.HEADSET)
                    + " a2dp=" + ad.getProfileConnectionState(android.bluetooth.BluetoothProfile.A2DP)
                    + " (0 off, 1 connecting, 2 connected)");
            Set<BluetoothDevice> bonded = ad.getBondedDevices();
            note("DEBUG paired devices: " + (bonded == null ? 0 : bonded.size()));
            if (bonded != null) for (BluetoothDevice d : bonded) note("DEBUG   paired " + d.getName() + " " + shortMac(d)
                    + " class=" + (d.getBluetoothClass() == null ? "?" : Integer.toHexString(d.getBluetoothClass().getDeviceClass())));
            note("DEBUG dongle " + dev.getName() + " " + shortMac(dev) + " bond=" + dev.getBondState() + " type=" + dev.getType());
            android.os.ParcelUuid[] u = dev.getUuids();
            StringBuilder sb = new StringBuilder();
            if (u != null) for (android.os.ParcelUuid x : u) sb.append(x.getUuid().toString().substring(0, 8)).append(' ');
            note("DEBUG dongle services: " + (u == null ? "unknown" : sb.toString().trim())
                    + (u != null && !sb.toString().contains("00001101") ? "  <-- no serial service listed" : ""));
            dev.fetchUuidsWithSdp();
        } catch (RuntimeException e) {
            note("DEBUG snapshot failed: " + e);
        }
    }

    private static String shortMac(BluetoothDevice d) {
        String a = d.getAddress();
        return a == null || a.length() < 5 ? "?" : "..:" + a.substring(a.length() - 5);
    }

    private AndroidByteLink connect(BluetoothDevice dev, int lastGoodMode, int failures, int gen) {
        boolean tryAll = lastGoodMode < 0 || lastGoodMode >= AndroidByteLink.MODES || failures % 2 == 1;
        try {       // a search left running (or the head unit's own) slows or blocks the serial connect
            BluetoothManager bm = getSystemService(BluetoothManager.class);
            BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
            if (ad != null && ad.isDiscovering()) ad.cancelDiscovery();
        } catch (RuntimeException ignored) {
            // nothing to cancel
        }
        lastConnectError = "";
        debugSnapshot(dev, failures);
        for (int i = 0; i < AndroidByteLink.MODES && alive(gen) && !GATE.isPaused(); i++) {
            int mode = tryAll ? i : lastGoodMode;
            try {
                long t0 = attemptStart = now();
                AndroidByteLink link = AndroidByteLink.connect(dev, mode);
                note("connected (way " + mode + ") in " + (now() - t0) + " ms");
                return link;
            } catch (IOException e) {
                note("connect (way " + mode + ") failed after " + (now() - t0Of(mode)) + " ms: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                lastConnectError = String.valueOf(e.getMessage());
            }
            if (!tryAll) break;
            pause(700);         // a dongle that was just let go (or a head unit's hold on it) needs a moment
        }
        return null;
    }

    /** Runs the read loop until the link is lost or the service stops. True if it ever went live. */
    private boolean runConnection(AndroidByteLink link, int gen) {
        final DongleSession s = new DongleSession(link);
        session = s;
        final InputStream in = link.input();
        Thread reader = new Thread(() -> {
            byte[] buf = new byte[1024];
            try {
                while (true) {
                    int n = in.read(buf);
                    if (n < 0) break;
                    if (n > 0) s.onBytes(buf, n);
                }
            } catch (IOException ignored) {
                // socket closed or dongle gone
            } catch (RuntimeException ignored) {
                // malformed data must not kill the app; drop the link and reconnect
            }
            s.close();
        }, "dongle-reader");
        reader.setDaemon(true);
        reader.start();

        // the Porsche speaks a different language on a different line; which car this is was chosen in SETUP
        // (the Silverado needs its saved line setting from Find truck link, or the probe itself runs here)
        Poller r;
        if (Catalog.silverado() && probeWanted) {
            runProbe(s);
            if (session == s) session = null;
            s.close();
            return true;
        }
        if (Catalog.silverado() && fullWanted) {
            runFullTest(s);
            if (session == s) session = null;
            s.close();
            return true;
        }
        if (Catalog.silverado() && gmWanted) {
            runGmScan(s);
            if (session == s) session = null;
            s.close();
            return true;
        }
        if (Catalog.silverado()) {
            SilveradoProtocol.Link saved = savedLink();
            if (saved == null) { if (session == s) session = null; s.close(); return false; }
            r = new SilveradoRunner(s::send, values, LinkService::now, saved);
        } else if (Catalog.porsche()) {
            r = new KwpRunner(s, values, LinkService::now);
        } else {
            PollRunner jeep = new PollRunner(s, new PollScheduler(OTHER_LINE_EVERY_MS), values, LinkService::now);
            jeep.setFastRefresh(stallOn || getSharedPreferences("link", MODE_PRIVATE).getBoolean("fast", false));
            android.content.SharedPreferences lp = getSharedPreferences("link", MODE_PRIVATE);
            jeep.setComputer(EngineComputer.Choice.of(lp.getString(P_COMPUTER, "AUTO")), EngineComputer.of(lp.getString(P_COMPUTER_LAST, "ZJ")));
            r = jeep;
        }
        r.setTrace(trace);
        activeDirty = false;
        r.setActive(active);
        runner = r;
        setStatus(Status.SETTING_UP, "");
        boolean live = false;
        try {
            while (alive(gen)) {
                if (GATE.isPaused()) break;         // Jeep Tune wants the dongle: leave() below, then the socket closes
                if (cableEngineLive() || dongleHold) break;       // the cable took the engine (or the cable test runs): let go of the line
                if ((probeWanted || gmWanted || fullWanted) && Catalog.silverado()) break;      // Find truck link, Scan GM values or the Full truck test wants the dongle
                if (activeDirty) {
                    activeDirty = false;
                    r.setActive(active);
                }
                doCodes(r);
                if (toolStep(r)) {
                    live = true;
                    continue;
                }
                if (testStep(r)) {
                    live = true;
                    continue;
                }
                if (crossStep(r)) {
                    live = true;
                    continue;
                }
                if (scanStep(r)) {
                    live = true;
                    continue;
                }
                if (flashStep(r)) {
                    live = true;
                    continue;
                }
                if (sniffStep(r)) {
                    live = true;
                    continue;
                }
                if (labStep(r)) {
                    live = true;
                    continue;
                }
                boolean busy = r.poll();
                live = true;
                rememberComputer(r);
                setStatus(Status.LIVE, r.vehicleAnswering() ? "" : KEY_OFF_DETAIL);
                if (!busy) pause(200);
            }
            r.leave();
        } catch (IOException e) {
            note("link lost: " + e.getMessage());
        } finally {
            if (runner == r) runner = null;
            ValueScan s2 = scan;
            CrossCheck c2 = cross;
            if (crossOpen && c2 != null) endCross(c2);   // the link went mid-run: keep what was read
            else if (scanOpen && s2 != null) endScan(s2);     // the link went mid-scan: keep what was read
            synchronized (this) { testQueue.clear(); }    // queued tests never outlive the link
            CodesJob waiting = codesJob;            // asked just as the link went away
            if (waiting != null) {
                codesJob = null;
                answerCodes(waiting, null, waiting.clear ? SciCodes.Outcome.NOT_ANSWERING : null);
            }
            if (session == s) session = null;
            s.close();
            values.clear();       // nothing on screen may outlive the link it came over
        }
        return live;
    }

    // ---------------- ten times a second: screen updates, reads/s, drive log ----------------

    private int tickCount;

    private void safeTick() {
        try {
            tick();
        } catch (RuntimeException ignored) {
            // a bad tick must not cancel the schedule
        }
    }

    private void tick() {
        if (status == Status.LIVE) TuneFeed.send(this, values, now());
        if (!listeners.isEmpty()) {
            main.post(() -> {
                for (Listener l : listeners) l.onValues(values);
            });
        }
        workOutMotion();
        if (driveTools != null) driveTools.tick(values, now());
        countFuel();
        workOutTiming();
        watchCayenne();
        watchMaint();
        sampleMisfire();
        watchCrank();
        if (++tickCount % 5 == 0) followSpeed();
        if (tickCount % 5 == 0 && jeep()) {
            followSoundRoute();
            sound.tick(this, values, now());
        }
        if (tickCount % 10 != 0) return;

        // once a second
        long t = now();
        feedHome(t);
        Poller r = runner;
        if (r != countedRunner) {
            countedRunner = r;
            countedReads = 0;
        }
        CableLink cl = cableLink;
        boolean viaCable = r == null && cl != null && cl.engineLive();
        if (viaCable != countedViaCable) { countedViaCable = viaCable; countedReads = 0; }
        int total = r != null ? r.goodReads() : viaCable ? cl.engineReads() : 0;
        int perSec = Math.max(0, total - countedReads);
        countedReads = total;
        readsPerSec = perSec;

        // "Data" means the engine computer is answering. The dongle stays powered with the key off,
        // so being connected alone must not keep the log growing or the service running.
        if (status == Status.LIVE && perSec > 0) lastDataMs = t;
        boolean dataLately = lastDataMs > 0 && t - lastDataMs < DATA_GAP_MS;
        if (dataLately && !driving) {
            driving = true;
            driveStartedMs = t;
            saveDriveReport();
            cayenne.newDrive();
        } else if (driving && !dataLately && t - lastDataMs > LOG_CLOSE_MS) {
            driving = false;
            saveDriveReport();
        }
        learnNormal(t);
        watchJeep();
        if (dataLately && log == null && t >= logRetryAfterMs) openLog(t);
        if (log != null) {
            if (dataLately) writeRow(t);
            else if (t - lastDataMs > LOG_CLOSE_MS) closeLog();
        }

        if (anyBound || dataLately) lastUsefulMs = t;
        switch (KeepAlive.decide(anyBound || dataLately, t - lastUsefulMs, IDLE_STOP_MS, running, soundOnly, soundWanted())) {
            case STOP: main.post(this::shutDown); break;
            case SOUND_ONLY: main.post(this::keepOnlyTheSound); break;
            default: break;
        }
    }

    // Stall catcher: every engine stop is watched and called a stall, a key-off or unclear (see EngineStop).
    private final com.strickland.jeepdash.core.EngineStop engineStop = new com.strickland.jeepdash.core.EngineStop();
    static final String ENGINE_STOPS_PREF = "engine_stops";

    /**
     * The driver's Mark button: keeps 30 s before and after now, sampled ten times a second, as a log of its
     * own. False when a capture is already running (that one covers this moment too).
     */
    public boolean mark() {
        RollingCapture m = misfire;
        boolean started = m != null && m.trigger(now(), "mark");
        note("-- marked by the driver" + (started ? "" : " (inside a capture already running)"));
        return started || (m != null && m.pending());
    }

    /**
     * Ticker thread: the engine stopped (it was running a moment ago): keep a capture from 30 s before it, then say
     * whether it was a stall or the key going off once what happens next shows which. Reads only.
     */
    private void watchForStall() {
        if (status != Status.LIVE) { engineStopCalled(engineStop.finish()); return; }
        long t = now();
        boolean was = engineStop.pending();
        com.strickland.jeepdash.core.EngineStop.Event e = engineStop.step(values, t, System.currentTimeMillis());
        RollingCapture m = misfire;
        if (engineStop.justStopped()) {
            Diag.warn("STALL", "engine stopped: watching for a restart");
            if (!jeep()) stallCount++;              // other vehicles: counted as before, no stall or key-off call
            if (m != null && (m.trigger(t, "engine-stopped") || m.takeOver("stallwatch-", t, "engine-stopped"))) note("-- engine stopped: capture kept (30 s either side)");
        } else if (was && !engineStop.pending() && e == null) {
            if (m != null) m.relabel("engine-stopped", "rpm-dropout");      // one bad read, the engine never stopped
            note("-- engine stop dropped: one low reading, running again at once");
        }
        engineStopCalled(e);
    }

    /** The call on an engine stop: kept in the list (Jeep), named on its capture, and told to the driver when it was not a plain key-off. */
    private void engineStopCalled(com.strickland.jeepdash.core.EngineStop.Event e) {
        if (e == null || !jeep()) return;
        RollingCapture m = misfire;
        if (m != null) m.relabel("engine-stopped", e.reason());
        android.content.SharedPreferences p = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        p.edit().putString(ENGINE_STOPS_PREF, com.strickland.jeepdash.core.EngineStop.add(p.getString(ENGINE_STOPS_PREF, ""), e)).apply();
        note("-- engine stop: " + e.words());
        Diag.warn("STALL", e.words());
        if (e.kind == com.strickland.jeepdash.core.EngineStop.Kind.KEY_OFF) return;
        String at = new java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(new java.util.Date(e.wallMs));
        boolean stall = e.kind == com.strickland.jeepdash.core.EngineStop.Kind.STALL;
        if (stall) stallCount++;
        if (jeepAlerts == null) jeepAlerts = new JeepAlerts(this);
        com.strickland.jeepdash.core.StallWatch.Event cause = stall && stallOn ? stallWatch.causeOfStop(e.atMs) : null;
        jeepAlerts.raise(stall ? "Stall caught at " + at + ": " + e.why() + "."
                + (cause == null ? "" : " " + cause.likely()) + " The 30 s before it is saved in Logs."
                : "Engine stopped at " + at + " (" + e.why() + "). Stall or key-off? Answer it in the drive report.", dashFront);
    }

    /** Ticker thread: feeds the misfire buffer while the link is up; a capture cut short by a lost link is saved as it is. */
    private void sampleMisfire() {
        watchForStall();
        RollingCapture m = misfire;
        if (stallOn && m != null && status == Status.LIVE) {
            com.strickland.jeepdash.core.StallWatch.Event e = stallWatch.sample(values, now());
            if (e != null) {
                m.trigger(now(), e.reason());
                note("-- hot stall watch: " + e.cause.label + " (" + e.trigger + ") " + e.detail);
                final String msg = "Stall watch: " + e.trigger + ". " + e.likely();
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show());
            }
        }
        if (m == null) return;
        if (status == Status.LIVE && runner != null) saveMisfire(m.sample(now(), values));
        else if (m.pending()) saveMisfire(m.finish());
    }

    private static final int KEEP_MISFIRE_FILES = 30;

    /** Writes a finished capture to misfire-yyyyMMdd-HHmmss-P0303.csv in the app's own storage folder. */
    private void saveMisfire(RollingCapture.Capture c) {
        if (c != null && !"".equals(c.reason)) {
            // next to the drive logs, so it is in the Drive logs list to share; the app's own folder as before too
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date());
            String capName = com.strickland.jeepdash.core.LogNames.capture(Catalog.vehicle(), driveWallMs, System.currentTimeMillis(), c.reason,
                    java.util.TimeZone.getDefault());
            android.net.Uri u = DriveLogStore.saveText(this, capName, c.toCsv(), "text/comma-separated-values");
            if (u != null) {
                note("capture saved with the drive logs: " + capName);
                DriveShare.kick(this);
            }
        }
        if (c == null) return;
        try {
            java.io.File dir = getExternalFilesDir("misfire");
            if (dir == null) dir = new java.io.File(getFilesDir(), "misfire");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder " + dir);
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date());
            java.io.File f = new java.io.File(dir, com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(), "misfire-" + stamp + "-" + c.reason + ".csv"));
            try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(f), java.nio.charset.StandardCharsets.UTF_8)) {
                c.writeCsv(w);
            }
            note("misfire capture saved: " + f.getName() + " (" + c.rows.size() + " rows)");
            java.io.File[] all = dir.listFiles((d, n) -> n.contains("misfire-") && n.endsWith(".csv"));
            if (all != null && all.length > KEEP_MISFIRE_FILES) {
                java.util.Arrays.sort(all);                 // names start with the time, so oldest first
                for (int i = 0; i < all.length - KEEP_MISFIRE_FILES; i++) all[i].delete();
            }
        } catch (IOException | RuntimeException e) {
            note("misfire capture not saved: " + e);
        }
    }

    private void openLog(long t) {
        try {
            List<String> ids = new ArrayList<>();
            for (Param p : Catalog.all()) ids.add(p.id);
            // the position goes at the end, after every existing column, so nothing that reads a log by column name changes
            if (jeep()) for (String id : com.strickland.jeepdash.core.DrivePositions.IDS) ids.add(id);
            log = DriveLogStore.open(this, ids);
            if (log != null && jeep()) {
                wayBack = new com.strickland.jeepdash.core.TrailLog();        // a new drive: a new way back
                wantPosition("log", true);
            }
            logStartMs = t;
            if (log != null && jeep()) codePlan.driveStarted(t);
            tripMaxCoolantF = Double.NaN;
            logStartWallMs = System.currentTimeMillis();
            driveWallMs = logStartWallMs;
            rowsSinceFlush = 0;
            DriveShare.kick(this);                  // anything left over from before goes first
            if (log == null) logRetryAfterMs = Long.MAX_VALUE;   // not supported on this Android version
        } catch (IOException e) {
            log = null;
            logRetryAfterMs = t + 60000;
        }
    }

    private void writeRow(long t) {
        try {
            log.row(t - logStartMs, t, values);
            if (++rowsSinceFlush >= 5) {
                rowsSinceFlush = 0;
                log.flush();
            }
        } catch (IOException e) {
            closeLog();
            logRetryAfterMs = t + 60000;
        }
    }

    private void closeLog() {
        DriveLogWriter l = log;
        log = null;
        if (l == null) return;
        wantPosition("log", false);
        try { l.close(); } catch (IOException ignored) { }
        // a readable name: when it started and how long it ran
        android.net.Uri u = DriveLogStore.openUri();
        long ranMs = Math.max(0, lastDataMs - logStartMs);
        String driveName = com.strickland.jeepdash.core.LogNames.drive(Catalog.vehicle(), logStartWallMs, ranMs, java.util.TimeZone.getDefault());
        if (u != null && !DriveLogStore.rename(this, u, driveName)) note("could not give the drive log a readable name");
        codePlan.driveEnded();
        if (jeep()) {                           // the drive's code reads, next to its log (only when codes were read during it)
            String codesCsv = CodeDriveStore.closed(this, logStartWallMs, driveName);
            if (codesCsv != null) DriveLogStore.saveText(this, com.strickland.jeepdash.core.LogNames.named(Catalog.vehicle(),
                    "codes-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(new java.util.Date(logStartWallMs)) + ".csv"), codesCsv, "text/comma-separated-values");
        }
        DriveLogStore.closed();
        driveWallMs = 0;
        DriveShare.kick(this);
    }
}
