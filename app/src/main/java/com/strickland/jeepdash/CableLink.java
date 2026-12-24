package com.strickland.jeepdash;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.strickland.jeepdash.core.CableEngine;
import com.strickland.jeepdash.core.CableSession;
import com.strickland.jeepdash.core.CableTest;
import com.strickland.jeepdash.core.DurametricCodes;
import com.strickland.jeepdash.core.DurametricMap;
import com.strickland.jeepdash.core.LiveValues;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * The Durametric cable as a way to read the Cayenne, picked automatically: when it is plugged in and the engine computer answers on it,
 * it is the source for every engine value (same groups and decoding as the dongle, read only, through the allowlist in CableSession) and
 * the dongle waits; otherwise the dongle works exactly as before. The cluster and the Tiptronic are visited only while one of their
 * "dm_" gauges is on screen (the cable holds one module at a time, so each visit pauses the engine for a few seconds). Codes for every
 * module known are read on request. If the cable does not answer its identity queries it stops there and says so.
 */
final class CableLink {
    static final String PREF = "cable_link";
    private static final String ACTION_PERM = "com.strickland.jeepdash.USB_PERMISSION_LINK";
    private static final long STALE_MS = 25_000, VISIT_EVERY_MS = 20_000, FIRST_VISIT_MS = 3_000, RETRY_MS = 6_000;

    interface CodesCallback { void done(String report); }

    private final Context ctx;
    private final LiveValues values;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean running, paused, idle = true, askedPermission;
    private volatile String status = "Cable link off";
    private volatile CodesCallback codesWanted;
    private volatile Set<String> active = new LinkedHashSet<>();
    private volatile boolean activeDirty = true, engineLive;
    private volatile long lastVisitMs;
    private volatile CableEngine engine;
    private final BooleanSupplier dongleLive;
    private Thread thread;

    CableLink(Context ctx, LiveValues values, BooleanSupplier dongleLive) {
        this.ctx = ctx.getApplicationContext();
        this.values = values;
        this.dongleLive = dongleLive;
        for (DurametricMap.Spec s : DurametricMap.specs()) values.setStaleMs(s.id, STALE_MS);
    }

    static boolean enabled(Context c) { return c.getSharedPreferences("link", Context.MODE_PRIVATE).getBoolean(PREF, true); }

    static void setEnabled(Context c, boolean on) { c.getSharedPreferences("link", Context.MODE_PRIVATE).edit().putBoolean(PREF, on).apply(); }

    String status() { return status; }

