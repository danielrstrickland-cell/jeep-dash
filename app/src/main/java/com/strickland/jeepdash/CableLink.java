package com.strickland.jeepdash;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.strickland.jeepdash.core.CableSession;
import com.strickland.jeepdash.core.CableTest;
import com.strickland.jeepdash.core.DurametricCodes;
import com.strickland.jeepdash.core.DurametricMap;
import com.strickland.jeepdash.core.LiveValues;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Durametric cable as a second way to get values on the Cayenne, next to the dongle (which is not touched): while it is on, a
 * background thread keeps the cable open, takes the cluster and the Tiptronic in turn, reads their groups (read only, through the
 * allowlist in CableSession) and puts the matched values in as "dm_" values. Codes for every module known are read on request.
 * If the cable does not answer its identity queries it stops there and says so.
 */
final class CableLink {
    static final String PREF = "cable_link";
    private static final String ACTION_PERM = "com.strickland.jeepdash.USB_PERMISSION_LINK";
    private static final long STALE_MS = 25_000;

    interface CodesCallback { void done(String report); }

    private final Context ctx;
    private final LiveValues values;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean running, paused, idle = true, askedPermission;
    private volatile String status = "Cable link off";
    private volatile CodesCallback codesWanted;
    private Thread thread;

    CableLink(Context ctx, LiveValues values) {
        this.ctx = ctx.getApplicationContext();
        this.values = values;
        for (DurametricMap.Spec s : DurametricMap.specs()) values.setStaleMs(s.id, STALE_MS);
    }

    static boolean enabled(Context c) { return c.getSharedPreferences("link", Context.MODE_PRIVATE).getBoolean(PREF, false); }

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

    private void loop() {
        UsbManager usb = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        while (running) {
            if (paused) { idle = true; status = "Cable link paused (cable test is using it)"; sleep(300); continue; }
            CableUsb cable = null;
            try {
                UsbDevice d = CableUsb.find(usb);
                if (d == null) { idle = true; status = "Durametric cable not plugged into this unit"; sleep(2000); continue; }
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
                while (running && !paused) {
                    CodesCallback cb = codesWanted;
                    if (cb != null) {
                        codesWanted = null;
                        String rep = codesReport(s);
                        main.post(() -> cb.done(rep));
                    }
                    pollModule(s, DurametricMap.CLUSTER);
                    if (!running || paused) break;
                    pollModule(s, DurametricMap.TIPTRONIC);
                }
            } catch (IOException | RuntimeException e) {
                status = "Cable error: " + e.getMessage();
                sleep(3000);
            } finally {
                idle = true;
                if (cable != null) cable.close();
            }
        }
        idle = true;
    }

    /** One visit to a module: connect, two rounds over its groups, close. */
    private void pollModule(CableSession s, String module) throws IOException {
        String name = module.equals(DurametricMap.CLUSTER) ? CableTest.MODULES[1][0] : CableTest.MODULES[2][0];
        if (!s.connect(name)) { status = module + " did not answer"; return; }
        status = "Cable: reading " + module;
        for (int round = 0; round < 2 && running && !paused && codesWanted == null; round++) {
            for (int g : DurametricMap.groups(module)) {
                byte[] r = s.group(g);
                if (r == null) continue;
                long now = System.currentTimeMillis();
                for (Map.Entry<String, Double> e : DurametricMap.decode(module, g, r).entrySet()) values.put(e.getKey(), e.getValue(), now);
            }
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
