package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.EngineComputer;
import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.DashMenu;
import com.strickland.jeepdash.core.HoloFace;
import com.strickland.jeepdash.core.HomeGlass;
import com.strickland.jeepdash.core.HomePalette;
import com.strickland.jeepdash.core.HomeTiles;
import com.strickland.jeepdash.core.NightHours;
import com.strickland.jeepdash.core.PollRunner;
import com.strickland.jeepdash.core.QualityMode;
import com.strickland.jeepdash.core.SettingsModel;
import com.strickland.jeepdash.core.SettingsModel.Row;
import com.strickland.jeepdash.core.SettingsModel.Section;
import com.strickland.jeepdash.core.SettingsSearch;
import com.strickland.jeepdash.core.SpeedVolume;
import com.strickland.jeepdash.core.Vehicle;

import java.util.List;
import java.util.Locale;

/**
 * The Settings screen (Home's Settings tile). Wide screens (the tablet) show the ten sections on the left, with a search
 * box, and the chosen section's cards of rows on the right; a phone shows the section list, then the section. What
 * exists comes from core/SettingsModel, the search from core/SettingsSearch. Toggles and choices change the same saved
 * settings the dash menu uses; value rows open the same dialogs and screens (the ones that live in the dash run there:
 * the dash is opened with the entry's id, see DashActivity.runEntry). The colours are the Home screen's palette for the
 * dash's current look. Plain views, no animation, and a pane is rebuilt only when something changed.
 */
public class SettingsActivity extends Activity implements ServiceConnection {
    private static volatile boolean dirty;

    /** True once after a change that the dash has to pick up (snap, music button, Holo graphics). */
    static boolean takeDirty() {
        boolean d = dirty;
        dirty = false;
        return d;
    }

    private static final String FPS_PREF = "holo_fps", RES_PREF = "holo_res", MODEL_PREF = "holo_model";
    private static final String P_VIEW = "map_view", P_TRAILS = "map_trails", P_METRIC = "map_metric", P_UP = "map_headingup", P_PUBLIC = "map_public", P_WIFI = "map_wifi_only";

    /** Rows that run inside the dash (their dialogs belong to it). */
    private static final java.util.Set<String> IN_DASH = new java.util.HashSet<>(java.util.Arrays.asList(
            DashMenu.SPEED_CORRECTION, DashMenu.FUEL, DashMenu.SERVICE, DashMenu.AUTO_START, DashMenu.LINK_LOG, DashMenu.FLASH_CHECK,
            DashMenu.SWITCH_LOOK, DashMenu.XP_SCHEME, DashMenu.XP_MODE, DashMenu.JEEP_BACKLIGHT, DashMenu.EDIT, DashMenu.ADD, DashMenu.RESET,
            DashMenu.ADD_TRUCK, DashMenu.TRUCK, DashMenu.PROFILE, DashMenu.GFX_TOGGLES, DashMenu.GFX_SCALE, DashMenu.VOLUME,
            DashMenu.STALL_WATCH, DashMenu.NORMAL, DashMenu.CODES, DashMenu.LOGS, SettingsModel.AUTO_SHARE, DashMenu.CRASH));

    private SharedPreferences prefs, link;
    private HomePalette pal;
    private HomeGlassUi.Ink ink;                 // the Home screen's glass inks, so Settings matches it
    private static final float[] SECTION_HUE = {215, 270, 190, 20, 140, 45, 210, 170, 30, 220};
    private Typeface face;
    private float dp;
    private boolean wide;
    private LinkService service;
    private boolean bound;
    private final Handler main = new Handler(Looper.getMainLooper());

    private List<Section> sections;
    private String sectionId = "car";          // wide screens always have one; a phone starts on the list (null)
    private boolean phoneList = true;
    private String query = "";
    private String flashId;                    // the row a search result jumped to
    private EditText search;
    private LinearLayout leftList, rightBody;
    private ScrollView rightScroll;
    private LinearLayout root;
    private View flashView;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        link = getSharedPreferences("link", MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
        if (b != null) {
            sectionId = b.getString("section", "car");
            phoneList = b.getBoolean("list", true);
            query = b.getString("query", "");
        }
        build();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("section", sectionId);
        out.putBoolean("list", phoneList);
        out.putString("query", query);
    }

    @Override
    protected void onStart() {
        super.onStart();
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
    }