    synchronized void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "cable-link");
        thread.setDaemon(true);
        thread.start();
    }

    synchronized void stop() {
        running = false;
        status = "Cable link off";
        if (thread != null) thread.interrupt();
        thread = null;
    }

    /** Lets another screen (the cable test) have the cable; waits a moment for this link to let go. */
    void pause() {
        paused = true;
        long end = System.currentTimeMillis() + 5000;
        while (!idle && System.currentTimeMillis() < end) { try { Thread.sleep(50); } catch (InterruptedException e) { return; } }
    }

    void resume() { paused = false; }

    void readCodes(CodesCallback cb) { codesWanted = cb; }

    private void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    /** The read list (value ids on screen, plus what the watches need); the engine ones are read over the cable, the dm_ ones by visits. */
    void setActive(Collection<String> ids) {
        active = new LinkedHashSet<>(ids);
        activeDirty = true;
    }

    /** True while the engine computer is being read over the cable: the dongle stays out of its way. */
    boolean engineLive() { return running && engineLive; }

    /** Readings taken from the engine over the cable so far (the caller turns this into reads per second). */
    int engineReads() { CableEngine e = engine; return e == null ? 0 : e.goodReads(); }

    /** How old the cluster and transmission values are, as text for the status line; empty before the first visit. */
    String otherAge() {
        long t = lastVisitMs;
        if (t == 0) return "";
        return "cluster/transmission read " + Math.max(0, (System.currentTimeMillis() - t) / 1000) + " s ago";
    }

    private boolean wantOther() {
        for (String id : active) if (id.startsWith("dm_")) return true;
        return false;
    }

    private void loop() {
        UsbManager usb = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        while (running) {
            if (paused) { idle = true; engineLive = false; status = "Cable link paused (cable test is using it)"; sleep(300); continue; }
            CableUsb cable = null;
            try {
                UsbDevice d = CableUsb.find(usb);
                if (d == null) { idle = true; engineLive = false; status = "Durametric cable not plugged into this unit"; sleep(2000); continue; }
                if (!usb.hasPermission(d)) {
                    idle = true;
                    status = "Allow USB for the cable";
                    if (!askedPermission) {
                        askedPermission = true;
                        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
                        usb.requestPermission(d, PendingIntent.getBroadcast(ctx, 0, new Intent(ACTION_PERM).setPackage(ctx.getPackageName()), flags));
                    }
                    sleep(2000);
                    continue;
                }
                String[] why = {""};
                cable = CableUsb.open(usb, d, why);
                if (cable == null) { idle = true; status = "Cable: " + why[0]; sleep(5000); continue; }
                idle = false;
                CableSession s = new CableSession(cable);
                if (!s.identity()) {                       // the stop rule: nothing else is tried
                    status = "Cable did not answer its identity queries: stopped. Try the USB cable test.";
                    idle = true;
                    running = false;
                    break;
                }
                status = "Cable connected";
                CableEngine eng = new CableEngine(s, values, System::currentTimeMillis);
                engine = eng;
                long nextVisit = System.currentTimeMillis() + FIRST_VISIT_MS, retryAt = 0;
                while (running && !paused) {
                    CodesCallback cb = codesWanted;
                    if (cb != null) {
                        codesWanted = null;
                        if (eng.up()) eng.leave();
                        String rep = codesReport(s);
                        main.post(() -> cb.done(rep));
                    }
                    if (activeDirty) {
                        activeDirty = false;
                        Set<String> a = active;
                        eng.setActive(a, wantOther() ? 7000 : 0);
                        for (DurametricMap.Spec sp : DurametricMap.specs()) values.setStaleMs(sp.id, STALE_MS);
                    }
                    long now = System.currentTimeMillis();
                    if (wantOther() && now >= nextVisit) {
                        visit(s, eng);
                        nextVisit = System.currentTimeMillis() + VISIT_EVERY_MS;
                        continue;
                    }
                    if (!eng.up()) {
                        if (dongleLive.getAsBoolean()) { engineLive = false; status = "Engine on the dongle (cable standing by)"; sleep(1000); continue; }
                        if (now < retryAt) { sleep(200); continue; }
                        if (eng.connect()) { engineLive = true; status = "Engine over the cable"; }
                        else { engineLive = false; retryAt = System.currentTimeMillis() + RETRY_MS; status = "Engine computer not answering on the cable (key off?)"; }
                        continue;
                    }
                    CableEngine.Step st = eng.step();
                    if (st == CableEngine.Step.SILENT) {
                        engineLive = false;
                        retryAt = System.currentTimeMillis() + RETRY_MS;
                        status = "Engine stopped answering on the cable";
                        try { s.close(); } catch (IOException ignored) { }
                    } else if (st == CableEngine.Step.IDLE) {
                        sleep(100);
                    }
                }
                try { if (eng.up()) eng.leave(); } catch (IOException ignored) { }
            } catch (IOException | RuntimeException e) {
                engineLive = false;
                status = "Cable error: " + e.getMessage();
                sleep(3000);
            } finally {
                idle = true;
                engineLive = false;
                engine = null;
                if (cable != null) cable.close();
            }
        }
        idle = true;
        engineLive = false;
    }

    /** One visit to the cluster and the Tiptronic (only the ones with a gauge on screen), then back to the engine. */
    private void visit(CableSession s, CableEngine eng) throws IOException {
        boolean wasUp = eng.up();
        if (wasUp) eng.leave();
        for (String module : new String[]{DurametricMap.CLUSTER, DurametricMap.TIPTRONIC}) {
            if (!running || paused || !moduleWanted(module)) continue;
            pollModule(s, module);
        }
        lastVisitMs = System.currentTimeMillis();
        if (wasUp && running && !paused && !eng.connect()) { engineLive = false; status = "Engine stopped answering on the cable"; }
    }

    private boolean moduleWanted(String module) {
        for (DurametricMap.Spec sp : DurametricMap.specs()) if (sp.module.equals(module) && active.contains(sp.id)) return true;
        return false;
    }

    /** One visit to a module: connect, one round over its groups, close. */
    private void pollModule(CableSession s, String module) throws IOException {
        String name = module.equals(DurametricMap.CLUSTER) ? CableTest.MODULES[1][0] : CableTest.MODULES[2][0];
        if (!s.connect(name)) { status = module + " did not answer"; return; }
        for (int g : DurametricMap.groups(module)) {
            byte[] r = s.group(g);
            if (r == null) continue;
            long now = System.currentTimeMillis();
            for (Map.Entry<String, Double> e : DurametricMap.decode(module, g, r).entrySet()) values.put(e.getKey(), e.getValue(), now);
        }
        s.close();
    }

    /** Stored codes for every module known, as text (read only; nothing is cleared). Runs on the link thread. */
    private String codesReport(CableSession s) throws IOException {
        StringBuilder sb = new StringBuilder();
        String[][] mods = {{CableTest.MODULES[1][0], DurametricMap.CLUSTER}, {CableTest.MODULES[2][0], DurametricMap.TIPTRONIC},
                {CableTest.MODULES[3][0], DurametricCodes.ELECTRICAL}};
        for (String[] m : mods) {
            sb.append(m[1]).append('\n');
            if (!s.connect(m[0])) { sb.append("  did not answer\n\n"); continue; }
            String id = s.identityText();
            if (id != null) sb.append("  ").append(id).append('\n');
            List<DurametricCodes.Code> codes = s.codes(m[1]);
            if (codes == null) sb.append("  codes: no answer\n");
            else if (codes.isEmpty()) sb.append("  no stored codes\n");
            else for (DurametricCodes.Code c : codes) sb.append("  ").append(c).append('\n');
            if (m[1].equals(DurametricCodes.ELECTRICAL)) {         // live values of this module are not understood yet: raw only
                for (int g : new int[]{0x02, 0x07}) {
                    byte[] r = s.group(g);
                    sb.append(String.format(Locale.US, "  raw group %02x (not understood yet): %s\n", g, r == null ? "no answer" : CableTest.hexOf(r)));
                }
            }
            s.close();
            sb.append('\n');
        }
        return sb.toString();
    }
}
