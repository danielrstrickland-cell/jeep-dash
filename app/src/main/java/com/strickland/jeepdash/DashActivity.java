package com.strickland.jeepdash;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.strickland.jeepdash.core.AutoStart;
import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.DashMenu;
import com.strickland.jeepdash.core.FuelUse;
import com.strickland.jeepdash.core.TimingPulled;
import com.strickland.jeepdash.core.NightHours;
import com.strickland.jeepdash.core.PollRunner;
import com.strickland.jeepdash.core.GaugeSpec;
import com.strickland.jeepdash.core.GaugeType;
import com.strickland.jeepdash.core.HeatGuard;
import com.strickland.jeepdash.core.HoloEffects;
import com.strickland.jeepdash.core.HoloFace;
import com.strickland.jeepdash.core.Layout;
import com.strickland.jeepdash.core.LayoutCodec;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.Motion;
import com.strickland.jeepdash.core.NowPlaying;
import com.strickland.jeepdash.core.Param;
import com.strickland.jeepdash.core.QualityMode;
import com.strickland.jeepdash.core.SettingsModel;
import com.strickland.jeepdash.core.TabletWatch;
import com.strickland.jeepdash.core.SilveradoFace;
import com.strickland.jeepdash.core.SpeedCorrection;
import com.strickland.jeepdash.core.Vehicle;
import com.strickland.jeepdash.core.SpeedVolume;
import com.strickland.jeepdash.core.TimingPulled;
import com.strickland.jeepdash.core.ValueScan;
import com.strickland.jeepdash.scene.HoloLoop;
import com.strickland.jeepdash.scene.HoloStage;
import com.strickland.jeepdash.scene.HoloState;
import com.strickland.jeepdash.scene.ModelStore;
import com.strickland.jeepdash.scene.MotionFeed;
import com.strickland.jeepdash.scene.SceneHost;
import com.strickland.jeepdash.theme.GtTheme;
import com.strickland.jeepdash.theme.HoloTheme;
import com.strickland.jeepdash.theme.JeepTheme;
import com.strickland.jeepdash.theme.RetroTheme;
import com.strickland.jeepdash.theme.SilveradoTheme;
import com.strickland.jeepdash.theme.Theme;
import com.strickland.jeepdash.theme.XpTheme;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The dash screen: binds the link service, owns the look and its saved layout. */
public class DashActivity extends Activity implements LinkService.Listener, ServiceConnection, DashView.Host {

    @Override
    public void onBackPressed() { HomeNav.back(this, true); }

    private SharedPreferences prefs;
    private com.strickland.jeepdash.theme.WatchTheme watchTheme;   // kept: it holds its drawn-once dial pictures
    private DashView view;
    private XpTheme xp;
    private JeepTheme jeep;
    private String look;
    private String[] looks;                            // the looks this car has, in the order SWITCH steps through
    private LinkService service;
    private boolean bound;
    private boolean sweepPending;                      // start-up needle sweep, once, after the intro
    private long sweepStart;
    private final LiveValues sweepValues = new LiveValues();
    private final TabletSensors tablet = new TabletSensors(this::onTabletValues);
    private final NightSensor night = new NightSensor(this::onNightChanged);
    private boolean asking;                            // Android drops a permission request made during another
    private boolean askedToLook;                       // asked once for leave to search for an unpaired dongle
    private static final String[] MODE_LABELS = {"Auto", "Always light", "Always dark"};
    private boolean askedLocation;                     // asked once; a refusal is not argued with
    private MusicSession music;                        // what the music app plays, for the music button's window

    // the Holo look: its layers, the 3D truck, its motion and its frame clock
    private static final int REQ_FULL = 41, REQ_LITE = 42;
    private FrameLayout root;
    private MapGauges mapGauges;
    private GroundData groundData;
    private final HoloState holoState = new HoloState();
    private HoloTheme holoTheme;
    private HoloBackView backView;
    private HoloBloomView[] blooms = new HoloBloomView[0];
    private SceneHost scene;
    private HoloStage stage;
    private final MotionFeed feed = new MotionFeed();
    private HoloLoop loop;
    private FrameWatch frameWatch;
    private boolean started, holoOn, feedOn;
    private String modelFound;
    private String pendingModelKind;
    private int heatCap;
    private String tabletLine = "";
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable everySecond = this::everySecond;