    @Override
    protected void onStop() {
        if (bound) {
            unbindService(this);
            bound = false;
            service = null;
        }
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (shownOnce) refreshPane();          // what the screens opened from here may have changed
        shownOnce = true;                      // just built in onCreate: once is enough
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ((LinkService.LocalBinder) binder).service();
        refreshPane();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    @Override
    public void onBackPressed() {
        if (!query.isEmpty()) { search.setText(""); return; }
        if (!wide && !phoneList) { phoneList = true; build(); return; }
        HomeNav.back(this, true);
    }

    private boolean shownOnce;

    /** The offline status line reads many files: worked out off the main thread, and the row filled in when it is known. */
    private String offlineLine = "";
    private long offlineAt;

    private String offlineLine() {
        long t = android.os.SystemClock.elapsedRealtime();
        if (offlineAt == 0 || t - offlineAt > 10_000) {
            offlineAt = t;
            final Context c = getApplicationContext();
            new Thread(() -> {
                String s = OfflineAll.statusLine(c);
                runOnUiThread(() -> {
                    if (isDestroyed() || s.equals(offlineLine)) return;
                    offlineLine = s;
                    refreshPane();
                });
            }, "settings-offline-status").start();
        }
        return offlineLine;
    }

    // ---------------- layout ----------------

    private int px(float v) { return Math.round(v * dp); }

    private String look() {
        String[] looks = HoloFace.looks(Catalog.vehicle());
        return prefs.getString(Catalog.vehicle().key("look"), looks[0]);
    }

    private void build() {
        String look = look();
        pal = HomePalette.forLook(look);
        face = HomeGlassUi.REG;
        ink = new HomeGlassUi.Ink(dayNow());
        sections = SettingsModel.build(Catalog.vehicle(), look);
        if (SettingsModel.section(sections, sectionId) == null) sectionId = sections.get(0).id;
        getWindow().setStatusBarColor(ink.bg);
        getWindow().setNavigationBarColor(ink.bg);
        wide = getResources().getConfiguration().screenWidthDp >= 700;

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(ink.bg);
        Ui.fitSystemBars(root);

        search = null;
        leftList = null;
        rightScroll = new ScrollView(this);
        rightScroll.setVerticalScrollBarEnabled(false);
        rightBody = new LinearLayout(this);
        rightBody.setOrientation(LinearLayout.VERTICAL);
        rightScroll.addView(rightBody);
        boolean showLeft = wide || phoneList || !query.isEmpty();
        if (showLeft) {
            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            left.setPadding(px(wide ? 18 : 20), px(16), px(wide ? 14 : 20), 0);
            TextView title = text("Settings", 30, ink.text, true);
            title.setPadding(px(4), px(8), 0, px(12));
            left.addView(title);
            left.addView(searchBox());
            if (wide || query.isEmpty()) {
                ScrollView sv = new ScrollView(this);
                sv.setVerticalScrollBarEnabled(false);
                leftList = new LinearLayout(this);
                leftList.setOrientation(LinearLayout.VERTICAL);
                leftList.setPadding(0, px(12), 0, px(20));
                sv.addView(leftList);
                left.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
                fillSections();
            } else {                                                  // a phone's search results sit under the search box
                rightBody.setPadding(0, px(4), 0, px(32));
                left.addView(rightScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
            }
            if (wide) {
                left.setBackground(glass(26, 215));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(320), -1);
                lp.setMargins(px(12), px(12), 0, px(12));
                root.addView(left, lp);
            } else {
                root.addView(left, new LinearLayout.LayoutParams(-1, -1));
            }
        }
        if (wide) {
            rightBody.setPadding(px(24), px(16), px(28), px(32));
            root.addView(rightScroll, new LinearLayout.LayoutParams(0, -1, 1f));
        } else if (!showLeft) {                                       // a phone's section
            rightBody.setPadding(px(16), px(8), px(16), px(32));
            root.addView(rightScroll, new LinearLayout.LayoutParams(-1, -1));
        }
        if (!wide && showLeft && query.isEmpty()) { rightScroll = null; rightBody = null; }     // the list only
        setContentView(root);
        fillPane();
    }

    private View searchBox() {
        search = new EditText(this);
        search.setHint("Search settings");
        search.setHintTextColor(ink.dim);
        search.setTextColor(ink.text);
        search.setTextSize(16);
        search.setTypeface(face);
        search.setSingleLine();
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setPadding(px(16), px(12), px(16), px(12));
        search.setBackground(glass(14, 215));
        search.setText(query);
        search.setSelection(query.length());
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) {
                String q = e.toString();
                boolean was = !query.isEmpty();
                query = q;
                if (!wide && was != !q.isEmpty()) {                  // the phone swaps between the list and the results
                    build();
                    if (search != null) { search.requestFocus(); search.setSelection(search.getText().length()); }
                } else {
                    fillPane();
                    markSections();
                }
            }
        });
        return search;
    }

    private void fillSections() {
        leftList.removeAllViews();
        for (Section s : sections) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(px(8), px(8), px(8), px(8));
            item.setTag(s.id);
            HomeGlassUi.AppIcon badge = new HomeGlassUi.AppIcon(this, tileFor(s.id), ink);
            item.addView(badge, new LinearLayout.LayoutParams(px(38), px(38)));
            TextView name = text(s.title, 16, ink.text, false);
            name.setPadding(px(14), 0, 0, 0);
            item.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            if (!wide) item.addView(text("›", 20, ink.dim, false));
            item.setOnClickListener(v -> openSection(s.id));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = px(2);
            leftList.addView(item, lp);
        }
        markSections();
    }

    /** Wide screens: the chosen section is lit; hits of a search show which sections they are in. */
    private void markSections() {
        if (leftList == null) return;
        for (int i = 0; i < leftList.getChildCount(); i++) {
            View item = leftList.getChildAt(i);
            boolean on = wide && query.isEmpty() && item.getTag().equals(sectionId);
            item.setBackground(on ? glass(14, hueOf(String.valueOf(item.getTag()))) : null);
        }
    }

    private void openSection(String id) {
        sectionId = id;
        flashId = null;
        if (!query.isEmpty()) { query = ""; if (search != null) search.setText(""); }
        if (wide) { markSections(); fillPane(); if (rightScroll != null) rightScroll.scrollTo(0, 0); }
        else { phoneList = false; build(); }
    }

    // ---------------- the right pane ----------------

    private void refreshPane() {
        if (rightBody != null) fillPane();
    }

    private void fillPane() {
        if (rightBody == null) return;
        int keep = rightScroll == null ? 0 : rightScroll.getScrollY();
        rightBody.removeAllViews();
        flashView = null;
        if (!query.isEmpty()) {
            fillResults();
            return;
        }
        Section s = SettingsModel.section(sections, sectionId);
        if (s == null) return;
        if (!wide) {                                                 // phone: a back link above the title
            TextView back = text("‹ Settings", 16, pal.accent, false);
            back.setPadding(px(2), px(12), px(12), px(8));
            back.setOnClickListener(v -> { phoneList = true; build(); });
            rightBody.addView(back);
        }
        TextView title = text(s.title, wide ? 30 : 26, ink.text, true);
        title.setPadding(px(4), px(wide ? 6 : 2), 0, px(8));
        rightBody.addView(title);
        for (SettingsModel.Group g : s.groups) {
            TextView gt = text(g.title, 13, ink.dim, false);
            gt.setPadding(px(16), px(16), 0, px(8));
            rightBody.addView(gt);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(glass(20, SECTION_HUE[Math.max(0, sections.indexOf(s)) % SECTION_HUE.length]));
            for (int i = 0; i < g.rows.size(); i++) {
                if (i > 0) card.addView(rule());
                card.addView(rowView(g.rows.get(i)));
            }
            rightBody.addView(card, new LinearLayout.LayoutParams(-1, -2));
        }
        final int y = keep;
        if (flashView != null) {
            final View fv = flashView;
            rightScroll.post(() -> rightScroll.scrollTo(0, Math.max(0, topOf(fv) - px(120))));
        } else {
            rightScroll.post(() -> rightScroll.scrollTo(0, y));
        }
    }

    private int topOf(View v) {
        int y = 0;
        View c = v;
        while (c != null && c != rightBody) {
            y += c.getTop();
            c = c.getParent() instanceof View ? (View) c.getParent() : null;
        }
        return y;
    }

    private void fillResults() {
        List<Row> hits = SettingsSearch.filter(sections, query);
        TextView head = text(hits.isEmpty() ? "Nothing matches “" + query.trim() + "”" : hits.size() + (hits.size() == 1 ? " setting" : " settings"),
                16, ink.dim, false);
        head.setPadding(px(4), px(12), 0, px(12));
        rightBody.addView(head);
        if (hits.isEmpty()) return;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(glass(20, 215));
        for (int i = 0; i < hits.size(); i++) {
            final Row r = hits.get(i);
            if (i > 0) card.addView(rule());
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(px(16), px(12), px(16), px(12));
            item.addView(text(r.title, 16, ink.text, false));
            String where = r.section().title + "  ›  " + r.group().title;
            TextView w = text(where, 12, pal.accent, false);
            w.setPadding(0, px(2), 0, 0);
            item.addView(w);
            if (!r.subtitle.isEmpty()) item.addView(text(r.subtitle, 12, ink.dim, false));
            item.setOnClickListener(v -> jumpTo(r));
            card.addView(item);
        }
        rightBody.addView(card, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Clears the search, opens the row's section and scrolls to the row, which is tinted until the next change. */
    private void jumpTo(Row r) {
        flashId = r.id;
        sectionId = r.section().id;
        query = "";
        phoneList = false;
        if (wide && search != null) {
            search.setText("");                                      // its watcher rebuilds the pane
            markSections();
        } else {
            build();
        }
        if (search != null) {
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(search.getWindowToken(), 0);
            search.clearFocus();
        }
    }

    private View rule() {
        View v = new View(this);
        v.setBackgroundColor(ink.panelEdge);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 1);
        lp.leftMargin = px(16);
        v.setLayoutParams(lp);
        return v;
    }

    // ---------------- rows ----------------

    private View rowView(final Row r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(px(54));
        row.setPadding(px(16), px(8), px(16), px(8));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(r.title, 16, ink.text, false));
        if (!r.subtitle.isEmpty()) {
            TextView sub = text(r.subtitle, 12, ink.dim, false);
            sub.setPadding(0, px(2), 0, 0);
            labels.addView(sub);
        }
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        switch (r.kind) {
            case TOGGLE: row.addView(toggle(r)); break;
            case CHOICE: row.addView(segments(r)); break;
            case VALUE: {
                String v = valueOf(r);
                if (v != null && !v.isEmpty()) {
                    TextView t = text(v, 15, ink.dim, false);
                    t.setPadding(px(12), 0, px(8), 0);
                    t.setMaxWidth(px(260));
                    t.setSingleLine();
                    t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    row.addView(t);
                }
                row.addView(text("›", 22, ink.dim, false));
                row.setOnClickListener(v2 -> tapped(r));
                break;
            }
            default: {
                String v = valueOf(r);
                if (v != null && !v.isEmpty()) {
                    TextView t = text(v, 15, r.id.equals(SettingsModel.DONGLE_STATUS) && service != null
                            && service.status() == LinkService.Status.LIVE ? pal.good : ink.dim, false);
                    t.setPadding(px(12), 0, 0, 0);
                    t.setMaxWidth(px(260));
                    row.addView(t);
                }
                if (r.id.equals(SettingsModel.DONGLE_STATUS)) row.setOnClickListener(v2 -> refreshPane());
                else if (r.id.startsWith("lic_")) row.setOnClickListener(v2 -> license(r));
                break;
            }
        }
        if (r.id.equals(flashId)) {
            row.setBackground(round(ink.chip, 12, 0));
            flashView = row;
            flashId = null;
        }
        return row;
    }

    private View toggle(final Row r) {
        final Switch sw = new Switch(this);
        sw.setChecked(isOn(r.id));
        sw.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        sw.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{pal.good, blend(ink.dim, ink.bg, 0.55f)}));
        sw.setOnCheckedChangeListener((b, on) -> { setOn(r.id, on); });
        return sw;
    }

    private View segments(final Row r) {
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(px(4), px(4), px(4), px(4));
        seg.setBackground(round(ink.chip, 10, ink.panelEdge));
        int now = choiceIndex(r);
        for (int i = 0; i < r.options.size(); i++) {
            final int idx = i;
            TextView t = text(r.options.get(i), 14, i == now ? ink.text : ink.dim, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(px(wide ? 14 : 9), px(8), px(wide ? 14 : 9), px(8));
            if (i == now) t.setBackground(round(ink.day ? 0x336E78DC : 0x33FFFFFF, 8, 0));
            t.setOnClickListener(v -> { if (idx != now) chose(r, idx); });
            seg.addView(t);
        }
        return seg;
    }

    // ---------------- reading and changing settings ----------------

    private boolean isOn(String id) {
        switch (id) {
            case DashMenu.RECORD_ALL: case SettingsModel.RECORD_ALL_LOG:
                return service != null ? service.recordAll() : link.getBoolean("record_all", false);
            case DashMenu.FAST:
                return service != null ? service.fastRefresh() == PollRunner.Fast.ON : link.getBoolean("fast", false);
            case DashMenu.SNAP: return prefs.getBoolean("snap", true);
            case DashMenu.EFFECTS: return prefs.getBoolean(HoloSettingsDialog.EFFECTS, true);
            case DashMenu.CALM: return prefs.getBoolean(HoloSettingsDialog.CALM, true);
            case DashMenu.HEAT: return prefs.getBoolean(TabletHealth.PREF_PROTECT, true);
            case DashMenu.MUSIC_BUTTON: return MusicSession.buttonOn(this);
            case DashMenu.TRAIL: return service != null && service.tools().trailOn();
            case SettingsModel.SHARE_WIFI: return DriveShare.wifiOnly(this);
            case SettingsModel.MAP_TRAILS: return prefs.getBoolean(P_TRAILS, true);
            case SettingsModel.MAP_PUBLIC: return prefs.getBoolean(P_PUBLIC, true);
            case SettingsModel.MAP_HEADING: return prefs.getBoolean(P_UP, true);
            case SettingsModel.MAP_WIFI: return prefs.getBoolean(P_WIFI, true);
            case SettingsModel.PERF_ON: return PerfWatch.enabled(this);
            default: return false;
        }
    }

    private void setOn(String id, boolean on) {
        switch (id) {
            case DashMenu.RECORD_ALL: case SettingsModel.RECORD_ALL_LOG:
                if (service != null) service.setRecordAll(on);
                else link.edit().putBoolean("record_all", on).apply();
                break;
            case DashMenu.FAST:
                if (service != null) service.setFastRefresh(on);
                else link.edit().putBoolean("fast", on).apply();
                break;
            case DashMenu.SNAP: prefs.edit().putBoolean("snap", on).apply(); dirty = true; break;
            case DashMenu.EFFECTS: prefs.edit().putBoolean(HoloSettingsDialog.EFFECTS, on).apply(); dirty = true; break;
            case DashMenu.CALM: prefs.edit().putBoolean(HoloSettingsDialog.CALM, on).apply(); dirty = true; break;
            case DashMenu.HEAT: prefs.edit().putBoolean(TabletHealth.PREF_PROTECT, on).apply(); dirty = true; break;
            case DashMenu.MUSIC_BUTTON:
                MusicSession.setButtonOn(this, on);
                dirty = true;
                if (on && !MusicSession.hasAccess(this)) MusicSession.promptAccess(this);
                break;
            case DashMenu.TRAIL:
                if (service == null) { Toast.makeText(this, "Wait for the link to start, then try again.", Toast.LENGTH_SHORT).show(); break; }
                service.tools().setTrail(on);
                Toast.makeText(this, on ? "Trail log recording: GPS track, altitude, grade, roll and pitch. Turn it off to save the GPX." : "Trail log stopped", Toast.LENGTH_LONG).show();
                break;
            case SettingsModel.SHARE_WIFI: DriveShare.setWifiOnly(this, on); DriveShare.kick(this); break;
            case SettingsModel.MAP_TRAILS: prefs.edit().putBoolean(P_TRAILS, on).apply(); break;
            case SettingsModel.MAP_PUBLIC: prefs.edit().putBoolean(P_PUBLIC, on).apply(); break;
            case SettingsModel.MAP_HEADING: prefs.edit().putBoolean(P_UP, on).apply(); break;
            case SettingsModel.MAP_WIFI: prefs.edit().putBoolean(P_WIFI, on).apply(); break;
            case SettingsModel.PERF_ON: PerfWatch.setEnabled(this, on); break;
            default: break;
        }
        if (id.equals(DashMenu.RECORD_ALL) || id.equals(SettingsModel.RECORD_ALL_LOG)) refreshPane();     // the other copy of the row
    }

    private static final String[] MAP_VIEWS = {"THEME", "TOPO", "SATELLITE"};
    private static final String[] MAP_METRICS = {"SPEED", "COOLANT", "FUEL_TRIM", "MISFIRES", "GRADE", "RPM"};

    private int choiceIndex(Row r) {
        String cur;
        switch (r.id) {
            case DashMenu.VEHICLE: return Catalog.vehicle().ordinal();
            case DashMenu.COMPUTER: return EngineComputer.Choice.of(link.getString(LinkService.P_COMPUTER, "AUTO")).ordinal();
            case DashMenu.QUALITY: cur = QualityMode.pick(prefs.getString(HoloSettingsDialog.QUALITY, null)); break;
            case DashMenu.FPS: cur = prefs.getString(FPS_PREF, "Auto"); break;
            case DashMenu.MODEL_DETAIL: cur = prefs.getString(MODEL_PREF, "Auto"); break;
            case DashMenu.RES: cur = prefs.getString(RES_PREF, "Full"); break;
            case SettingsModel.MAP_VIEW: {
                String v = prefs.getString(P_VIEW, prefs.getBoolean("map_topo", false) ? "TOPO" : "THEME");
                return Math.max(0, java.util.Arrays.asList(MAP_VIEWS).indexOf(v));
            }
            case SettingsModel.MAP_METRIC:
                return Math.max(0, java.util.Arrays.asList(MAP_METRICS).indexOf(prefs.getString(P_METRIC, "SPEED")));
            default: return 0;
        }
        int i = r.options.indexOf(cur);
        return i < 0 ? 0 : i;
    }

    private void chose(final Row r, int idx) {
        String o = r.options.get(idx);
        switch (r.id) {
            case DashMenu.VEHICLE: {
                final Vehicle to = Vehicle.values()[idx];
                new AlertDialog.Builder(this)
                        .setTitle("Switch to the " + to.menuName + "?")
                        .setMessage("The app restarts set up for that vehicle. Each vehicle keeps its own looks and gauge layouts.")
                        .setPositiveButton("Switch", (d, w) -> DashApp.switchVehicle(this, to.id))
                        .setNegativeButton("Cancel", null)
                        .show();
                return;
            }
            case DashMenu.COMPUTER: {
                String c = EngineComputer.Choice.values()[idx].name();
                if (service != null) service.setEngineComputer(c);
                else link.edit().putString(LinkService.P_COMPUTER, c).apply();
                break;
            }
            case DashMenu.QUALITY: prefs.edit().putString(HoloSettingsDialog.QUALITY, o).apply(); dirty = true; break;
            case DashMenu.FPS: prefs.edit().putString(FPS_PREF, o).apply(); dirty = true; break;
            case DashMenu.MODEL_DETAIL: prefs.edit().putString(MODEL_PREF, o).apply(); dirty = true; break;
            case DashMenu.RES: prefs.edit().putString(RES_PREF, o).apply(); dirty = true; break;
            case SettingsModel.MAP_VIEW: prefs.edit().putString(P_VIEW, MAP_VIEWS[idx]).apply(); break;
            case SettingsModel.MAP_METRIC: prefs.edit().putString(P_METRIC, MAP_METRICS[idx]).apply(); break;
            default: return;
        }
        refreshPane();
    }

    private String valueOf(Row r) {
        switch (r.id) {
            case DashMenu.SPEED_CORRECTION: {
                double p = service != null ? service.speedCorrection() : prefs.getFloat(Catalog.vehicle().key("speed_corr"), 0);
                p = Math.round(p * 10) / 10.0;
                return p == 0 ? "0 %" : String.format(Locale.US, "%+.1f %%", p);
            }
            case DashMenu.AUTO_START: return prefs.getString(AutoStartReceiver.DEVICE, null) == null ? "Off" : prefs.getString(AutoStartReceiver.NAME, "On");
            case DashMenu.SWITCH_LOOK: return DashActivity.lookName(look()).toLowerCase(Locale.US);
            case DashMenu.XP_SCHEME: return prefs.getString("xp_scheme", "Blue");
            case DashMenu.XP_MODE: return NightHours.label(prefs.getString("xp_mode", NightHours.AUTO));
            case DashMenu.JEEP_BACKLIGHT: return prefs.getString("jeep_backlight", "White");
            case DashMenu.TRUCK: return HoloSettingsDialog.motionLabel(prefs.getFloat(HoloSettingsDialog.MOTION, 0.35f));
            case DashMenu.VOLUME: return SpeedVolume.Strength.of(link.getString("volume_speed", "OFF")).name().toLowerCase(Locale.US);
            case DashMenu.STALL_WATCH: return service == null ? "" : service.stallWatchOn() ? "On" : "Off";
            case DashMenu.NORMAL: {
                String p = NormalStore.get(this).progress(System.currentTimeMillis());
                return p == null ? "Learned" : p.replaceFirst("^Learning normal: ", "Learning: ");
            }
            case SettingsModel.AUTO_SHARE: return !DriveShare.on(this) ? "Off" : DriveShare.onDrive(this) ? "Google Drive" : "A folder";
            case SettingsModel.DONGLE_STATUS: {
                if (service == null) return "Not running";
                String s = service.status().name().toLowerCase(Locale.US).replace('_', ' ');
                s = Character.toUpperCase(s.charAt(0)) + s.substring(1);
                if (service.status() != LinkService.Status.LIVE) return s;
                String src = Catalog.porsche() ? service.sourceName() : "";
                String age = Catalog.porsche() ? service.cableAgeText() : "";
                return "Connected · " + service.readsPerSecond() + " reads/s" + service.engineComputerText() + (src.isEmpty() ? "" : " · " + src) + (age.isEmpty() ? "" : " · " + age);
            }
            case SettingsModel.OFFLINE_STATUS: return offlineLine();
            case SettingsModel.OFFLINE_ALL: return OfflineAll.running() ? "Stop" : "Start";
            case SettingsModel.MILKDROP: return MilkDrop.packInstalled(this) ? "Installed" : "Not downloaded";
            case SettingsModel.MAINT_DUE: { String l = MaintStore.get(this).oilLine(); return l == null ? "" : l; }
            case SettingsModel.BUILD: return versionName() + " (build " + buildNumber() + ")";
            case DashMenu.TRAIL: return "";
            default: return "";
        }
    }

    private long buildNumber() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return android.os.Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private String versionName() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v == null ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }

    // ---------------- taps ----------------

    private void tapped(Row r) {
        String id = r.id;
        if (IN_DASH.contains(id)) { openDash(id); return; }
        switch (id) {
            case SettingsModel.UNITS: openDash(DashMenu.EDIT); break;
            case DashMenu.BLUETOOTH: openBluetooth(); break;
            case DashMenu.LINK_REPORT: LinkReportActivity.open(this); break;
            case DashMenu.SOUND: startActivity(new Intent(this, SoundActivity.class)); break;
            case DashMenu.PLAYER: startActivity(new Intent(this, PlayerActivity.class)); break;
            case DashMenu.VISUALIZER: startActivity(new Intent(this, VisualizerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); break;
            case DashMenu.LISTEN: startActivity(new Intent(this, ListenActivity.class)); break;
            case DashMenu.PROBE: startActivity(new Intent(this, ProbeActivity.class)); break;
            case DashMenu.DRIVE_REPORT: startActivity(new Intent(this, DriveReportActivity.class)); break;
            case SettingsModel.MAP_OPEN: case SettingsModel.MAP_AREAS: startActivity(new Intent(this, MapActivity.class)); break;
            case SettingsModel.PERF_VIEW: perfDialog(); break;
            case SettingsModel.DEBUG_BUNDLE: startActivity(new Intent(this, LogsActivity.class)); break;
            case SettingsModel.GPS: MusicSession.openAppInfo(this); break;
            case SettingsModel.OFFLINE_ALL: case SettingsModel.MILKDROP:
                if (OfflineAll.running()) OfflineAll.cancel();
                else OfflineAll.start(this, () -> main.post(this::refreshPane));
                refreshPane();
                break;
            case SettingsModel.MANUAL: case SettingsModel.MAINT_MANUAL: startActivity(new Intent(this, MaintenanceActivity.class).putExtra("tab", 3)); break;
            case SettingsModel.MAINT_DUE: startActivity(new Intent(this, MaintenanceActivity.class).putExtra("tab", 0)); break;
            case SettingsModel.MAINT_LOG: startActivity(new Intent(this, MaintenanceActivity.class).putExtra("tab", 1)); break;
            case SettingsModel.MAINT_ISSUES: startActivity(new Intent(this, MaintenanceActivity.class).putExtra("tab", 2)); break;
            case DashMenu.UPDATE: UpdateChecker.check(this, buildNumber(), true); break;
            default: break;
        }
    }

    private void openDash(String entry) {
        startActivity(new Intent(this, DashActivity.class).putExtra(HomeNav.EXTRA_ENTRY, entry).putExtra(HomeNav.FROM_HOME, true));
    }

    private void openBluetooth() {
        Intent[] ways = {
                new Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
                new Intent().setClassName("com.android.settings", "com.android.settings.Settings$BluetoothSettingsActivity"),
        };
        for (Intent way : ways) {
            try {
                startActivity(way);
                return;
            } catch (RuntimeException ignored) { }
        }
        Toast.makeText(this, "Open Android Settings, then Bluetooth", Toast.LENGTH_LONG).show();
    }

    /** The performance summary, with the choice to share it now or start counting again. */
    private void perfDialog() {
        final String text = PerfWatch.summary(this);
        TextView body = text(text, 13, ink.text, false);
        body.setTypeface(Typeface.MONOSPACE);
        body.setPadding(px(20), px(12), px(20), px(12));
        ScrollView sv = new ScrollView(this);
        sv.addView(body);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Performance")
                .setView(sv)
                .setPositiveButton("Share now", (d, w) -> { PerfWatch.flush(true); Toast.makeText(this, "Saved to Downloads/JeepDash; it goes with the next log share.", Toast.LENGTH_LONG).show(); })
                .setNeutralButton("Start over", (d, w) -> PerfWatch.reset())
                .setNegativeButton("Close", null)
                .show();
    }

    private void license(Row r) {
        new AlertDialog.Builder(this).setTitle(r.title).setMessage(licenseText(r.id)).setPositiveButton("Close", null).show();
    }

    private static String licenseText(String id) {
        switch (id) {
            case SettingsModel.LIC_PROJECTM:
                return "The MilkDrop visualizer is projectM, licensed under the GNU Lesser General Public License 2.1. "
                        + "It is linked as a library; its source is at github.com/projectM-visualizer/projectm.";
            case SettingsModel.LIC_PRESETS:
                return "The downloaded preset pack is made of MilkDrop presets by many authors. Each preset keeps its author's own licence and credit.";
            case SettingsModel.LIC_OSM:
                return "Map data © OpenStreetMap contributors, under the Open Database Licence (ODbL). Tiles are served by OpenFreeMap. "
                        + "Terrain: AWS Terrain Tiles (USGS and others). Satellite: USGS The National Map. Public land: USGS PAD-US.";
            case SettingsModel.LIC_MAPLIBRE:
                return "The map is drawn with MapLibre Native, under the BSD 2-clause licence.";
            case SettingsModel.LIC_FONTS:
                return "Open fonts shipped with the app are used under the SIL Open Font License 1.1 (OFL).";
            default: return "";
        }
    }

    // ---------------- drawing helpers ----------------

    /** Home's day/night choice (the sensor-driven auto falls back to the clock here). */
    private boolean dayNow() {
        String m = prefs.getString("home_day", "auto");
        if ("day".equals(m)) return true;
        if ("night".equals(m)) return false;
        Boolean dark = NightSensor.remembered(this);
        if (dark != null) return !dark;
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h >= 7 && h < 19;
    }

    /** One piece of Home glass in a section's colour (drawn once: no animation). */
    private HomeGlassUi.Glass glass(int radiusDp, float hue) {
        HomeGlassUi.Glass g = new HomeGlassUi.Glass(this, ink, radiusDp);
        g.glowAt(0.15f, 0.1f, 1f);
        g.tint(HomeGlass.color(hue));
        return g;
    }

    private float hueOf(String sectionId) {
        for (int i = 0; i < sections.size(); i++) if (sections.get(i).id.equals(sectionId)) return SECTION_HUE[i % SECTION_HUE.length];
        return 215;
    }

    /** The Home tile whose line icon stands for a settings section. */
    private static String tileFor(String sectionId) {
        switch (sectionId) {
            case "car": return HomeTiles.CENTER;
            case "looks": return HomeTiles.DASH;
            case "truck": return HomeTiles.LAB;
            case "sound": return HomeTiles.SOUND;
            case "map": return HomeTiles.MAP;
            case "watch": return HomeTiles.CODES;
            case "log": return HomeTiles.LOGS;
            case "downloads": return HomeTiles.REPORTS;
            case "maint": return HomeTiles.MAINT;
            default: return HomeTiles.SETTINGS;
        }
    }

    private TextView text(CharSequence s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face, bold ? Typeface.BOLD : Typeface.NORMAL);
        t.setIncludeFontPadding(false);
        return t;
    }

    private GradientDrawable round(int fill, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(radiusDp));
        if (stroke != 0) g.setStroke(1, stroke);
        return g;
    }

    /** {@code base} mixed with {@code over}: share is how much of {@code over} (0..1). */
    private static int blend(int base, int over, float share) {
        int a = 255;
        int r = Math.round(Color.red(base) * (1 - share) + Color.red(over) * share);
        int g = Math.round(Color.green(base) * (1 - share) + Color.green(over) * share);
        int b = Math.round(Color.blue(base) * (1 - share) + Color.blue(over) * share);
        return Color.argb(a, r, g, b);
    }
}
