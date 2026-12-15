package com.strickland.jeepdash;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.OfflineStatus;
import com.strickland.jeepdash.core.Vehicle;

import java.util.ArrayList;
import java.util.List;

/**
 * "Download everything for offline": the one-time downloads (manual text, manual diagrams, the MilkDrop preset pack, and the
 * map and routing data once a Map screen exists) run one after another with a progress line, and the "Offline ready"
 * status line says what is on the tablet. With no connection the run waits (the manual service waits for Wi-Fi by itself);
 * a download that stops partway keeps what it has and the next press carries on.
 */
final class OfflineAll {
    private OfflineAll() { }

    /**
     * Hook for a bulk map download. Today the map's areas are picked by the owner in the Jeep Center's Map tab (Download area,
     * MapPanel/OfflineAreas), so Home only points there; if a "download the usual areas" call is added it can plug in here.
     */
    interface MapHook {
        boolean available();
        boolean downloaded(Context c);
        /** Blocking; reports progress lines; throws when it cannot finish. */
        void download(Context c, java.util.function.Consumer<String> progress) throws Exception;
    }

    /** Null: the map has no bulk download today. */
    static volatile MapHook mapHook;

    private static volatile boolean running, cancel;
    private static volatile String progress = "";

    static boolean running() { return running; }

    static String progress() { return progress; }

    static void cancel() { cancel = true; }

    static List<OfflineStatus.Item> items(Context c) {
        c = c.getApplicationContext();
        OfflineStore st = OfflineStore.get(c);
        int pages = st.count();
        List<String> plan = st.plan();
        boolean finished = !plan.isEmpty() && st.done().size() >= plan.size();
        int total = st.imageCount();
        int have = total - st.missingImages().size();
        MapHook m = mapHook;
        List<OfflineStatus.Item> out = new ArrayList<>();
        if (Catalog.vehicle() == Vehicle.JEEP) {                // the service manual is the Jeep's
            out.add(OfflineStatus.manual(pages, finished));
            out.add(OfflineStatus.diagrams(Math.max(0, have), total));
        }
        out.add(OfflineStatus.milkdrop(MilkDrop.packInstalled(c)));
        boolean mapHere = com.strickland.jeepdash.core.CenterTabs.forVehicle(Catalog.vehicle()).contains(com.strickland.jeepdash.core.CenterTabs.Tab.MAP);
        out.add(OfflineStatus.map(mapHere, m != null && m.available(), m != null && m.downloaded(c)));
        return out;
    }

    static String statusLine(Context c) { return OfflineStatus.line(items(c)); }

    static boolean online(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Starts the run on its own thread unless one is going; {@code onChange} is called (on that thread) after every progress line. */
    static synchronized void start(Context ctx, Runnable onChange) {
        if (running) return;
        final Context c = ctx.getApplicationContext();
        running = true;
        cancel = false;
        progress = "Starting…";
        Thread t = new Thread(() -> {
            try {
                run(c, onChange);
            } catch (Exception e) {
                progress = "Stopped: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ". Press again to carry on.";
                Diag.warn("OFFLINE", "download everything stopped: " + e);
            } finally {
                running = false;
                if (onChange != null) onChange.run();
            }
        }, "offline-all");
        t.setDaemon(true);
        t.start();
    }

    private static void say(String s, Runnable onChange) {
        progress = s;
        if (onChange != null) onChange.run();
    }

    private static void run(Context c, Runnable onChange) throws Exception {
        List<String> needed = OfflineStatus.needed(items(c));
        if (needed.isEmpty()) { say("Everything is already on the tablet.", onChange); return; }
        for (String key : needed) {
            if (cancel) { say("Cancelled. Press again to carry on.", onChange); return; }
            while (!online(c) && !cancel) {                         // queue: wait here until a connection is back
                say("Waiting for a connection to download " + key + "…", onChange);
                SystemClock.sleep(3000);
            }
            switch (key) {
                case OfflineStatus.MANUAL: charm(c, CharmDownloadService.Mode.PAGES, "Manual text", onChange); break;
                case OfflineStatus.DIAGRAMS: charm(c, CharmDownloadService.Mode.IMAGES, "Manual diagrams", onChange); break;
                case OfflineStatus.MILKDROP:
                    say("Visualizer presets: starting…", onChange);
                    MilkDrop.downloadPackBlocking(c, line -> say("Visualizer presets · " + line, onChange));
                    break;
                case OfflineStatus.MAP: {
                    MapHook m = mapHook;
                    if (m != null && m.available()) m.download(c, line -> say("Map · " + line, onChange));
                    break;
                }
                default: break;
            }
        }
        say(cancel ? "Cancelled. Press again to carry on." : statusLine(c), onChange);
    }

    /** Runs the manual service and waits for it to end; it waits for Wi-Fi and backs off by itself. */
    private static void charm(Context c, CharmDownloadService.Mode mode, String name, Runnable onChange) throws Exception {
        CharmDownloadService.start(c, mode);
        long until = SystemClock.elapsedRealtime() + 8000;
        while (!CharmDownloadService.active() && SystemClock.elapsedRealtime() < until && !cancel) SystemClock.sleep(300);
        while (CharmDownloadService.active() && !cancel) {
            say(name + " · " + CharmDownloadService.statusLine().replace('\n', ' '), onChange);
            SystemClock.sleep(2000);
        }
        if (cancel) { CharmDownloadService.pause(c); return; }
        CharmDownloadService.State s = CharmDownloadService.state;
        if (s != CharmDownloadService.State.DONE) throw new java.io.IOException(name + ": " + CharmDownloadService.statusLine().replace('\n', ' '));
    }
}