    // the 3D view's crash guard: "scene_live" is on disk while Filament runs on screen; still there at the next
    // start means the app died with it up (a native crash Java cannot catch), so 3D stays off for this build
    static final String SCENE_LIVE = "scene_live", SCENE_OFF = "scene_off_build";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("dash", MODE_PRIVATE);
        looks = HoloFace.looks(Catalog.vehicle());
        look = prefs.getString(lookKey(), looks[0]);
        if (Catalog.silverado() && !prefs.getBoolean("silverado_terminal_done", false)) {     // Terminal is the Silverado's look; once for those already using the teal ones
            prefs.edit().putBoolean("silverado_terminal_done", true).putString(lookKey(), looks[0]).apply();
            look = looks[0];
        }
        if (!Arrays.asList(looks).contains(look)) look = looks[0];
        xp = new XpTheme(prefs.getString("xp_scheme", "Blue"));
        xp.setMode(prefs.getString("xp_mode", NightHours.AUTO));
        jeep = new JeepTheme(prefs.getString("jeep_backlight", "White"));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new DashView(this, this);
        view.chrome.canEdit = true;
        view.chrome.snap = prefs.getBoolean("snap", true);
        root = new FrameLayout(this);
        root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        // the map gauge gives way while the Holo 3D scene draws at its full rate (read-only: HoloLoop.running and SceneHost.moving)
        mapGauges = new MapGauges(this, root, view, () -> service, () -> look, () -> {
            HoloLoop hl = loop;
            SceneHost sc = scene;
            return hl != null && sc != null && hl.running() && sc.moving();
        });
        if (prefs.getBoolean(SCENE_LIVE, false)) {
            if (DashApp.backToClassic(prefs)) android.widget.Toast.makeText(this,
                    "The 3D view stopped last time, so the truck is back to its Classic look (menu > 3D truck).", android.widget.Toast.LENGTH_LONG).show();
            else prefs.edit().putLong(SCENE_OFF, buildNumber()).remove(SCENE_LIVE).commit();
        }
        applyLook();
        syncNight();
        music = new MusicSession(this, this::onMusic);
        view.chrome.music = MusicSession.buttonOn(this);
        askPermissions();
        sweepPending = b == null && getIntent().getBooleanExtra("sweep", false);
        if (b == null) UpdateChecker.check(this, buildNumber(), false);
        if (b == null && getIntent().getBooleanExtra(HomeNav.EXTRA_MENU, false)) root.post(this::showMenu);     // the dash menu opened directly
        if (b == null) pendingEntry = getIntent().getStringExtra(HomeNav.EXTRA_ENTRY);                           // a row of the Settings screen
    }

    /** A dash-menu entry the Settings screen asked for; it runs once the link service is bound (some entries need it). */
    private String pendingEntry;

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (i.getBooleanExtra(HomeNav.EXTRA_MENU, false) && root != null) root.post(this::showMenu);
        String entry = i.getStringExtra(HomeNav.EXTRA_ENTRY);
        if (entry != null && root != null) {
            if (service != null) root.post(() -> runEntry(entry));
            else pendingEntry = entry;
        }
    }

    /** Picks up what the Settings screen changed in the saved settings while the dash was behind it. */
    private void syncSettings() {
        if (!SettingsActivity.takeDirty()) return;
        view.chrome.snap = prefs.getBoolean("snap", true);
        view.chrome.music = MusicSession.buttonOn(this);
        if (!view.chrome.music) music.stop();                 // onStart starts it when it is on
        if (holoOn) {
            applyQuality();
            applyFps();
        }
        view.invalidate();
    }

    /** Auto brightness: the light sensor (or sunset) runs only while the XP look is in front and set to Auto. */
    private void syncNight() {
        if ("xp".equals(look) && NightHours.AUTO.equals(prefs.getString("xp_mode", NightHours.AUTO))) night.start(this);
        else night.stop();
    }

    private void onNightChanged() {
        xp.setAutoDark(night.dark());
        view.invalidate();
    }

    /** Each car remembers its own look. */
    private static String lookKey() { return Catalog.vehicle().key("look"); }

    /** Where this look's layout is saved: each vehicle has its own (the Jeep's keys are as they always were). */
    private String layoutKey() { return Catalog.vehicle().layoutKey(look); }

    private Theme theme() {
        switch (look) {
            case "jeep": return jeep;
            case "s_grid": case "s_list": case "s_tgrid": case "s_tlist": return new SilveradoTheme(look);
            case "retro": case "p_retro": return new RetroTheme(look);
            case "p_gt": return new GtTheme();
            case "p_watch":
                if (watchTheme == null) watchTheme = new com.strickland.jeepdash.theme.WatchTheme(prefs);
                return watchTheme;
            case "holo":
                if (holoTheme == null) holoTheme = new HoloTheme(this, holoState);
                return holoTheme;
            default: return xp;
        }
    }

    static String lookName(String id) {
        switch (id) {
            case "jeep": return "JEEP STYLE";
            case "retro": case "p_retro": return "80s DIGITAL";
            case "p_gt": return "GT STYLE";
            case "p_watch": return "WATCH";
            case "s_tgrid": return "TERMINAL";
            case "s_tlist": return "TERMINAL LIST";
            case "s_grid": return "GRID";
            case "s_list": return "LIST";
            case "holo": return "HOLO";
            default: return "XP STYLE";
        }
    }

    private String nextLook() { return looks[(Arrays.asList(looks).indexOf(look) + 1) % looks.length]; }

    /** Puts the current look on screen and names the next one on its switch button. */
    private void applyLook() {
        String next = lookName(nextLook());
        view.chrome.nextLook = "xp".equals(look) ? next.charAt(0) + next.substring(1).toLowerCase(java.util.Locale.US) : next;
        view.chrome.tiles = SilveradoFace.isSilveradoLook(look);
        view.setTheme(theme());
        if (HoloFace.isHolo(look)) enterHolo();
        else exitHolo();
        syncNight();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ic = getWindow().getInsetsController();
            if (ic != null) {
                ic.hide(WindowInsets.Type.systemBars());
                ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    // ---------------- permissions and the link ----------------

    private boolean hasBluetooth() {
        return Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermissions() {
        List<String> need = new ArrayList<>();
        if (!hasBluetooth()) need.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!DriveLogStore.storageOk(this)) need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);     // Android 9 and older: logs are files in Downloads/JeepDash
        if (need.isEmpty()) return;
        asking = true;
        requestPermissions(need.toArray(new String[0]), 1);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        asking = false;
        startLink();
        syncTabletSensors();       // location may just have been allowed, or it is now its turn to be asked
        syncFeed();
    }

    private void startLink() {
        try {
            startService(new Intent(this, LinkService.class));
        } catch (RuntimeException ignored) {
            // not allowed while in the background; onStart tries again
        }
    }

    @Override
    protected void onStart() {
        if (frameWatch == null) frameWatch = new FrameWatch(this);
        frameWatch.start();
        super.onStart();
        started = true;
        if (scene != null) sceneLive(true);
        if (loop != null) loop.start();
        ui.post(everySecond);
        syncSettings();
        syncNight();
        startLink();
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
        mapGauges.start();
        if (view.chrome.music) {
            music.start();
            // Ask for notification access whenever the button is on without it (once per screen visit).
            if (!MusicSession.hasAccess(this)) view.post(() -> { if (!isFinishing() && !music.access()) MusicSession.promptAccess(this); });
        }
    }

    @Override
    protected void onStop() {
        if (!HoloFace.isHolo(look) && "gauges".equals(view.chrome.tab)) FacePreviews.save(this, FacePreviews.keyFor(look), view);   // for the face picker
        if (frameWatch != null) frameWatch.stop();
        started = false;
        sceneLive(false);
        if (loop != null) loop.stop();
        stopFeed();
        ui.removeCallbacks(everySecond);
        if (service != null) service.setDashInFront(false);
        music.stop();
        tablet.stop();
        night.stop();
        if (service != null) service.removeListener(this);
        mapGauges.stop();                 // map gauges and their GPS stop with the screen
        if (groundData != null) groundData.stop();          // the Map ground's GPS too; its next frame asks again
        service = null;
        if (bound) {
            unbindService(this);
            bound = false;
        }
        super.onStop();
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ((LinkService.LocalBinder) binder).service();
        service.setDashInFront(started);
        feed.setValues(service.values());
        pushActiveParams();
        service.addListener(this);
        if (Catalog.silverado()) TruckLinkDialog.offerIfNeeded(this, service);     // no truck link setting saved yet
        if (pendingEntry != null) {
            final String entry = pendingEntry;
            pendingEntry = null;
            root.post(() -> runEntry(entry));
        }
    }

    @Override
    protected void onDestroy() {
        if (frameWatch != null) frameWatch.release();
        exitHolo();
        super.onDestroy();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }

    @Override
    public void onStatus(LinkService.Status s, String detail) {
        view.chrome.status = s;
        view.chrome.detail = detail;
        view.invalidate();
        // The dongle is not paired and the app may not search for it yet: ask, once.
        if (LinkService.NEED_SCAN_DETAIL.equals(detail) && !askedToLook && !asking) {
            askedToLook = true;
            asking = true;
            requestPermissions(Build.VERSION.SDK_INT >= 31 ? new String[]{Manifest.permission.BLUETOOTH_SCAN}
                    : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 3);
        }
    }

    @Override
    public void onValues(LiveValues v) {
        if (service != null) {
            view.chrome.readsPerSec = service.readsPerSecond();
            view.chrome.recording = service.recording();
        }
        if (sweepStart == 0) view.setValues(v);
        if (LinkService.now() - noticeAt >= 1000) refreshNotice();
    }

    // ---------------- learning alerts: one line on the dash (see NormalReadings) ----------------

    private long noticeAt, maintNoteAt;
    private String maintNote;

    /** The unit each gauge on the layout is shown in, by value id, so the notice speaks the same units. */
    private Map<String, String> gaugeUnits() {
        Map<String, String> out = new HashMap<>();
        Layout l = view.layout();
        if (l != null) for (GaugeSpec g : l.gauges) if (g.unit != null) out.put(g.paramId, g.unit);
        return out;
    }

    /** The Cayenne's oil change: mark it done, or pick the interval. */
    private void chooseService() {
        if (service == null) return;
        com.strickland.jeepdash.core.ServiceCountdown c = service.oilCountdown();
        String[] items = new String[com.strickland.jeepdash.core.ServiceCountdown.INTERVALS.length + 1];
        items[0] = "Oil changed today (start the count again)";
        for (int i = 0; i < com.strickland.jeepdash.core.ServiceCountdown.INTERVALS.length; i++) {
            int m = com.strickland.jeepdash.core.ServiceCountdown.INTERVALS[i];
            items[i + 1] = String.format(java.util.Locale.US, "Every %,d miles%s", m, m == c.interval() ? " (now)" : "");
        }
        new AlertDialog.Builder(this)
                .setTitle(c.label())
                .setItems(items, (d, which) -> {
                    if (which == 0) c.oilChanged();
                    else c.setInterval(com.strickland.jeepdash.core.ServiceCountdown.INTERVALS[which - 1]);
                    service.saveOilCountdown();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    /** The Cayenne watch's line, if it has one now. */
    private String cayenneLine() {
        if (service == null || !Catalog.porsche()) return null;
        return service.cayenne().notice(service.values().get("speed", LinkService.now()));
    }

    private void refreshNotice() {
        noticeAt = LinkService.now();
        if (service != null && !Catalog.porsche())
            service.values().put("normal", NormalStore.get(this).drivesLearned(), noticeAt);
        String n = NormalStore.get(this).notice(gaugeUnits());
        String cay = cayenneLine();
        String jeepLine = service == null ? "" : service.jeepAlertLine();
        if (Catalog.vehicle() == Vehicle.JEEP) {
            // one quiet note when a Maintenance item first turns due (see MaintSchedule.takeAlerts); gone after a minute or a tap
            String r = MaintStore.get(this).takeReminder();
            if (r != null) { maintNote = r; maintNoteAt = noticeAt; }
            if (maintNote != null && noticeAt - maintNoteAt > 60_000) maintNote = null;
        }
        String toolLine = service == null || Catalog.vehicle() != Vehicle.JEEP ? "" : service.tools().status();     // power run / brake test armed
        String line = !toolLine.isEmpty() ? toolLine : !jeepLine.isEmpty() ? jeepLine : !tabletLine.isEmpty() ? tabletLine : maintNote != null ? maintNote : cay != null ? cay : n == null ? "" : n;
        if (!line.equals(view.chrome.notice)) {
            view.chrome.notice = line;
            view.invalidate();
        }
    }

    /** The notice was tapped: dismiss it until the next drive, or open the list. */
    private void showNotice() {
        String n = view.chrome.notice;
        if (n.isEmpty()) return;
        if (service != null && n.equals(service.jeepAlertLine())) {
            new AlertDialog.Builder(this)
                    .setTitle("Jeep warning")
                    .setMessage(n + "\n\nThe dash works this out from the engine computer's readings and only reads them. "
                            + "It goes away by itself once the reading is back to normal.")
                    .setNegativeButton("Close", null)
                    .show();
            return;
        }
        if (n.equals(tabletLine)) {
            showTabletHeat();
            return;
        }
        if (n.equals(maintNote)) {
            maintNote = null;
            refreshNotice();
            startActivity(new Intent(this, MaintenanceActivity.class));
            return;
        }
        if (n.equals(cayenneLine())) {
            new AlertDialog.Builder(this)
                    .setTitle("Worth a look")
                    .setMessage(n + "\n\nThe dash noticed this from the engine computer's own readings. It is a hint "
                            + "of where to look, not a diagnosis. Dismiss hides it until the next drive.")
                    .setPositiveButton("Dismiss", (d, w) -> {
                        service.cayenne().dismiss(service.values().get("speed", LinkService.now()));
                        refreshNotice();
                    })
                    .setNegativeButton("Close", null)
                    .show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Reading out of the usual")
                .setMessage(n + "\n\nIt was outside its normal range on two drives in a row. Dismiss hides this until the "
                        + "next drive. Normal readings lists every reading and can accept the new figure as normal.")
                .setPositiveButton("Dismiss", (d, w) -> {
                    NormalStore.get(this).dismiss();
                    refreshNotice();
                })
                .setNeutralButton("Normal readings", (d, w) -> NormalDialog.show(this, gaugeUnits(), this::refreshNotice))
                .setNegativeButton("Close", null)
                .show();
    }

    private void pushActiveParams() {
        Layout l = view.layout();
        if (service != null && l != null) {
            Set<String> ids = l.activeParamIds();
            // Pull, 0-60 and the speedo check are worked out from the Jeep's speed, speed gauge or not.
            if (Motion.needsJeepSpeed(ids)) ids.add("speed");
            if (Motion.needsRpm(ids)) ids.add("rpm");            // the gear indicator
            Set<String> shown = l.activeParamIds();
            if (HoloFace.isHolo(look)) {
                // two-reading panels need both; the truck's wheels need road speed
                ids = HoloFace.withCompanions(ids);
                shown = HoloFace.withCompanions(shown);
            } else if (SilveradoFace.isSilveradoLook(look)) {
                ids = SilveradoFace.withPartners(look, ids);     // a tile with two readings (trims) gets both read
                shown = SilveradoFace.withPartners(look, shown);
            } else if ("p_watch".equals(look)) {
                ids = HoloFace.withWatchCompanions(ids);         // volts with intake air, the gear window's speed
                shown = HoloFace.withWatchCompanions(shown);
            }
            // the service adds what the fuel counter needs, and keeps it read while another screen is in front
            service.setDashGauges(shown);
            service.setActiveParams(ids);
        }
        syncTabletSensors();
        syncFeed();
    }

    // ---------------- the tablet's own sensors ----------------

    /**
     * The sensors run only while the dash is on screen and shows a value that needs them. Location is asked
     * for only when a GPS gauge is there, and only once.
     */
    /** A power run, brake test or the trail log was armed or turned off: the sensors and the read list follow. */
    private void toolsChanged() {
        if (service == null) return;
        service.refreshActive();
        syncTabletSensors();
        syncFeed();
        refreshNotice();
    }

    private void syncTabletSensors() {
        Layout l = view.layout();
        if (service == null || l == null) return;
        Set<String> ids = l.activeParamIds();
        boolean any = service.tools().needsSensors();
        for (String id : ids) {
            Param p = Catalog.byId(id);
            // fuel and timing pulled are worked out by LinkService from the car's readings
            if (p != null && p.tablet && !FuelUse.GAUGES.contains(id) && !TimingPulled.GAUGE.equals(id)
                    && !Catalog.SCREEN_MADE.contains(id)
                    // the Silverado's gear and TCC slip come from rpm against speed: no sensors for the default tiles
                    && !(Catalog.silverado() && (id.equals("gear") || id.equals(com.strickland.jeepdash.core.Gears.SLIP)))) any = true;
        }
        if (!any) {
            tablet.stop();
            return;
        }
        boolean gps = Motion.needsGps(ids) || service.tools().needsGps();
        if (gps && !asking && !askedLocation
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            askedLocation = true;
            asking = true;
            // Android 12 and later only offer precise location when approximate is asked for with it.
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 2);
        }
        tablet.setValues(service.values());
        tablet.setLink(service);
        tablet.start(this, gps);
    }

    /** Tablet values do not wait for the dongle: they go to the screen as they are worked out. */
    private void onTabletValues() {
        if (service != null && sweepStart == 0) view.setValues(service.values());
    }

    // ---------------- the Holo look: layers, the 3D truck, quality and heat ----------------

    /** Puts up the layers behind and over the gauges, the 3D truck (where Filament runs) and the frame clock. */
    @SuppressWarnings("deprecation")
    private void enterHolo() {
        if (holoOn) {
            applyQuality();
            return;
        }
        holoOn = true;
        backView = new HoloBackView(this, view, holoTheme);
        root.addView(backView, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        loop = new HoloLoop(view, holoState);
        loop.setDisplay(getWindowManager().getDefaultDisplay());
        applyFps();
        boolean crashedHere = prefs.getLong(SCENE_OFF, -1) == buildNumber();
        if (!crashedHere && SceneHost.available()) {
            try {
                sceneLive(true);
                scene = new SceneHost(this);
                stage = new HoloStage(this, feed, holoState, this::onModel);
                scene.view.setVisibility(View.GONE);
                root.addView(scene.view, 1, new FrameLayout.LayoutParams(1, 1));
                scene.setStage(stage);
                holoState.sceneOk = true;
            } catch (RuntimeException | UnsatisfiedLinkError e) {
                sceneLive(false);
                scene = null;
                stage = null;
                holoState.sceneOk = false;
                holoState.sceneNote = "3D view unavailable on this tablet";
            }
        } else {
            holoState.sceneOk = false;
            holoState.sceneNote = crashedHere ? "3D view off: it crashed on this tablet. It comes back with the next update"
                    : "3D view unavailable on this tablet";
        }
        // the screen at 60 Hz while this look is up: no frames wasted above the cap
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.preferredRefreshRate = 60f;
        getWindow().setAttributes(lp);
        applyQuality();
        if (started) loop.start();
    }

    private void exitHolo() {
        if (!holoOn) return;
        holoOn = false;
        if (loop != null) loop.stop();
        loop = null;
        view.setHoloLayers(null, null, null);
        for (View b : blooms) root.removeView(b);
        blooms = new HoloBloomView[0];
        if (backView != null) root.removeView(backView);
        backView = null;
        if (scene != null) {
            root.removeView(scene.view);
            scene.destroy();               // frees the GPU memory for the other looks
        }
        sceneLive(false);
        scene = null;
        stage = null;
        if (groundData != null) groundData.stop();
        GroundData.clear();
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.preferredRefreshRate = 0;
        getWindow().setAttributes(lp);
        syncFeed();
    }

    /** Marks (synchronously, so it is on disk before any native crash) whether the 3D view is running on screen. */
    private void sceneLive(boolean on) {
        if (on == prefs.getBoolean(SCENE_LIVE, false)) return;
        if (on) prefs.edit().putBoolean(SCENE_LIVE, true).commit();
        else prefs.edit().remove(SCENE_LIVE).commit();
    }

    /**
     * The Quality mode in force (the owner's, lowered by heat protection), the hologram effects, calm while
     * moving, and the truck's lean and lighting: applied to every layer.
     */
    private void applyQuality() {
        String chosen = QualityMode.pick(prefs.getString(HoloSettingsDialog.QUALITY, null));
        QualityMode base = QualityMode.of(HeatGuard.mode(chosen, heatCap));
        QualityMode q = GfxDebug.scene(base);
        com.strickland.jeepdash.scene.ModelStore.preferLite = GfxDebug.lite != null ? GfxDebug.lite
                : "Lite".equals(prefs.getString(MODEL_PREF, "Auto"));
        if ("1080p".equals(prefs.getString(RES_PREF, "Full")) && GfxDebug.scale == null && view.getWidth() > 1920) {
            // render the 3D view as if the screen were 1920 wide, then the screen scales it up; gauges stay sharp
            q = q.with(q.renderScale * 1920f / view.getWidth(), null, null, null, null, null);
        }
        boolean paused = heatCap >= HeatGuard.CAP_2D;
        holoState.mode = q;
        if (frameWatch != null && !benchRunning) frameWatch.context(look + " " + q.name + (heatCap > 0 ? " (heat cap " + heatCap + ")" : "")
                + " " + view.getWidth() + "x" + view.getHeight() + GfxDebug.describe()
                + (stage != null ? " | " + sceneInfo() : ""));
        holoState.fx = HoloEffects.of(GfxDebug.layers(base), prefs.getBoolean(HoloSettingsDialog.EFFECTS, true) && !paused, feed.calm());
        feed.setStrength(prefs.getFloat(HoloSettingsDialog.MOTION, 0.35f));
        feed.setCalm(prefs.getBoolean(HoloSettingsDialog.CALM, true), () -> ui.post(this::applyQuality));
        if (!holoOn) return;
        loop.setMode(q);
        if (scene != null) {
            scene.setQuality(q);
            stage.setMode(q);
            boolean drive = prefs.getBoolean(HoloSettingsDialog.DRIVE, false);
            holoState.dashCam = prefs.getBoolean(HoloSettingsDialog.DASH_CAM, false);
            stage.setClassic(prefs.getBoolean(HoloSettingsDialog.CLASSIC, false));          // before setDrive, so the scene is made once, with the right files
            int timeChoice = prefs.getInt(HoloSettingsDialog.HIGHWAY_TIME, 0);
            if (timeChoice != holoState.timeChoice) {
                holoState.timeChoice = timeChoice;
                scene.requestFrame();
            }
            boolean demo = prefs.getBoolean(HoloSettingsDialog.ROAD_DEMO, false);
            if (demo != holoState.roadDemo) {
                holoState.roadDemo = demo;
                scene.requestFrame();
            }
            if (drive != holoState.drive || drive != stage.drive()) {
                holoState.drive = drive;
                holoState.highway = false;
                holoState.sceneLight = 1;
                stage.setDrive(drive);
                view.setDriveStage(drive ? stage : null, holoState);
                // the Drive scene fills the screen behind every layer; the truck alone sits over the room's backdrop
                root.removeView(scene.view);
                root.addView(scene.view, drive ? 0 : 1, scene.view.getLayoutParams());
                // the Drive scene covers the whole screen with a solid picture: tell the compositor so it need not blend it
                scene.view.setOpaque(drive);
                if (backView != null) backView.invalidate();
                view.invalidate();
            }
            // Map ground (Jeep only): the Drive scene's truck on the real ground where the GPS says it is
            boolean mapGround = drive && prefs.getBoolean(GroundData.PREF, false) && Catalog.vehicle() == com.strickland.jeepdash.core.Vehicle.JEEP;
            if (mapGround) {
                if (groundData == null) groundData = new GroundData(this, () -> service);
                stage.setMapGround(groundData);
            } else {
                stage.setMapGround(null);
                if (groundData != null) groundData.stop();
                GroundData.clear();
            }
            stage.setExposure(prefs.getFloat(HoloSettingsDialog.LIGHT, 0));
            holoState.sceneOk = !paused;
            holoState.sceneNote = paused ? "3D paused: the tablet is too hot" : "";
            loop.setScene(paused ? null : scene);
            if (paused) scene.view.setVisibility(View.GONE);
            else onSceneRect(truckSpec());
        }
        // the bloom layers: one pass on High, two on Ultra, none on Power saver or with effects off
        int want = holoState.drive || !holoState.fx.bloom || !HoloBloomView.supported() ? 0 : holoState.fx.multiBloom ? 2 : 1;
        if (want != blooms.length) {
            for (View b : blooms) root.removeView(b);
            blooms = new HoloBloomView[want];
            for (int i = 0; i < want; i++) {
                float scale = i == 0 ? 0.5f : 0.25f;
                blooms[i] = new HoloBloomView(this, view, scale, i == 0 ? 6 : 10, i == 0 ? 150 : 110);
                int w = Math.max(1, Math.round(root.getWidth() * scale)), h = Math.max(1, Math.round(root.getHeight() * scale));
                root.addView(blooms[i], new FrameLayout.LayoutParams(w > 1 ? w : ViewGroup.LayoutParams.MATCH_PARENT,
                        h > 1 ? h : ViewGroup.LayoutParams.MATCH_PARENT));
            }
        }
        view.setHoloLayers(backView, blooms, loop);
        syncFeed();
    }

    private GaugeSpec truckSpec() {
        Layout l = view.layout();
        if (l != null) for (GaugeSpec g : l.gauges) if (g.type == GaugeType.TRUCK) return g;
        return null;
    }

    /** The 3D view sits over the truck's box, under the gauges. */
    @Override
    public void onSceneRect(GaugeSpec t) {
        if (scene == null) return;
        if (holoState.sceneOk && holoState.drive) {
            FrameLayout.LayoutParams full = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            if (scene.view.getLayoutParams() == null || scene.view.getLayoutParams().width != ViewGroup.LayoutParams.MATCH_PARENT)
                scene.view.setLayoutParams(full);
            scene.view.setVisibility(View.VISIBLE);
            return;
        }
        if (t == null || !holoState.sceneOk) {
            scene.view.setVisibility(View.GONE);
            return;
        }
        float d = getResources().getDisplayMetrics().density;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(t.w * d), Math.round(t.h * d));
        lp.leftMargin = Math.round(t.x * d);
        lp.topMargin = Math.round(t.y * d);
        scene.view.setLayoutParams(lp);
        scene.view.setVisibility(View.VISIBLE);
        // the bloom layers follow the screen's size
        for (HoloBloomView b : blooms) {
            ViewGroup.LayoutParams bl = b.getLayoutParams();
            int w = Math.round(root.getWidth() * b.scale()), h = Math.round(root.getHeight() * b.scale());
            if (w > 0 && (bl.width != w || bl.height != h)) {
                bl.width = w;
                bl.height = h;
                b.setLayoutParams(bl);
            }
        }
    }

    @Override
    public void onTruckTap() { if (stage != null) stage.spin(); }

    @Override
    public void onTruckDrag(float dxDp, float dyDp) { if (stage != null) stage.drag(dxDp, -dyDp); }

    @Override
    public void onTruckPinch(float ratio) { if (stage != null) stage.pinch(ratio); }

    @Override
    public void onTruckDoubleTap() { if (stage != null) stage.resetView(); }

    @Override
    public void onTruckHold() {
        if (stage != null && !stage.toggleOpen())
            Toast.makeText(this, "This truck model has no hood or liftgate that opens.", Toast.LENGTH_SHORT).show();
    }

    private void onModel(String summary, String error) {
        if (summary != null) modelFound = summary;
        if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        holoState.canOpen = stage != null && holoState.canOpen;
    }

    /** The truck's motion runs while the truck or a Body roll / pitch gauge is on screen. */
    private void syncFeed() {
        Layout l = view.layout();
        boolean want = started && l != null && (holoOn && truckSpec() != null
                || l.activeParamIds().contains("roll") || l.activeParamIds().contains("pitch")
                || (service != null && service.tools().trailOn()));       // the trail log records the dash's roll and pitch
        if (want && !feedOn) {
            feedOn = true;
            feed.start(this);
            if (!askedLocation && !asking && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                // GPS moves the truck when the tablet is not mounted
                askedLocation = true;
                asking = true;
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 2);
            }
        } else if (!want && feedOn) {
            stopFeed();
        } else if (want) {
            feed.retryGps(this);
        }
    }

    private void stopFeed() {
        if (!feedOn) return;
        feedOn = false;
        feed.stop();
    }

    private void showHoloSettings() {
        HoloSettingsDialog.show(this, prefs, modelFound, new HoloSettingsDialog.Actions() {
            @Override public void loadModel(String kind) { pickModel(kind); }
            @Override public void forgetModels() {
                for (String k : ModelStore.SLOTS) ModelStore.forget(DashActivity.this, k);
                ModelStore.setActive(DashActivity.this, ModelStore.AUTO);
                if (stage != null) stage.reload();
            }
            @Override public void modelChosen() {
                if (stage != null) stage.reload();
                applyQuality();
                showHoloSettings();
            }
            @Override public void hideTruck() {
                GaugeSpec t = truckSpec();
                Layout l = view.layout();
                if (t != null && l != null) {
                    l.remove(t.key);
                    saveLayout();
                }
            }
            @Override public void settingsChanged() { applyQuality(); }
        });
    }

    /** The Storage Access Framework's file picker, for a .glb on the tablet. */
    private void pickModel(String kind) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"model/gltf-binary", "application/octet-stream", "*/*"});
        try {
            pendingModelKind = kind;
            startActivityForResult(i, REQ_FULL);
        } catch (RuntimeException e) {
            showMessage("Load truck model", "This tablet has no file picker to open.");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (SaveCopy.onResult(this, request, result, data)) return;
        if (request == DriveShare.REQ_PICK) {
            if (result == RESULT_OK) {
                DriveShare.picked(this, data);
                showMessage("Auto-share", DriveShare.status(this));
            }
            return;
        }
        if (request != REQ_FULL && request != REQ_LITE || result != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final String kind = pendingModelKind == null ? QualityMode.FULL : pendingModelKind;
        Toast.makeText(this, "Copying the model onto the tablet...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String bad = ModelStore.importFrom(getApplicationContext(), uri, kind);
            runOnUiThread(() -> {
                if (bad != null) {
                    showMessage("Load truck model", bad);
                    return;
                }
                Toast.makeText(this, ModelStore.label(kind) + " model saved.", Toast.LENGTH_SHORT).show();
                // a freshly loaded model is the one to look at
                ModelStore.setActive(this, kind);
                if (stage != null) stage.reload();
                applyQuality();
            });
        }, "truck-import").start();
    }

    private void addTruck() {
        Layout l = view.layout();
        if (l == null || truckSpec() != null) return;
        GaugeSpec t = LayoutCodec.defaultFor(look, view.widthDp(), view.heightDp()).find("g3");
        int n = 1;
        while (l.find("g" + n) != null) n++;
        GaugeSpec g = new GaugeSpec("g" + n, "speed", GaugeType.TRUCK, t.x, t.y, t.w, t.h);
        l.add(g);
        saveLayout();
    }

    private void toggle(String key) {
        prefs.edit().putBoolean(key, !prefs.getBoolean(key, true)).apply();
        applyQuality();
    }

    /** The unit the tablet's temperature is said in: its gauge's, else the coolant gauge's, else °F. */
    private String tempUnit() {
        Map<String, String> u = gaugeUnits();
        String t = u.get("tablet_temp");
        if (t == null) t = u.get("coolant");
        return "°C".equals(t) ? "°C" : "°F";
    }

    /** The most recent crash Android remembers, with Share, so it can be sent for a fix. */
    private void showLastCrash() {
        String r = DashApp.latestCrash(this);
        if (r == null) {
            showMessage("Last crash report", "No crash on record. Android keeps a short history; it may have been cleared.");
            return;
        }
        android.widget.TextView text = new android.widget.TextView(this);
        text.setText(r);
        text.setTextIsSelectable(true);
        text.setTextSize(11);
        text.setTypeface(android.graphics.Typeface.MONOSPACE);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad, pad, pad);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(text);
        new AlertDialog.Builder(this)
                .setTitle("Last crash report")
                .setView(scroll)
                .setPositiveButton("Share", (d, w) -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND)
                        .setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Jeep Dash crash report")
                        .putExtra(Intent.EXTRA_TEXT, r), "Send the crash report")))
                .setNegativeButton("Close", null)
                .show();
    }

    /** A finished power run, brake test or trail log: its result card, once, with a button to send the saved file. */
    private void showToolCard() {
        if (service == null) return;
        final DriveTools.Card c = service.tools().takeCard();
        if (c == null) return;
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(c.title).setMessage(c.text).setPositiveButton("OK", null);
        if (c.file != null) b.setNeutralButton("Share", (d, w) -> DriveLogStore.share(this, c.file, c.title));
        b.show();
    }

    /** Once a second while the dash is up: the tablet's heat and battery, from the link service's watch. */
    private void everySecond() {
        ui.postDelayed(everySecond, 1000);
        showToolCard();
        TabletHealth th = service == null ? null : service.tablet();
        if (th == null) return;
        TabletWatch w = th.watch;
        view.setHeat(w.heat());
        String line = w.alert() == TabletWatch.OK ? "" : w.message(tempUnit());
        if (!line.equals(tabletLine)) {
            boolean rose = !line.isEmpty();
            tabletLine = line;
            refreshNotice();
            if (rose) Toast.makeText(this, line, Toast.LENGTH_LONG).show();
        }
        int cap = w.guard.cap();
        if (cap != heatCap) {
            boolean down = cap > heatCap;
            heatCap = cap;
            if (holoOn) {
                applyQuality();
                String chosen = QualityMode.pick(prefs.getString(HoloSettingsDialog.QUALITY, null));
                String now = HeatGuard.mode(chosen, cap);
                Toast.makeText(this, down ? (cap >= HeatGuard.CAP_2D ? "Tablet very hot: 3D paused, plain gauges for now"
                        : "Tablet warm: quality lowered to " + now) : "Tablet cool again: quality back to " + now, Toast.LENGTH_LONG).show();
            }
        }
    }

    /** The heat icon (or a tablet alert) was tapped: how hot, how charged, and what the protection is doing. */
    private void showTabletHeat() {
        TabletHealth th = service == null ? null : service.tablet();
        if (th == null) return;
        String protect = !prefs.getBoolean(TabletHealth.PREF_PROTECT, true) ? "Heat protection is off."
                : heatCap == HeatGuard.CAP_NONE ? "Heat protection: nothing lowered."
                : heatCap >= HeatGuard.CAP_2D ? "Heat protection: the 3D view is paused until the tablet has been cool for 2 minutes."
                : "Heat protection: the Holo look runs at " + HeatGuard.mode(prefs.getString(HoloSettingsDialog.QUALITY, null), heatCap)
                        + " until the tablet has been cool for 2 minutes.";
        showMessage("Tablet heat and battery", th.watch.summary(tempUnit()) + "\n\n" + protect);
    }

    // ---------------- look and layout ----------------

    @Override
    public void onDashSize(float wDp, float hDp) {
        loadLayout();
        if (sweepPending) {
            sweepPending = false;
            sweepStart = LinkService.now();
            view.postOnAnimation(this::sweepFrame);
        }
    }

    /** Start-up self-test: every gauge runs to the top of its scale and back, then real readings take over. */
    private void sweepFrame() {
        long now = LinkService.now();
        float t = (now - sweepStart) / 1600f;
        if (t >= 1) {
            sweepStart = 0;
            return;
        }
        double up = Math.sin(Math.PI * t);
        for (Param p : Catalog.all()) sweepValues.put(p.id, p.min + (p.max - p.min) * up, now);
        view.setValues(sweepValues);
        view.postOnAnimation(this::sweepFrame);
    }

    private void loadLayout() {
        if (view.widthDp() <= 0) return;
        view.setLayout(LayoutCodec.decode(prefs.getString(layoutKey(), null), look, view.widthDp(), view.heightDp()));
        pushActiveParams();
    }

    private void saveLayout() {
        Layout l = view.layout();
        if (l == null) return;
        prefs.edit().putString(layoutKey(), LayoutCodec.encode(l)).putString("temp_unit", tempUnit()).apply();
        pushActiveParams();
        view.invalidate();
    }

    private void switchLook() {
        if (HoloFace.isHolo(look)) {
            view.chrome.editing = false;
            view.dematerializeAll(this::switchNow);
            return;
        }
        switchNow();
    }

    /** Silverado: a swipe sideways goes between the Grid and the List (XP and Retro come from Switch look). */
    private void swipeLook() {
        if (!SilveradoFace.isSilveradoLook(look)) return;
        view.chrome.editing = false;
        look = SilveradoFace.otherShape(look);
        prefs.edit().putString(lookKey(), look).apply();
        view.chrome.tab = "gauges";
        applyLook();
        loadLayout();
    }

    /** Silverado tile held: the same settings screen a tap opens while editing, to swap what the tile shows. */
    @Override
    public void onGaugeHold(String key) {
        Layout l = view.layout();
        GaugeSpec g = l == null ? null : l.find(key);
        if (g != null) GaugeSettingsDialog.show(this, l, g, look, this::saveLayout);
    }

    private void switchNow() {
        view.chrome.editing = false;
        look = nextLook();
        prefs.edit().putString(lookKey(), look).apply();
        view.chrome.tab = "gauges";
        applyLook();
        loadLayout();
    }

    @Override
    public void onDashAction(String action) {
        switch (action) {
            case "switch": switchLook(); break;
            case "watch_detail":
                if (watchTheme != null) {
                    watchTheme.cycleDetail();
                    view.invalidate();
                }
                break;
            case "tab:gauges": view.chrome.tab = "gauges"; view.invalidate(); break;
            case "tab:viz": openVisualizer(); break;
            case "logs": showLogs(); break;
            case "mark":
                if (service != null && service.mark())
                    Toast.makeText(this, "Marked. Keeping 30 s before and after, ten readings a second; it goes in Drive logs.", Toast.LENGTH_LONG).show();
                else Toast.makeText(this, "Not linked to the truck: nothing to mark.", Toast.LENGTH_SHORT).show();
                break;
            case "edit":
                view.chrome.tab = "gauges";
                view.chrome.editing = true;
                view.invalidate();
                Toast.makeText(this, "Drag a gauge to move it. Drag its corner to resize. Tap it for settings.", Toast.LENGTH_LONG).show();
                break;
            case "done":
                view.chrome.editing = false;
                saveLayout();
                break;
            case "snap":
                view.chrome.snap = !view.chrome.snap;
                prefs.edit().putBoolean("snap", view.chrome.snap).apply();
                view.invalidate();
                break;
            case "add": addGauge(); break;
            case "menu": showMenu(); break;
            case "jeep_center": openJeepCenter(); break;
            case "status": showStatus(); break;
            case "notice": showNotice(); break;
            case "music":
                view.chrome.musicOpen = !view.chrome.musicOpen;
                view.invalidate();
                break;
            case "music:prev": music.transport(-1); break;
            case "music:play": music.transport(0); break;
            case "music:next": music.transport(1); break;
            case "music:window": music.windowTap(); break;
            case "music:extra0": music.extra(0); break;
            case "music:extra1": music.extra(1); break;
            case "music:extra2": music.extra(2); break;
            case "music:extra3": music.extra(3); break;
            case "heat": showTabletHeat(); break;
            case "codes": if (service != null) CodesDialog.show(this, service); break;
            case "swipe:next": case "swipe:prev": swipeLook(); break;
            default: break;
        }
    }

    /** The visualizer is its own screen with its own app icon; this brings it up from the dash. */
    // ---- two fingers swiped up anywhere on the dash open the Sound hub (Jeep and Cayenne) ----

    private float swipeStartY = -1, swipeStartSpread;
    private boolean swipeFired;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (Catalog.vehicle() != Vehicle.SILVERADO) watchSoundSwipe(e);
        return super.dispatchTouchEvent(e);
    }

    private static float spreadOf(android.view.MotionEvent e) {
        return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
    }

    /** Only watches; the touches still go to the dash, so a pinch (fingers moving apart) is left alone. */
    private void watchSoundSwipe(android.view.MotionEvent e) {
        int action = e.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() == 2) {
            swipeStartY = (e.getY(0) + e.getY(1)) / 2;
            swipeStartSpread = spreadOf(e);
            swipeFired = false;
        } else if (action == android.view.MotionEvent.ACTION_MOVE && e.getPointerCount() == 2
                && swipeStartY >= 0 && !swipeFired) {
            float d = getResources().getDisplayMetrics().density;
            float y = (e.getY(0) + e.getY(1)) / 2;
            if (swipeStartY - y > 120 * d && Math.abs(spreadOf(e) - swipeStartSpread) < 60 * d) {
                swipeFired = true;
                startActivity(new Intent(this, SoundActivity.class));
            }
        } else if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL
                || action == android.view.MotionEvent.ACTION_POINTER_UP) {
            swipeStartY = -1;
        }
    }

    private void openVisualizer() {
        startActivity(new Intent(this, VisualizerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    @Override
    public void onGaugeTap(String key) {
        Layout l = view.layout();
        GaugeSpec g = l == null ? null : l.find(key);
        if (g != null && g.type == GaugeType.TRUCK) showHoloSettings();
        else if (g != null && g.isMap()) showMapGauge(l, g);
        else if (g != null) GaugeSettingsDialog.show(this, l, g, look, this::saveLayout);
    }

    @Override
    public void onLayoutEdited() { saveLayout(); }

    /** The Jeep can add a map as well as a value gauge (EDIT, + GAUGE). */
    private void addGauge() {
        Layout l = view.layout();
        if (l == null) return;
        if (Catalog.vehicle() != Vehicle.JEEP) { addValueGauge(); return; }
        final String[] items = {"A value gauge", "Map, follow with heading up", "Map, follow with north up"};
        new AlertDialog.Builder(this).setTitle("Add").setItems(items, (d, which) -> {
            if (which == 0) { addValueGauge(); return; }
            Layout cur = view.layout();
            if (cur == null) return;
            int n = 1;
            while (cur.find("g" + n) != null) n++;
            float w = Math.min(380, view.widthDp() * 0.4f), h = Math.min(300, view.heightDp() * 0.5f);
            GaugeSpec g = new GaugeSpec("g" + n, which == 1 ? GaugeSpec.MAP_HEADING_UP : GaugeSpec.MAP_NORTH_UP, GaugeType.MAP,
                    view.widthDp() / 2 - w / 2, view.heightDp() / 2 - h / 2, w, h);
            cur.add(g);
            saveLayout();
        }).setNegativeButton("Cancel", null).show();
    }

    /** A map gauge's own settings: heading up or north up, or delete it. */
    private void showMapGauge(final Layout l, final GaugeSpec g) {
        final String[] items = {"Follow, heading up", "Follow, north up", "Delete this map"};
        new AlertDialog.Builder(this).setTitle("Map gauge").setItems(items, (d, which) -> {
            if (which == 2) l.remove(g.key);
            else g.paramId = which == 0 ? GaugeSpec.MAP_HEADING_UP : GaugeSpec.MAP_NORTH_UP;
            saveLayout();
        }).setNegativeButton("Close", null).show();
    }

    private void addValueGauge() {
        Layout l = view.layout();
        if (l == null) return;
        int n = 1;
        while (l.find("g" + n) != null) n++;
        String param = "rpm";
        for (Param p : Catalog.all()) {
            if (!l.activeParamIds().contains(p.id)) { param = p.id; break; }
        }
        boolean holo = HoloFace.isHolo(look);
        boolean tile = SilveradoFace.isSilveradoLook(look);
        GaugeSpec g = tile
                ? new GaugeSpec("g" + n, param, GaugeType.DIGITAL, view.widthDp() / 2 - 80, view.heightDp() / 2 - 45, 160, 90)
                : holo
                ? new GaugeSpec("g" + n, param, GaugeType.DIGITAL, view.widthDp() / 2 - 92, view.heightDp() * 0.82f, 184, 50)
                : new GaugeSpec("g" + n, param, GaugeType.DIAL, view.widthDp() / 2 - 130, view.heightDp() / 2 - 130, 260, 260);
        if (holo) g.depth = 1;
        l.add(g);
        saveLayout();
        GaugeSettingsDialog.show(this, l, g, look, this::saveLayout);
    }

    private void showLogs() {
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {                     // hundreds of files to look up: not on the screen's thread
            final List<Uri> logs = DriveLogStore.list(app);
            final java.util.Map<String, com.strickland.jeepdash.core.CenterLogs.Entry> all = new java.util.HashMap<>();
            for (com.strickland.jeepdash.core.CenterLogs.Entry e : DriveLogStore.listAll(app)) all.put(e.where, e);
            final String[] names = new String[logs.size() + 1];
            names[0] = "Send all unsent logs (share sheet, pick Drive)";
            for (int i = 1; i < names.length; i++) {
                com.strickland.jeepdash.core.CenterLogs.Entry e = all.get(logs.get(i - 1).toString());
                names[i] = e == null ? DriveLogStore.label(app, logs.get(i - 1)) : e.name + "  (" + Math.max(1, e.size / 1024) + " KB)";
            }
            ui.post(() -> { if (!isFinishing() && !isDestroyed()) showLogs(logs, names); });
        }, "drive-log-list").start();
    }

    private void showLogs(List<Uri> logs, String[] names) {
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(logs.isEmpty() ? "Drive logs" : "Drive logs: tap one to share")
                .setNeutralButton("Auto-share" + (DriveShare.on(this) ? " (on)" : ""), (dlg, w) -> showAutoShare())
                .setPositiveButton("Performance log", (dlg, w) -> savePerformanceLog())
                .setNegativeButton("Close", null);
        if (logs.isEmpty()) {
            b.setMessage("No drives saved yet. A log starts by itself when the engine computer answers, and is kept in Downloads/JeepDash on this tablet.");
        } else {
            b.setItems(names, (dlg, which) -> {
                try {
                    if (which == 0) {
                        Intent all = DriveShare.unsentIntent(this);
                        if (all == null) showMessage("Drive logs", "Nothing waiting: every log has been sent.");
                        else startActivity(all);
                        return;
                    }
                    DriveLogStore.share(this, logs.get(which - 1));
                } catch (RuntimeException e) {
                    showMessage("Drive logs", "Could not open the share sheet. The file is in Downloads/JeepDash.");
                }
            });
        }
        b.show();
    }

    /**
     * Saves the app's diagnostics log (3D dash frame times every 10 s, graphics test results, errors) next to the
     * drive logs, where Auto-share sends it, and opens the share sheet. Drive the dash a few minutes first.
     */
    private void savePerformanceLog() { savePerformanceLog("jeepdash-perf-", true); }

    private void savePerformanceLog(String prefix, boolean openShare) {
        int build = 0;
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            build = (int) (android.os.Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode);
        } catch (Exception ignored) { }
        String head = "device: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + ", Android "
                + android.os.Build.VERSION.RELEASE + ", look " + look + ", quality " + QualityMode.pick(prefs.getString(HoloSettingsDialog.QUALITY, null)) + "\n";
        String body = head + Diag.LOG.export(build, null, com.strickland.jeepdash.core.DiagLog.INFO, null, 400000);
        String name = prefix + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                .format(new java.util.Date()) + ".txt";
        Uri uri = DriveLogStore.saveText(this, name, body);
        if (uri == null) {
            showMessage("Performance log", "Could not save the file on this tablet.");
            return;
        }
        DriveShare.kick(this);
        if (openShare) DriveLogStore.shareText(this, uri, "Jeep Dash performance log");
    }

    /** Auto-share: pick a Google Drive folder once and each finished log (drive, MARK, engine-stopped) goes there. */
    private void showAutoShare() {
        boolean on = DriveShare.on(this);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Auto-share drive logs")
                .setMessage("Each finished log (drives, MARK and engine-stopped captures) is copied to a folder you pick, "
                        + "such as a Google Drive folder, so you do not have to send it. Tap Pick folder, open the menu "
                        + "(three lines, top left), choose Drive, open or make a folder and tap Use this folder. "
                        + "Not the tablet's own storage. If the picker says it could not create a folder, make the folder in the Drive app "
                        + "first and pick that existing folder. Only the file is sent, named by date and time.\n\nSends on: "
                        + (DriveShare.wifiOnly(this) ? "Wi-Fi only" : "any connection")
                        + "\nFolder: " + (!on ? "none" : DriveShare.onDrive(this) ? "Google Drive" : "NOT Drive (change it)")
                        + "\nStatus: " + DriveShare.status(this))
                .setPositiveButton(on ? "Change folder" : "Pick folder", (dlg, w) -> {
                    try {
                        startActivityForResult(DriveShare.pickIntent(), DriveShare.REQ_PICK);
                    } catch (RuntimeException e) {
                        showMessage("Auto-share", "This tablet has no folder picker.");
                    }
                })
                .setNegativeButton(DriveShare.wifiOnly(this) ? "Any connection" : "Wi-Fi only", (dlg, w) -> {
                    DriveShare.setWifiOnly(this, !DriveShare.wifiOnly(this));
                    DriveShare.kick(this);
                    showAutoShare();
                });
        if (on) {
            b.setNeutralButton("Test now", (dlg, w) -> new Thread(() -> {
                final String res = DriveShare.test(getApplicationContext());
                runOnUiThread(() -> showMessage("Auto-share test", res));
            }, "share-test").start());
        }
        b.show();
        if (on) DriveShare.kick(this);
    }

    private void showMessage(String title, String message) {
        HoloDialogs.show(HoloDialogs.builder(this, holoOn).setTitle(title).setMessage(message).setPositiveButton("OK", null),
                holoOn, holoState.fx.animateMs > 0);
    }

    private void showStatus() {
        if (view.chrome.status == LinkService.Status.NO_PERMISSION) {
            if (!hasBluetooth() && shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)) {
                askPermissions();
            } else {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                } catch (RuntimeException ignored) { }
            }
            return;
        }
        String d = view.chrome.detail;
        String line = LinkService.statusLine(view.chrome.status);
        showMessage("Dongle link", d.isEmpty() ? line + ". About " + view.chrome.readsPerSec + " readings per second." : d);
    }

    /** The music app changed (or access did): the window's lines and play/pause follow. */
    private void onMusic() {
        boolean a = music.access(), on = music.hasSession();
        String t = music.title(), r = music.artist();
        view.chrome.musicTitle = NowPlaying.titleLine(a, on, t, r, 60);
        view.chrome.musicArtist = NowPlaying.artistLine(a, on, t, r, 60);
        view.chrome.musicPlaying = music.playing();
        view.chrome.musicExtras = music.extraIcons();
        view.invalidate();
    }

    // ---------------- the menu: groups, then their entries (core DashMenu) ----------------

    private DashMenu.State menuState() {
        DashMenu.State s = new DashMenu.State();
        s.vehicle = Catalog.vehicle();
        s.look = look;
        s.nextLook = lookName(nextLook());
        s.linked = service != null;
        s.codes = service != null && service.codesAvailable();
        s.fastAvailable = service != null && service.fastRefreshAvailable();
        s.recordAll = service != null && service.recordAll();
        s.stallAvailable = service != null && service.stallWatchAvailable();
        s.stallOn = service != null && service.stallWatchOn();
        if (service != null && (s.vehicle == Vehicle.JEEP || s.vehicle == Vehicle.PORSCHE)) {
            DriveTools dt = service.tools();
            s.powerLine = dt.powerArmed() ? "Power run: ARMED (tap for weight, or to disarm)"
                    : String.format(java.util.Locale.US, "Power run (flat road, %.0f to %.0f mph; weight %,.0f lb; tap to set and arm)",
                    dt.power.startMph(), dt.power.endMph(), dt.power.massLb());
            s.brakeLine = dt.brakeArmed() ? "Brake test: ARMED (tap to disarm)" : "Brake test (30 mph to a stop, tablet accelerometer; tap to arm)";
        }
        s.trailOn = service != null && service.tools().trailOn();
        if (s.vehicle == Vehicle.JEEP) s.maintLine = MaintStore.get(this).oilLine();
        if (s.vehicle == Vehicle.PORSCHE && service != null) s.serviceLine = service.oilCountdown().label();
        if (s.fastAvailable) {
            PollRunner.Fast f = service.fastRefresh();
            s.fast = f == PollRunner.Fast.ON ? "on" : f == PollRunner.Fast.OFF ? "off" : "backed_off";
        }
        s.xpScheme = prefs.getString("xp_scheme", "Blue");
        s.xpMode = prefs.getString("xp_mode", NightHours.AUTO);
        s.jeepBacklight = prefs.getString("jeep_backlight", "White");
        s.musicButton = view.chrome.music;
        if (service != null) s.volume = service.volumeFollowsSpeed().name();
        s.autoStart = prefs.getString(AutoStartReceiver.DEVICE, null) == null ? null
                : prefs.getString(AutoStartReceiver.NAME, "on");
        s.kindleBoard = KindleServer.get(this).wanted();
        s.speedCorrectionPct = service != null ? service.speedCorrection()
                : prefs.getFloat(Catalog.vehicle().key("speed_corr"), 0);
        s.canEdit = view.chrome.canEdit;
        s.snap = view.chrome.snap;
        s.normalProgress = NormalStore.get(this).progress(System.currentTimeMillis());
        ValueScan scan = service != null && service.scanRunning() ? service.scan() : null;
        s.scanProgress = scan == null ? null : scan.progress();
        Layout l = view.layout();
        s.hasTruck = false;
        if (l != null) for (GaugeSpec g : l.gauges) s.hasTruck |= g.type == GaugeType.TRUCK;
        s.truckMotion = HoloSettingsDialog.motionLabel(prefs.getFloat(HoloSettingsDialog.MOTION, 0.35f));
        s.fpsChoice = prefs.getString(FPS_PREF, "Auto");
        s.modelDetail = prefs.getString(MODEL_PREF, "Auto");
        s.resChoice = prefs.getString(RES_PREF, "Full");
        s.quality = QualityMode.pick(prefs.getString(HoloSettingsDialog.QUALITY, null));
        s.effects = prefs.getBoolean(HoloSettingsDialog.EFFECTS, true);
        s.calm = prefs.getBoolean(HoloSettingsDialog.CALM, true);
        s.heatProtect = prefs.getBoolean(TabletHealth.PREF_PROTECT, true);
        return s;
    }

    private void showMenu() {
        final List<DashMenu.Group> groups = DashMenu.build(menuState());
        String[] titles = new String[groups.size()];
        for (int i = 0; i < titles.length; i++) titles[i] = groups.get(i).title;
        HoloDialogs.show(HoloDialogs.builder(this, holoOn)
                .setTitle(Catalog.vehicle().title + "  (build " + buildNumber() + ")")
                .setItems(titles, (dlg, which) -> {
                    if (groups.get(which).direct()) runEntry(groups.get(which).entries.get(0).id);      // the Jeep Center opens at once
                    else showGroup(groups.get(which));
                })
                .setNegativeButton("Close", null), holoOn, holoState.fx.animateMs > 0);
    }

    /** The master screen for everything that is not a dash gauge (also opened by a long press on the menu button). */
    private void openJeepCenter() { startActivity(new Intent(this, JeepCenterActivity.class)); }

    private void showGroup(DashMenu.Group g) {
        String[] labels = new String[g.entries.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = g.entries.get(i).label;
        HoloDialogs.show(HoloDialogs.builder(this, holoOn)
                .setTitle(g.title)
                .setItems(labels, (dlg, which) -> runEntry(g.entries.get(which).id))
                .setNegativeButton("Back", (dlg, which) -> showMenu()), holoOn, holoState.fx.animateMs > 0);
    }

    /** Hot stall watch: tap to turn on (with what it does), or see its status and turn it off. Reads only. */
    private void stallWatchDialog() {
        if (service == null) return;
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this).setTitle("Hot stall watch");
        if (service.stallWatchOn()) {
            b.setMessage("On: " + service.stallWatchStatus()
                    + "\n\nReading only RPM, speed, volts, manifold, throttle, timing, both fuel trims, coolant, intake air and idle steps. "
                    + "Gauges for anything else stay blank until you turn this off.")
                    .setPositiveButton("Turn off", (d, w) -> service.setStallWatch(false))
                    .setNegativeButton("Close", null);
        } else {
            b.setMessage("Reads only a few values, fast, once the engine is warm. If RPM drops, volts dip or fuel trim jumps "
                    + "it saves a capture (30 s either side, with the drive logs) and says whether it looks like the crank sensor, "
                    + "battery cables or fuel. Writes nothing to the engine computer.")
                    .setPositiveButton("Turn on", (d, w) -> service.setStallWatch(true))
                    .setNegativeButton("Cancel", null);
        }
        b.show();
    }

    private void runEntry(String id) {
        switch (id) {
            case DashMenu.JEEP_CENTER: openJeepCenter(); break;
            case DashMenu.VEHICLE: confirmVehicle(); break;
            case DashMenu.FAST:
                if (service != null) service.setFastRefresh(service.fastRefresh() != PollRunner.Fast.ON);
                break;
            case DashMenu.STALL_WATCH: stallWatchDialog(); break;
            case DashMenu.RECORD_ALL:
                if (service != null) service.setRecordAll(!service.recordAll());
                break;
            case DashMenu.SPEED_CORRECTION: chooseSpeedCorrection(); break;
            case DashMenu.SERVICE: chooseService(); break;
            case DashMenu.MAINT: startActivity(new Intent(this, MaintenanceActivity.class)); break;
            case DashMenu.LAB_SCREEN: startActivity(new Intent(this, LabActivity.class)); break;
            case DashMenu.SETTINGS_SCREEN: startActivity(new Intent(this, SettingsActivity.class)); break;
            case DashMenu.BLUETOOTH: openBluetoothSettings(); break;
            case DashMenu.LINK_LOG: shareLinkLog(); break;
            case DashMenu.EDIT: onDashAction("edit"); break;
            case DashMenu.ADD: addGauge(); break;
            case DashMenu.SNAP: onDashAction("snap"); break;
            case DashMenu.RESET: confirmReset(); break;
            case DashMenu.SWITCH_LOOK: switchLook(); break;
            case DashMenu.XP_SCHEME:
                pick("Window colour", XpTheme.SCHEMES, prefs.getString("xp_scheme", "Blue"), v -> {
                    prefs.edit().putString("xp_scheme", v).apply();
                    xp.setScheme(v);
                });
                break;
            case DashMenu.XP_MODE:
                pick("Brightness (Auto: light sensor, else sunset and sunrise)", MODE_LABELS,
                        NightHours.label(prefs.getString("xp_mode", NightHours.AUTO)), v -> {
                    String m = NightHours.fromLabel(v);
                    if (m == null) return;
                    prefs.edit().putString("xp_mode", m).apply();
                    xp.setMode(m);
                    syncNight();
                });
                break;
            case DashMenu.JEEP_BACKLIGHT:
                pick("Backlight", JeepTheme.BACKLIGHTS, prefs.getString("jeep_backlight", "White"), v -> {
                    prefs.edit().putString("jeep_backlight", v).apply();
                    jeep.setBacklight(v);
                });
                break;
            case DashMenu.MUSIC_BUTTON: chooseMusicButton(); break;
            case DashMenu.VOLUME: chooseVolume(); break;
            case DashMenu.VISUALIZER: openVisualizer(); break;
            case DashMenu.SOUND: startActivity(new Intent(this, SoundActivity.class)); break;
            case DashMenu.PLAYER: startActivity(new Intent(this, PlayerActivity.class)); break;
            case DashMenu.FUEL: FuelDialog.show(this, this::pushActiveParams); break;
            case DashMenu.CODES: if (service != null) CodesDialog.show(this, service); break;
            case DashMenu.LOGS: showLogs(); break;
            case DashMenu.NORMAL: NormalDialog.show(this, gaugeUnits(), this::refreshNotice); break;
            case DashMenu.SCAN: if (service != null) ScanDialog.show(this, service); break;
            case DashMenu.CABLE_TEST: startActivity(new Intent(this, CableTestActivity.class)); break;
            case DashMenu.CROSS: if (service != null) CrossCheckDialog.show(this, service); break;
            case DashMenu.FLASH_CHECK: if (service != null) FlashCheckDialog.show(this, service); break;
            case DashMenu.POWER_RUN:
                if (service != null) DriveToolsDialog.power(this, service.tools(), this::toolsChanged);
                break;
            case DashMenu.BRAKE_TEST:
                if (service != null) DriveToolsDialog.brake(this, service.tools(), this::toolsChanged);
                break;
            case DashMenu.TRAIL:
                if (service != null) {
                    boolean on = !service.tools().trailOn();
                    service.tools().setTrail(on);
                    toolsChanged();
                    Toast.makeText(this, on ? "Trail log recording: GPS track, altitude, grade, roll and pitch. Turn it off here to save the GPX." : "Trail log stopped", Toast.LENGTH_LONG).show();
                }
                break;
            case DashMenu.FULL_TEST: if (service != null) TruckTestDialog.show(this, service); break;
            case DashMenu.FIND_LINK: if (service != null) TruckLinkDialog.show(this, service); break;
            case DashMenu.SCAN_GM: if (service != null) GmScanDialog.show(this, service); break;
            case DashMenu.TESTS: startActivity(new Intent(this, EngineTestsActivity.class)); break;
            case DashMenu.LINK_REPORT: LinkReportActivity.open(this); break;
            case DashMenu.DRIVE_REPORT: startActivity(new Intent(this, DriveReportActivity.class)); break;
            case DashMenu.LISTEN: startActivity(new Intent(this, ListenActivity.class)); break;
            case DashMenu.PROBE: startActivity(new Intent(this, ProbeActivity.class)); break;
            case DashMenu.TUNE_LOG:
                if (LinkService.tunePaused()) showMessage("Tune log", LinkService.PAUSED_DETAIL);
                else startActivity(new Intent(this, TuneLogActivity.class));
                break;
            case DashMenu.AUTO_START: chooseAutoStart(); break;
            case DashMenu.KINDLE: KindleDialog.show(this); break;
            case DashMenu.UPDATE: UpdateChecker.check(this, buildNumber(), true); break;
            case DashMenu.CRASH: showLastCrash(); break;
            case DashMenu.TRUCK: showHoloSettings(); break;
            case DashMenu.ADD_TRUCK: addTruck(); break;
            case DashMenu.QUALITY:
                pick("Quality mode", QualityMode.MODES, QualityMode.pick(prefs.getString(HoloSettingsDialog.QUALITY, null)), v -> {
                    prefs.edit().putString(HoloSettingsDialog.QUALITY, v).apply();
                    applyQuality();
                });
                break;
            case DashMenu.MODEL_DETAIL:
                pick("3D truck detail", new String[]{"Auto", "Lite"}, prefs.getString(MODEL_PREF, "Auto"), v -> {
                    prefs.edit().putString(MODEL_PREF, v).apply();
                    applyQuality();
                });
                break;
            case DashMenu.RES:
                pick("3D resolution", new String[]{"Full", "1080p"}, prefs.getString(RES_PREF, "Full"), v -> {
                    prefs.edit().putString(RES_PREF, v).apply();
                    applyQuality();
                });
                break;
            case DashMenu.PROFILE: benchmark(); break;
            case DashMenu.GFX_TOGGLES: showGfxToggles(); break;
            case DashMenu.GFX_SCALE: showGfxScale(); break;
            case DashMenu.FPS: {
                final int max = displayMaxHz();
                final String[] ch = {"Auto", "Max (" + max + ")", "60", "30"};
                String cur = prefs.getString(FPS_PREF, "Auto");
                pick("Frame rate", ch, "Max".equals(cur) ? ch[1] : cur, v -> {
                    prefs.edit().putString(FPS_PREF, v.startsWith("Max") ? "Max" : v).apply();
                    applyFps();
                });
                break;
            }
            case DashMenu.EFFECTS: toggle(HoloSettingsDialog.EFFECTS); break;
            case DashMenu.CALM: toggle(HoloSettingsDialog.CALM); break;
            case DashMenu.HEAT: toggle(TabletHealth.PREF_PROTECT); break;
            case SettingsModel.AUTO_SHARE: showAutoShare(); break;
            default: break;
        }
    }

    private static final String FPS_PREF = "holo_fps", RES_PREF = "holo_res", MODEL_PREF = "holo_model";
    private boolean benchRunning;

    private static final class Step {
        final String phase, label;
        final Runnable apply;
        boolean waitModel;                  // measure only once the truck file on show has finished loading
        Step(String phase, String label, Runnable apply) { this.phase = phase; this.label = label; this.apply = apply; }
    }

    private void layers(boolean no3d, boolean noGlow, boolean noBack) {
        if (scene != null) {
            scene.view.setVisibility(no3d ? View.GONE : View.VISIBLE);
            loop.setScene(no3d || !holoState.sceneOk ? null : scene);
        }
        for (View b : blooms) b.setVisibility(noGlow ? View.GONE : View.VISIBLE);
        if (backView != null) backView.setVisibility(noBack ? View.INVISIBLE : View.VISIBLE);
    }

    /**
     * The benchmark and stress test: the same scripted run every time, so results compare before and after a change.
     * Phases: LAYERS (what each layer costs), FEATURES (each render feature off in turn), RATE (the three frame-rate
     * caps), STRESS (Ultra with the render scale stepped up until the frame rate falls over). Each step holds the 3D
     * view drawing every frame for 8 s (2 s settle, 6 s measured). The score is the average frames a second of the
     * two baseline steps. Everything goes to the graphics log and a jeepdash-bench file that Auto-share sends.
     */
    private void benchmark() {
        if (!holoOn || frameWatch == null || benchRunning) {
            Toast.makeText(this, benchRunning ? "Already running." : "The benchmark needs the Holo look.", Toast.LENGTH_SHORT).show();
            return;
        }
        benchRunning = true;
        GfxDebug.reset();
        final java.util.List<Step> steps = new java.util.ArrayList<>();
        steps.add(new Step("LAYERS", "all layers (baseline)", () -> layers(false, false, false)));
        steps.add(new Step("LAYERS", "no 3D truck", () -> layers(true, false, false)));
        steps.add(new Step("LAYERS", "no glow layers", () -> layers(false, true, false)));
        steps.add(new Step("LAYERS", "no 3D and no glow", () -> layers(true, true, false)));
        steps.add(new Step("LAYERS", "no back layer", () -> layers(false, false, true)));
        final Runnable base = () -> { layers(false, false, false); GfxDebug.reset(); applyQuality(); };
        steps.add(new Step("FEATURES", "baseline", base));
        steps.add(new Step("FEATURES", "render scale 50%", () -> { base.run(); GfxDebug.scale = 0.5f; applyQuality(); }));
        steps.add(new Step("FEATURES", "render scale 75% (same as 1080p on this screen)", () -> { base.run(); GfxDebug.scale = 0.75f; applyQuality(); }));
        steps.add(new Step("FEATURES", "MSAA off", () -> { base.run(); GfxDebug.msaa = false; applyQuality(); }));
        steps.add(new Step("FEATURES", "3D bloom off", () -> { base.run(); GfxDebug.bloom3d = false; applyQuality(); }));
        steps.add(new Step("FEATURES", "shadows off", () -> { base.run(); GfxDebug.shadow = false; applyQuality(); }));
        steps.add(new Step("FEATURES", "ambient occlusion off", () -> { base.run(); GfxDebug.ao = false; applyQuality(); }));
        steps.add(new Step("FEATURES", "glow layers off (setting)", () -> { base.run(); GfxDebug.glow = false; applyQuality(); }));
        steps.add(new Step("FEATURES", "scanlines off", () -> { base.run(); GfxDebug.scanlines = false; applyQuality(); }));
        steps.add(new Step("FEATURES", "everything off", () -> { base.run(); GfxDebug.msaa = false; GfxDebug.bloom3d = false;
            GfxDebug.shadow = false; GfxDebug.ao = false; GfxDebug.glow = false; GfxDebug.scanlines = false; applyQuality(); }));
        steps.add(new Step("MODEL", "lite truck file", () -> { base.run(); GfxDebug.lite = true; applyQuality(); }));
        steps.add(new Step("MODEL", "lite + shadows off + MSAA off", () -> { base.run(); GfxDebug.lite = true; GfxDebug.shadow = false;
            GfxDebug.msaa = false; applyQuality(); }));
        steps.add(new Step("MODES", "High mode", () -> { base.run(); GfxDebug.forceMode = QualityMode.HIGH; applyQuality(); }));
        steps.add(new Step("MODES", "High mode + lite", () -> { base.run(); GfxDebug.forceMode = QualityMode.HIGH; GfxDebug.lite = true; applyQuality(); }));
        steps.add(new Step("MODES", "Power saver", () -> { base.run(); GfxDebug.forceMode = QualityMode.SAVER; applyQuality(); }));
        final String prevModel = ModelStore.active(this);
        for (final String slot : ModelStore.available(this)) {
            Step ms = new Step("TRUCKS", ModelStore.label(slot), () -> {
                base.run();
                ModelStore.setActive(this, slot);
                if (stage != null) stage.reload();
            });
            ms.waitModel = true;
            steps.add(ms);
        }
        final int max = displayMaxHz();
        for (final int cap : new int[]{max, 60, 30})
            steps.add(new Step("RATE", "frame-rate cap " + cap, () -> { base.run(); loop.setFpsCap(cap); }));
        for (final float sc : new float[]{0.5f, 0.75f, 1.0f, 1.25f, 1.5f})
            steps.add(new Step("STRESS", "Ultra at render scale " + Math.round(sc * 100) + "%", () -> {
                base.run(); loop.setFpsCap(max); GfxDebug.forceMode = QualityMode.ULTRA; GfxDebug.scale = sc; applyQuality(); }));

        Toast.makeText(this, "Benchmark: about 3 minutes. Leave the screen alone.", Toast.LENGTH_LONG).show();
        Diag.info(com.strickland.jeepdash.core.DiagLog.GFX, "=== BENCHMARK START === " + benchHeader());
        final java.util.List<String> results = new java.util.ArrayList<>();
        final double[] baseSum = {0};
        final int[] baseN = {0};
        final Runnable[] hold = new Runnable[1];
        hold[0] = () -> {                    // the same load every step: always drawing, never idle
            if (!benchRunning) return;
            loop.poke();
            if (scene != null) scene.requestFrame();
            ui.postDelayed(hold[0], 100);
        };
        hold[0].run();
        final Runnable[] next = new Runnable[1];
        final int[] i = {0};
        next[0] = () -> {
            if (i[0] >= steps.size() || !holoOn) {
                benchRunning = false;
                GfxDebug.reset();
                ModelStore.setActive(this, prevModel);
                if (stage != null) stage.reload();
                applyFps();
                applyQuality();
                layers(false, false, false);
                String score = baseN[0] == 0 ? "n/a" : String.format(java.util.Locale.US, "%.1f", baseSum[0] / baseN[0]);
                StringBuilder sum = new StringBuilder("=== BENCHMARK RESULT === score " + score
                        + " (average window frames/s of the baseline steps; higher is better)\n");
                for (String r : results) sum.append(r).append('\n');
                Diag.info(com.strickland.jeepdash.core.DiagLog.GFX, sum.toString());
                savePerformanceLog("jeepdash-bench-", false);
                Toast.makeText(this, "Benchmark done: score " + score + ". Sent to Drive if Auto-share is on.", Toast.LENGTH_LONG).show();
                return;
            }
            final Step st = steps.get(i[0]++);
            st.apply.run();
            view.invalidate();
            final long started = android.os.SystemClock.elapsedRealtime();
            final Runnable[] begin = new Runnable[1];
            begin[0] = () -> {
                if (st.waitModel && stage != null && !stage.modelReady()
                        && android.os.SystemClock.elapsedRealtime() - started < 12000) {
                    ui.postDelayed(begin[0], 250);
                    return;
                }
                frameWatch.begin("BENCH " + st.phase + " | " + st.label + " | " + sceneInfo() + " "
                        + view.getWidth() + "x" + view.getHeight());
                ui.postDelayed(() -> frameWatch.end(fps -> ui.post(() -> {
                    results.add(String.format(java.util.Locale.US, "%-8s %-34s %5.1f fps  [%s]", st.phase, st.label, fps, sceneInfo()));
                    if (st.label.startsWith("baseline") || st.label.startsWith("all layers")) { baseSum[0] += fps; baseN[0]++; }
                    if (st.phase.equals("STRESS") && fps < 30)
                        results.add("         ^ frame rate falls below 30 here");
                    ui.postDelayed(next[0], 100);
                })), 6000);
            };
            ui.postDelayed(begin[0], 2000);
        };
        next[0].run();
    }

    /** What is on screen now: the scene, the truck file and its triangle count (for every log line that needs it). */
    private String sceneInfo() {
        if (stage == null) return "no 3D";
        String k = stage.modelKind();
        return (holoState.drive ? "drive scene" : "projector room") + ", truck " + ModelStore.label(k) + " "
                + ModelStore.triangles(this, k) / 1000 + "k tris" + (stage.modelReady() ? "" : " (loading)");
    }

    private String benchHeader() {
        StringBuilder b = new StringBuilder();
        b.append("GPU ").append(VizGfx.glInfo()).append("; Vulkan ").append(VizGfx.vulkan(this));
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        if (am != null) { am.getMemoryInfo(mi); b.append("; free RAM ").append(mi.availMem >> 20).append(" of ").append(mi.totalMem >> 20).append(" MB"); }
        Runtime rt = Runtime.getRuntime();
        b.append("; app heap ").append((rt.totalMemory() - rt.freeMemory()) >> 20).append(" of ").append(rt.maxMemory() >> 20).append(" MB");
        try {
            b.append("; display modes");
            for (android.view.Display.Mode m : getWindowManager().getDefaultDisplay().getSupportedModes())
                b.append(' ').append(m.getPhysicalWidth()).append('x').append(m.getPhysicalHeight()).append('@').append(Math.round(m.getRefreshRate()));
        } catch (RuntimeException ignored) { }
        b.append("; ").append(sceneInfo()).append("; truck files ").append(ModelStore.available(this));
        b.append("; lite truck file ").append(com.strickland.jeepdash.scene.ModelStore.hasLite(this) ? "present" : "NOT on tablet");
        b.append("; quality ").append(QualityMode.pick(prefs.getString(HoloSettingsDialog.QUALITY, null)))
                .append(", fps choice ").append(prefs.getString(FPS_PREF, "Auto"))
                .append(", effects ").append(prefs.getBoolean(HoloSettingsDialog.EFFECTS, true))
                .append(", heat cap ").append(heatCap);
        return b.toString();
    }

    /** Graphics toggles: switch the main render features on or off by hand; stays until reset or restart. */
    private void showGfxToggles() {
        QualityMode q = holoState.mode;
        final String[] names = {"Antialiasing (MSAA)", "3D bloom", "Shadows", "Ambient occlusion", "Glow layers", "Scanlines"};
        final boolean[] on = {q.msaa, q.bloom, q.shadow, q.ssao, holoState.fx.bloom, holoState.fx.scanlineGap > 0};
        new AlertDialog.Builder(this).setTitle("Graphics toggles (testing)")
                .setMultiChoiceItems(names, on, (dlg, which, checked) -> on[which] = checked)
                .setPositiveButton("Apply", (dlg, w) -> {
                    GfxDebug.msaa = on[0]; GfxDebug.bloom3d = on[1]; GfxDebug.shadow = on[2]; GfxDebug.ao = on[3];
                    GfxDebug.glow = on[4]; GfxDebug.scanlines = on[5];
                    applyQuality();
                    Diag.info(com.strickland.jeepdash.core.DiagLog.GFX, "graphics toggles set by hand" + GfxDebug.describe());
                })
                .setNeutralButton("Reset", (dlg, w) -> { GfxDebug.reset(); applyQuality(); })
                .setNegativeButton("Cancel", null).show();
    }

    private void showGfxScale() {
        final String[] ch = {"Mode's own", "50%", "75%", "100%", "150%"};
        final Float[] val = {null, 0.5f, 0.75f, 1.0f, 1.5f};
        new AlertDialog.Builder(this).setTitle("Resolution scale (testing)")
                .setItems(ch, (dlg, which) -> {
                    GfxDebug.scale = val[which];
                    applyQuality();
                    Diag.info(com.strickland.jeepdash.core.DiagLog.GFX, "resolution scale set by hand" + GfxDebug.describe());
                }).show();
    }



    /** The screen's fastest refresh rate (90 on the tablet), from the modes it reports. */
    private int displayMaxHz() {
        int hz = 60;
        try {
            for (android.view.Display.Mode m : getWindowManager().getDefaultDisplay().getSupportedModes())
                hz = Math.max(hz, Math.round(m.getRefreshRate()));
        } catch (RuntimeException ignored) { }
        return hz;
    }

    private void applyFps() {
        String c = prefs.getString(FPS_PREF, "Auto");
        int cap = "Max".equals(c) ? displayMaxHz() : "60".equals(c) ? 60 : "30".equals(c) ? 30 : 0;
        if (loop != null) loop.setFpsCap(cap);
    }

    /** One of a few named choices, the current one marked; the dash redraws after. */
    private void pick(String title, String[] choices, String now, java.util.function.Consumer<String> then) {
        HoloDialogs.show(HoloDialogs.builder(this, holoOn)
                .setTitle(title)
                .setSingleChoiceItems(choices, Arrays.asList(choices).indexOf(now), (dlg, which) -> {
                    dlg.dismiss();
                    then.accept(choices[which]);
                    view.invalidate();
                })
                .setNegativeButton("Cancel", null), holoOn, holoState.fx.animateMs > 0);
    }

    // ---------------- now playing, auto-start, volume follows speed ----------------

    private void chooseMusicButton() {
        pick("Music button", new String[]{"Off", "On"}, view.chrome.music ? "On" : "Off", v -> {
            boolean on = "On".equals(v);
            MusicSession.setButtonOn(this, on);
            view.chrome.music = on;
            view.chrome.musicOpen = false;
            if (on) music.start();
            else music.stop();
            if (on && !MusicSession.hasAccess(this)) {
                MusicSession.promptAccess(this);
            }
        });
    }

    /**
     * Speed correction for this car, -15% to +15% in tenths. "Set from GPS" fills in what the tablet's GPS has
     * measured, when it has a minute above 40 mph (SpeedCorrection.Gps), and says so plainly when it has not.
     */
    private void chooseSpeedCorrection() {
        if (service == null) {
            showMessage("Speed correction", "Wait for the dash to finish starting, then try again.");
            return;
        }
        final android.widget.TextView shown = new android.widget.TextView(this);
        final android.widget.SeekBar bar = new android.widget.SeekBar(this);
        bar.setMax(300);                                       // -15.0 .. +15.0 in tenths
        bar.setProgress((int) Math.round(service.speedCorrection() * 10) + 150);
        shown.setTextSize(20);
        shown.setText(DashMenu.correctionLabel((bar.getProgress() - 150) / 10.0));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int p, boolean user) {
                shown.setText(DashMenu.correctionLabel((p - 150) / 10.0));
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) { }
        });
        android.widget.TextView note = new android.widget.TextView(this);
        note.setText("Raises or lowers the car's speed reading for bigger or smaller tyres. Everything made from speed uses it; Speedo vs GPS still shows the reading's own error.");
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(shown);
        box.addView(bar);
        box.addView(note);
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("Speed correction (this car)")
                .setView(box)
                .setPositiveButton("Save", (dlg, w) -> {
                    if (service != null) service.setSpeedCorrection((bar.getProgress() - 150) / 10.0);
                })
                .setNeutralButton("Set from GPS", null)
                .setNegativeButton("Cancel", null)
                .show();
        // kept open, so the owner sees the figure before saving it
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            if (service == null) return;
            SpeedCorrection.Gps g = service.speedGps();
            Double pct = g.measuredPct();
            if (pct == null) {
                showMessage("Set from GPS", "Not enough GPS yet: it needs a minute of driving above 40 mph with the GPS on (so far "
                        + g.countedMs() / 1000 + " s). The GPS runs while a GPS speed or Speedo vs GPS gauge is on the dash.");
            } else if (!SpeedCorrection.usable(pct)) {
                showMessage("Set from GPS", String.format(java.util.Locale.US,
                        "GPS measured %+.1f%%, outside the -15%% to +15%% this allows, so it was not used.", pct));
            } else {
                bar.setProgress((int) Math.round(pct * 10) + 150);
            }
        });
    }

    /** Paired devices by name, never the dongle the link remembers, plus Off. */
    private void chooseAutoStart() {
        final List<String> names = new ArrayList<>();
        final List<String> keys = new ArrayList<>();
        names.add("Off");
        keys.add(null);
        String dongle = getSharedPreferences("link", MODE_PRIVATE).getString("address", null);
        try {
            BluetoothManager bm = getSystemService(BluetoothManager.class);
            BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
            if (ad != null) {
                for (BluetoothDevice d : ad.getBondedDevices()) {
                    String key = d.getAddress();
                    if (!AutoStart.offer(key, dongle)) continue;
                    String name = d.getName();
                    names.add(name == null || name.isEmpty() ? "Unnamed device" : name);
                    keys.add(key);
                }
            }
        } catch (SecurityException e) {
            showMessage("Auto-start", "Allow Nearby devices for Jeep Dash first, so it can list the paired Bluetooth devices.");
            return;
        }
        String chosen = prefs.getString(AutoStartReceiver.DEVICE, null);
        int at = 0;
        for (int i = 1; i < keys.size(); i++) if (keys.get(i).equalsIgnoreCase(chosen == null ? "" : chosen)) at = i;
        new AlertDialog.Builder(this)
                .setTitle("Open the dash when the tablet connects to")
                .setSingleChoiceItems(names.toArray(new String[0]), at, (dlg, which) -> {
                    dlg.dismiss();
                    String key = keys.get(which);
                    if (key == null) {
                        prefs.edit().remove(AutoStartReceiver.DEVICE).remove(AutoStartReceiver.NAME).apply();
                        AutoStartReceiver.enable(this, false);
                        return;
                    }
                    prefs.edit().putString(AutoStartReceiver.DEVICE, key).putString(AutoStartReceiver.NAME, names.get(which)).apply();
                    AutoStartReceiver.enable(this, true);
                    autoStartAllowances();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** The notification is the fallback, so ask for it; then offer "display over other apps". */
    private void autoStartAllowances() {
        if (Build.VERSION.SDK_INT >= 33 && !asking
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            asking = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 4);
        }
        if (Settings.canDrawOverlays(this)) return;
        new AlertDialog.Builder(this)
                .setTitle("Open by itself")
                .setMessage("Android only lets the dash open by itself when Jeep Dash may display over other apps; without that you get a \"Tap to open the dash\" notification instead.")
                .setPositiveButton("Open settings", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                    } catch (RuntimeException e) {
                        showMessage("Display over other apps", "This device has no screen for that setting.");
                    }
                })
                .setNegativeButton("Not now", null)
                .show();
    }

    private void chooseVolume() {
        if (service == null) return;
        final SpeedVolume.Strength[] all = SpeedVolume.Strength.values();
        new AlertDialog.Builder(this)
                .setTitle("Volume follows speed (experimental)")
                .setSingleChoiceItems(new String[]{"Off", "Low (up to 4 steps)", "Medium (up to 5 steps)", "High (up to 6 steps)"},
                        service.volumeFollowsSpeed().ordinal(), (dlg, which) -> {
                    dlg.dismiss();
                    if (service == null) return;
                    boolean wasOff = service.volumeFollowsSpeed() == SpeedVolume.Strength.OFF;
                    service.setVolumeFollowsSpeed(all[which]);      // it adds speed to what is read itself
                    if (wasOff && all[which] != SpeedVolume.Strength.OFF)
                        showMessage("Volume follows speed", "From 20 mph it raises the tablet's media volume a few of its coarse steps (often 15 from silent to full), and whether the stereo follows them over Bluetooth depends on the stereo.");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * Some car radios hide Android's own Bluetooth screen behind one that only pairs phones. This asks for
     * the real one, where the dongle can be paired like on any tablet.
     */
    private void openBluetoothSettings() {
        Intent[] ways = {
                new Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
                new Intent().setClassName("com.android.settings", "com.android.settings.Settings$BluetoothSettingsActivity"),
                new Intent().setClassName("com.android.settings", "com.android.settings.bluetooth.BluetoothSettings"),
        };
        for (Intent way : ways) {
            try {
                startActivity(way);
                return;
            } catch (RuntimeException ignored) {
                // try the next way in
            }
        }
        showMessage("Bluetooth settings", "This radio has no Android Bluetooth settings screen to open.");
    }

    /** The other vehicles speak different languages to the dongle, so the app starts again set up for the one picked. */
    private void confirmVehicle() {
        final Vehicle[] all = Vehicle.values();
        String[] names = new String[all.length];
        int current = 0;
        for (int i = 0; i < all.length; i++) {
            names[i] = all[i].menuName + (all[i] == Catalog.vehicle() ? " (now)" : "");
            if (all[i] == Catalog.vehicle()) current = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Which vehicle?")
                .setSingleChoiceItems(names, current, (d, which) -> {
                    d.dismiss();
                    if (all[which] == Catalog.vehicle()) return;
                    final Vehicle to = all[which];
                    new AlertDialog.Builder(this)
                            .setTitle("Switch to the " + to.menuName + "?")
                            .setMessage("The app restarts set up for that vehicle. Each vehicle keeps its own looks and gauge layouts.")
                            .setPositiveButton("Switch", (d2, w2) -> DashApp.switchVehicle(this, to.id))
                            .setNegativeButton("Cancel", null)
                            .show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("Original layout")
                .setMessage("Put this look's gauges back where they started? Your own arrangement for this look is replaced.")
                .setPositiveButton("Reset", (d, w) -> {
                    prefs.edit().remove(layoutKey()).apply();
                    view.chrome.editing = false;
                    loadLayout();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void shareLinkLog() {
        if (service == null) return;
        String text = "Build " + buildNumber() + "\n" + service.linkLog();
        String name = "jeepdash-link-log-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".txt";
        Uri uri = DriveLogStore.saveText(this, name, text);
        if (uri != null) DriveShare.kick(this);         // with a Drive folder set up the log goes there by itself
        if (Catalog.porsche()) {                        // the head unit may have no way to share: show the photo report instead
            LinkReportActivity.open(this);
            return;
        }
        try {
            if (uri != null) {
                DriveLogStore.shareText(this, uri, "Jeep Dash link log");
            } else {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, text.length() > 100000 ? text.substring(text.length() - 100000) : text);
                startActivity(Intent.createChooser(i, "Jeep Dash link log"));
            }
        } catch (RuntimeException e) {
            showMessage("Link log", "Could not open the share sheet. The log is saved in Downloads/JeepDash as " + name + ".");
        }
    }

    @SuppressWarnings("deprecation")
    long buildNumber() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }
}
