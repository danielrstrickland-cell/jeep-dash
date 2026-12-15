package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.strickland.jeepdash.core.ActuatorRun;
import com.strickland.jeepdash.core.ActuatorTests;
import com.strickland.jeepdash.core.EngineTools;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.ToolRun;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Engine tests (Diagnostics, Jeep only; mockup approved 2026-12-12): the engine computer's own diagnostic
 * tests, for diagnosis only. Running tests (one injector off, purge shut or open) need Park confirmed here
 * and a warm idle; engine-off tests need the key on and the engine off. The tests run on the link thread
 * (LinkService, PollRunner.runTest), which checks everything again and always hands the output back.
 *
 * <p>Release 5 adds the amber "Engine tools (changes settings for a while)" section: set idle, reset learned values and the
 * engine-off relay and coil tests (core EngineTools). Each is locked until "Check computer matches backup" has passed in this
 * key cycle, each send asks first with a prompt naming exactly what is sent, and leaving the screen gives everything back.
 */
public class EngineTestsActivity extends Activity implements ServiceConnection {

    @Override
    public void onBackPressed() { HomeNav.back(this, false); }
    private static final int BG = Color.rgb(11, 14, 18), PANEL = Color.rgb(20, 26, 34), BTN = Color.rgb(29, 37, 48),
            EDGE = Color.rgb(47, 59, 76), DIM = Color.rgb(143, 160, 179), AMBER = Color.rgb(240, 180, 41),
            GOOD = Color.rgb(94, 224, 138), BAD = Color.rgb(255, 122, 107), BLUE = Color.rgb(79, 140, 255),
            STOP = Color.rgb(198, 40, 40);
    private static final long REFRESH_MS = 300;

    private LinkService service;
    private boolean bound;
    private final Handler main = new Handler(Looper.getMainLooper());

    private CheckBox park;
    private TextView chipRpm, chipCoolant, chipSpeed, chipLink;
    private TextView liveName, liveTime, liveRpm, liveTrim, liveMap, liveNote;
    private View liveBar;
    private LinearLayout liveBarTrack;
    private TextView stop;
    private final Map<String, TextView> buttons = new java.util.HashMap<>();
    private final List<TextView> dropValue = new ArrayList<>(), dropNote = new ArrayList<>();
    private final List<View> dropBar = new ArrayList<>();
    private TextView resultsText;
    private TextView gateText, idleLabel, liveTrimLabel, liveMapLabel;
    private int idleRpm = EngineTools.IDLE_DEFAULT_RPM;
    private final Map<String, TextView> toolButtons = new java.util.HashMap<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(build());
    }

    @Override
    protected void onStart() {
        super.onStart();
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
        main.post(this::refresh);
    }

    @Override
    protected void onStop() {
        main.removeCallbacksAndMessages(null);
        // Leaving the screen stops any test: nothing may run that the owner cannot see and stop.
        if (service != null) service.stopTests();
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
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }

    // ---------------- layout ----------------

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout top = row();
        top.setBackgroundColor(PANEL);
        top.setPadding(dp(18), dp(10), dp(18), dp(10));
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Engine tests", 22, Color.WHITE);
        top.addView(title);
        TextView sub = text("   tests only read and run · the tools at the bottom of the list change settings for a while", 13, DIM);
        top.addView(sub, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        chipRpm = chip(top);
        chipCoolant = chip(top);
        chipSpeed = chip(top);
        chipLink = chip(top);
        root.addView(top);

        LinearLayout body = row();
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // left: the tests
        LinearLayout left = column();
        left.setPadding(dp(16), dp(12), dp(16), dp(12));
        ScrollView leftScroll = new ScrollView(this);
        leftScroll.addView(left);
        body.addView(leftScroll, new LinearLayout.LayoutParams(dp(400), ViewGroup.LayoutParams.MATCH_PARENT));

        park = new CheckBox(this);
        park.setText("Shifter in Park");
        park.setTextColor(Color.WHITE);
        park.setTextSize(16);
        park.setPadding(dp(8), dp(10), dp(8), dp(10));
        park.setBackground(box(PANEL, AMBER));
        left.addView(park, matchWrap());

        left.addView(header("ENGINE RUNNING · WARM IDLE"));
        GridLayout cyls = grid(4);
        for (int c = 1; c <= 8; c++) addButton(cyls, "cyl" + c + "_off", "Cyl " + c, "off 10 s", 1);
        left.addView(cyls, matchWrap());
        GridLayout more = grid(2);
        TextView all = button("All 8 in a row", "one at a time, 20 s apart");
        all.setOnClickListener(v -> start(cylinders(), "All 8 cylinders, one at a time"));
        more.addView(all, cell(1));
        addButton(more, "purge_off", "Purge shut", "watch fuel trim", 1);
        addButton(more, "purge_open", "Purge fully open", "canister check", 1);
        left.addView(more, matchWrap());

        left.addView(header("KEY ON · ENGINE OFF"));
        GridLayout koeo = grid(3);
        addButton(koeo, "koeo_purge", "Purge click", "5 s", 1);
        addButton(koeo, "koeo_iac", "Idle air motor", "5 s", 1);
        addButton(koeo, "koeo_pump", "Fuel pump", "10 s", 1);
        left.addView(koeo, matchWrap());
        TextView note = text("Each test stops on its own after its time, on Stop, if rpm falls below 500, coolant passes "
                + "230°F, the Jeep moves, or readings stop. The engine computer also ends a running test by itself if "
                + "the app stops asking. Leaving this screen stops the test.", 12, DIM);
        note.setPadding(0, dp(10), 0, 0);
        left.addView(note);
        buildTools(left);

        // right: the test under way and the results
        LinearLayout right = column();
        right.setPadding(dp(18), dp(12), dp(18), dp(12));
        body.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

        LinearLayout live = row();
        live.setBackground(box(PANEL, AMBER));
        live.setPadding(dp(16), dp(12), dp(12), dp(12));
        LinearLayout liveLeft = column();
        liveName = text("No test running", 22, Color.WHITE);
        liveTime = text("Pick a test on the left.", 13, AMBER);
        liveLeft.addView(liveName);
        liveLeft.addView(liveTime);
        LinearLayout nums = row();
        liveRpm = number(nums, "RPM");
        liveTrim = number(nums, "SHORT TRIM");
        liveMap = number(nums, "MANIFOLD kPa");
        liveTrimLabel = (TextView) ((LinearLayout) liveTrim.getParent()).getChildAt(1);
        liveMapLabel = (TextView) ((LinearLayout) liveMap.getParent()).getChildAt(1);
        liveLeft.addView(nums);
        liveBarTrack = row();
        liveBarTrack.setBackground(box(EDGE, EDGE));
        liveBar = new View(this);
        liveBar.setBackground(box(AMBER, AMBER));
        liveBarTrack.addView(liveBar, new LinearLayout.LayoutParams(0, dp(6), 0));
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        trackLp.topMargin = dp(10);
        liveLeft.addView(liveBarTrack, trackLp);
        liveNote = text("", 13, DIM);
        liveLeft.addView(liveNote);
        live.addView(liveLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        stop = text("STOP", 32, Color.WHITE);
        stop.setTypeface(Typeface.DEFAULT_BOLD);
        stop.setGravity(Gravity.CENTER);
        stop.setBackground(box(STOP, STOP));
        stop.setOnClickListener(v -> { if (service != null) service.stopTests(); });
        live.addView(stop, new LinearLayout.LayoutParams(dp(150), dp(120)));
        right.addView(live, matchWrap());

        LinearLayout res = column();
        res.setBackground(box(PANEL, PANEL));
        res.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout.LayoutParams resLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        resLp.topMargin = dp(12);
        right.addView(res, resLp);
        res.addView(header("RPM DROP PER CYLINDER (bigger drop = cylinder doing more work)"));
        for (int c = 1; c <= 8; c++) {
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(3), 0, dp(3));
            r.addView(text("Cyl " + c, 15, Color.WHITE), new LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout track = row();
            track.setBackground(box(BTN, BTN));
            View bar = new View(this);
            bar.setBackground(box(BLUE, BLUE));
            track.addView(bar, new LinearLayout.LayoutParams(0, dp(14), 0));
            track.setWeightSum(1);
            r.addView(track, new LinearLayout.LayoutParams(0, dp(14), 1));
            TextView val = text("—", 15, DIM);
            val.setGravity(Gravity.END);
            r.addView(val, new LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView n = text("", 14, DIM);
            n.setPadding(dp(14), 0, 0, 0);
            r.addView(n, new LinearLayout.LayoutParams(dp(110), ViewGroup.LayoutParams.WRAP_CONTENT));
            res.addView(r);
            dropBar.add(bar);
            dropValue.add(val);
            dropNote.add(n);
        }
        resultsText = text("Each test and its readings are saved in Downloads/JeepDash as engine-test-….csv.", 12, DIM);
        resultsText.setPadding(0, dp(8), 0, 0);
        res.addView(resultsText);
        return root;
    }

    // ---------------- engine tools (changes settings for a while) ----------------

    private void buildTools(LinearLayout left) {
        LinearLayout box = column();
        box.setBackground(box(PANEL, AMBER));
        box.setPadding(dp(12), dp(8), dp(12), dp(12));
        LinearLayout.LayoutParams boxLp = matchWrap();
        boxLp.topMargin = dp(16);
        left.addView(box, boxLp);
        TextView head = text("Engine tools (changes settings for a while)", 15, AMBER);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(head);
        gateText = text("", 12, DIM);
        gateText.setPadding(0, dp(4), 0, dp(4));
        box.addView(gateText);
        TextView check = button("Check computer matches backup", "needed once per key-on, engine off");
        check.setOnClickListener(v -> { if (service != null) FlashCheckDialog.show(this, service); else message("The dash is not connected yet."); });
        box.addView(check, matchWrap());

        box.addView(header("SET IDLE · RUNNING, WARM, PARK"));
        LinearLayout step = row();
        step.setGravity(Gravity.CENTER_VERTICAL);
        TextView minus = button("−50", "rpm");
        minus.setOnClickListener(v -> { idleRpm = EngineTools.stepIdle(idleRpm, -EngineTools.IDLE_STEP_RPM); });
        idleLabel = text("", 22, Color.WHITE);
        idleLabel.setGravity(Gravity.CENTER);
        TextView plus = button("+50", "rpm");
        plus.setOnClickListener(v -> { idleRpm = EngineTools.stepIdle(idleRpm, EngineTools.IDLE_STEP_RPM); });
        step.addView(minus, new LinearLayout.LayoutParams(dp(80), ViewGroup.LayoutParams.WRAP_CONTENT));
        step.addView(idleLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        step.addView(plus, new LinearLayout.LayoutParams(dp(80), ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(step, matchWrap());
        GridLayout hold = grid(2);
        TextView go = button("Hold for " + EngineTools.HOLD_SECONDS + " s", "asks first");
        go.setOnClickListener(v -> confirmTool(new EngineTools.Request(EngineTools.byId("idle"), idleRpm)));
        toolButtons.put("idle", go);
        TextView back = button("Give back", "stops asking");
        back.setOnClickListener(v -> { if (service != null) service.stopTests(); });
        hold.addView(go, cell(1));
        hold.addView(back, cell(1));
        box.addView(hold, matchWrap());

        box.addView(header("RESET LEARNED VALUES · ENGINE OFF · NO UNDO"));
        GridLayout reset = grid(2);
        addTool(reset, "reset_trim", "Reset fuel trims", "saves the values first");
        addTool(reset, "reset_iac", "Reset idle air", "saves the values first");
        box.addView(reset, matchWrap());

        box.addView(header("RELAYS AND COILS · KEY ON, ENGINE OFF"));
        GridLayout relay = grid(3);
        addTool(relay, "relay_asd", "ASD relay", "8 s");
        for (int i = 1; i <= 5; i++) addTool(relay, "coil_" + i, "Coil " + i, "6 s");
        box.addView(relay, matchWrap());

        TextView note = text("Every send asks first and names exactly what it sends. They unlock only after the backup check "
                + "above passes in this key-on, and lock again at key-off. The computer forgets set idle at key-off and gives it back on its own. "
                + "Set idle needs Park ticked, a warm idle and 0 mph; the others need the engine off. Leaving this screen gives everything back.",
                12, DIM);
        note.setPadding(0, dp(10), 0, 0);
        box.addView(note);
    }

    private void addTool(GridLayout g, String id, String label, String sub) {
        TextView b = button(label, sub);
        b.setOnClickListener(v -> confirmTool(EngineTools.Request.of(id)));
        toolButtons.put(id, b);
        g.addView(b, cell(1));
    }

    /** The prompt that names exactly what will be sent; Send confirms that very text, and only then is anything queued. */
    private void confirmTool(EngineTools.Request req) {
        if (service == null || !service.testsAvailable()) {
            message("The dongle is not connected to the Jeep yet.");
            return;
        }
        if (!service.toolsUnlocked()) {
            message("Locked: " + service.toolsGateText() + "\n\nRun \"Check computer matches backup\" first (engine off, key on). "
                    + "The tools unlock only when every byte matches, and lock again at key-off.");
            return;
        }
        if (service.testsBusy() || service.toolBusy()) {
            message("Something is already running. Press Stop first.");
            return;
        }
        if (req.tool.kind == EngineTools.Kind.IDLE && !park.isChecked()) {
            message("Tick \"Shifter in Park\" first.");
            return;
        }
        final String shown = req.prompt();
        new AlertDialog.Builder(this)
                .setTitle(req.tool.name)
                .setMessage(shown)
                .setPositiveButton("Send", (d, w) -> {
                    if (!req.confirm(shown) || service == null || !service.startTool(req, park.isChecked())) message("Could not start it now. Nothing was sent.");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void refreshTools(LinkService s, long now, boolean busy) {
        boolean unlocked = s != null && s.toolsUnlocked();
        gateText.setText(s == null ? "Not connected." : (unlocked ? "● " : "○ locked: ") + s.toolsGateText());
        gateText.setTextColor(unlocked ? GOOD : AMBER);
        int n = EngineTools.idleN(idleRpm);
        idleLabel.setText(String.format(Locale.US, "%d rpm", idleRpm) + (n * 8 == idleRpm ? "" : String.format(Locale.US, "  (sends %d)", n * 8)));
        for (Map.Entry<String, TextView> e : toolButtons.entrySet()) e.getValue().setAlpha(unlocked ? 1f : 0.35f);
    }

    private void showTool(ToolRun run, boolean busy) {
        EngineTools.Tool t = run.request.tool;
        liveName.setText(t.name);
        ToolRun.Sample last = run.last();
        long first = -1, elapsed = 0;
        for (ToolRun.Sample x : run.samples()) {
            if (x.phase != com.strickland.jeepdash.core.ActuatorRun.Phase.DURING) continue;
            if (first < 0) first = x.ms;
            elapsed = x.ms - first;
        }
        if (t.kind == EngineTools.Kind.IDLE) {
            liveTrimLabel.setText("TARGET IDLE");
            liveMapLabel.setText("SENDS");
            liveTrim.setText(last == null || last.targetIdle == null ? "—" : String.format(Locale.US, "%.0f", last.targetIdle));
            liveMap.setText(String.valueOf(run.sendCount()));
        } else if (t.kind == EngineTools.Kind.RESET) {
            liveTrimLabel.setText("LONG TRIM %");
            liveMapLabel.setText("IDLE AIR STEPS");
            liveTrim.setText(last == null || last.ltft == null ? "—" : String.format(Locale.US, "%+.1f", last.ltft));
            liveMap.setText(last == null || last.iac == null ? "—" : String.format(Locale.US, "%.0f", last.iac));
        } else {
            liveTrimLabel.setText("SENDS");
            liveMapLabel.setText("");
            liveTrim.setText(String.valueOf(run.sendCount()));
            liveMap.setText("");
        }
        liveRpm.setText(last == null || last.rpm == null ? "—" : String.format(Locale.US, "%.0f", last.rpm));
        if (!run.finished()) {
            boolean during = run.wasStarted();
            long left = Math.max(0, t.seconds * 1000L - elapsed);
            liveTime.setText(!during ? "Checking, saving, sending…" : t.seconds > 0
                    ? String.format(Locale.US, "%d s left%s", (left + 999) / 1000, t.kind == EngineTools.Kind.IDLE ? " · holding, asked again every pass" : "") : "Sent");
            setBar(during && t.seconds > 0 ? Math.min(1f, elapsed / (t.seconds * 1000f)) : 0f);
            liveNote.setText(t.what);
        } else {
            liveTime.setText("Finished");
            setBar(run.wasStarted() ? 1f : 0f);
            liveNote.setText(run.summary() + "  Saved in Downloads/JeepDash as engine-tool-….csv.");
        }
    }

    private void resetLiveLabels() {
        liveTrimLabel.setText("SHORT TRIM");
        liveMapLabel.setText("MANIFOLD kPa");
    }

    private List<ActuatorTests.Test> cylinders() {
        List<ActuatorTests.Test> l = new ArrayList<>();
        for (int c = 1; c <= 8; c++) l.add(ActuatorTests.byId("cyl" + c + "_off"));
        return l;
    }

    private void addButton(GridLayout g, String id, String label, String sub, int span) {
        TextView b = button(label, sub);
        ActuatorTests.Test t = ActuatorTests.byId(id);
        b.setOnClickListener(v -> start(Collections.singletonList(t), t.name));
        buttons.put(id, b);
        g.addView(b, cell(span));
    }

    // ---------------- starting ----------------

    private void start(List<ActuatorTests.Test> tests, String what) {
        if (service == null || !service.testsAvailable()) {
            message("The dongle is not connected to the Jeep yet.");
            return;
        }
        if (service.testsBusy()) {
            message("A test is already running. Press Stop first.");
            return;
        }
        ActuatorTests.Test first = tests.get(0);
        boolean idling = first.when == ActuatorTests.When.IDLING;
        if (idling && !park.isChecked()) {
            message("Tick \"Shifter in Park\" first.");
            return;
        }
        String how = idling ? "Engine idling warm, in Park. The dash checks rpm, coolant and speed first "
                + "and stops the test if anything changes."
                : "Key on, engine off. The test stops at once if the engine turns.";
        new AlertDialog.Builder(this)
                .setTitle(what)
                .setMessage(how + "\n\nWatch: " + first.watch + ".")
                .setPositiveButton("Run", (d, w) -> {
                    if (service == null || !service.startTests(tests, park.isChecked())) message("Could not start the test now.");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void message(String m) {
        new AlertDialog.Builder(this).setTitle("Engine tests").setMessage(m).setPositiveButton("OK", null).show();
    }

    // ---------------- refresh ----------------

    private void refresh() {
        main.postDelayed(this::refresh, REFRESH_MS);
        LinkService s = service;
        long now = LinkService.now();
        LiveValues v = s == null ? null : s.values();
        Double rpm = v == null ? null : v.get("rpm", now), cool = v == null ? null : v.get("coolant", now),
                mph = v == null ? null : v.get("speed", now);
        setChip(chipRpm, rpm == null ? "rpm —" : String.format(Locale.US, "%.0f rpm", rpm), rpm != null);
        setChip(chipCoolant, cool == null ? "Coolant —" : String.format(Locale.US, "Coolant %.0f°F", cool),
                cool != null && cool <= ActuatorTests.MAX_COOLANT_F);
        setChip(chipSpeed, mph == null ? "mph —" : String.format(Locale.US, "%.0f mph", mph), mph != null && mph < 0.5);
        boolean linked = s != null && s.testsAvailable();
        setChip(chipLink, linked ? "Computer answering" : "Not connected", linked);

        ActuatorRun run = s == null ? null : s.testRun();
        boolean busy = s != null && s.testsBusy();
        boolean toolBusy = s != null && s.toolBusy();
        refreshTools(s, now, toolBusy);
        stop.setAlpha(busy || toolBusy ? 1f : 0.35f);
        ToolRun tr = s == null ? null : s.toolRun();
        if (tr != null && s.lastWasTool()) {
            showTool(tr, toolBusy);
            Map<String, ActuatorRun> done = s.testResults();
            showButtons(done, run, busy);
            showDrops(done);
            return;
        }
        resetLiveLabels();
        if (run == null) {
            liveName.setText(busy ? "Starting…" : "No test running");
            liveTime.setText(busy ? "Checking the engine first" : "Pick a test on the left.");
        } else {
            showRun(run, busy, s.testWaitMs());
        }
        Map<String, ActuatorRun> results = s == null ? Collections.emptyMap() : s.testResults();
        showButtons(results, run, busy);
        showDrops(results);
    }

    private void showRun(ActuatorRun run, boolean busy, long waitMs) {
        liveName.setText(run.test.name);
        List<ActuatorRun.Sample> ss = run.samples();
        ActuatorRun.Sample last = ss.isEmpty() ? null : ss.get(ss.size() - 1);
        long elapsed = 0;
        for (ActuatorRun.Sample x : ss) if (x.phase == ActuatorRun.Phase.DURING) elapsed = x.ms - firstDuring(ss);
        if (!run.finished()) {
            boolean during = last != null && last.phase == ActuatorRun.Phase.DURING;
            long left = Math.max(0, run.test.seconds * 1000L - elapsed);
            liveTime.setText(during ? String.format(Locale.US, "%d s left%s", (left + 999) / 1000,
                    run.test.resend() ? " · asked again every pass" : "") : "Reading the engine first");
            setBar(during ? Math.min(1f, elapsed / (run.test.seconds * 1000f)) : 0f);
            liveNote.setText("Watch: " + run.test.watch);
        } else {
            liveTime.setText(busy && waitMs > 0 ? String.format(Locale.US, "Next test in %d s", (waitMs + 999) / 1000) : "Finished");
            setBar(run.wasStarted() ? 1f : 0f);
            liveNote.setText(run.summary());
        }
        Double r0 = run.average(ActuatorRun.Phase.BEFORE, "rpm"), t0 = run.average(ActuatorRun.Phase.BEFORE, "stft"),
                m0 = run.average(ActuatorRun.Phase.BEFORE, "map");
        liveRpm.setText(last == null || last.rpm == null ? "—" : String.format(Locale.US, "%.0f", last.rpm)
                + (r0 == null || last.phase == ActuatorRun.Phase.BEFORE ? "" : String.format(Locale.US, "  (%+.0f)", last.rpm - r0)));
        liveTrim.setText(last == null || last.stft == null ? "—" : String.format(Locale.US, "%+.1f%%", last.stft)
                + (t0 == null || last.phase == ActuatorRun.Phase.BEFORE ? "" : String.format(Locale.US, "  (was %+.1f)", t0)));
        liveMap.setText(last == null || last.mapKpa == null ? "—" : String.format(Locale.US, "%.0f", last.mapKpa)
                + (m0 == null || last.phase == ActuatorRun.Phase.BEFORE ? "" : String.format(Locale.US, "  (was %.0f)", m0)));
    }

    private static long firstDuring(List<ActuatorRun.Sample> ss) {
        for (ActuatorRun.Sample x : ss) if (x.phase == ActuatorRun.Phase.DURING) return x.ms;
        return 0;
    }

    private void setBar(float f) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) liveBar.getLayoutParams();
        lp.weight = f;
        liveBarTrack.setWeightSum(1);
        liveBar.setLayoutParams(lp);
    }

    private void showButtons(Map<String, ActuatorRun> results, ActuatorRun run, boolean busy) {
        for (Map.Entry<String, TextView> e : buttons.entrySet()) {
            ActuatorTests.Test t = ActuatorTests.byId(e.getKey());
            boolean now = busy && run != null && !run.finished() && run.test.id.equals(t.id);
            ActuatorRun done = results.get(t.id);
            int edge = now ? AMBER : done != null ? Color.rgb(58, 110, 76) : EDGE;
            e.getValue().setBackground(box(now ? Color.rgb(42, 36, 16) : BTN, edge));
            String sub = now ? "running" : done != null && done.rpmDrop() != null && t.id.startsWith("cyl")
                    ? String.format(Locale.US, "%+.0f rpm", -done.rpmDrop())
                    : t.when == ActuatorTests.When.ENGINE_OFF ? t.seconds + " s" : e.getValue().getTag().toString();
            e.getValue().setText(label(t, sub));
        }
    }

    private CharSequence label(ActuatorTests.Test t, String sub) {
        String head = t.id.startsWith("cyl") ? "Cyl " + t.id.charAt(3) : t.id.equals("purge_off") ? "Purge shut"
                : t.id.equals("purge_open") ? "Purge fully open" : t.id.equals("koeo_purge") ? "Purge click"
                : t.id.equals("koeo_iac") ? "Idle air motor" : "Fuel pump";
        android.text.SpannableString s = new android.text.SpannableString(head + "\n" + sub);
        s.setSpan(new android.text.style.RelativeSizeSpan(0.7f), head.length() + 1, s.length(), 0);
        s.setSpan(new android.text.style.ForegroundColorSpan(DIM), head.length() + 1, s.length(), 0);
        return s;
    }

    private void showDrops(Map<String, ActuatorRun> results) {
        double max = 1;
        List<Double> d = new ArrayList<>();
        for (int c = 1; c <= 8; c++) {
            ActuatorRun r = results.get("cyl" + c + "_off");
            Double drop = r == null ? null : r.rpmDrop();
            d.add(drop);
            if (drop != null) max = Math.max(max, drop);
        }
        double sum = 0;
        int n = 0;
        for (Double x : d) if (x != null) { sum += x; n++; }
        double avg = n == 0 ? 0 : sum / n;
        for (int i = 0; i < 8; i++) {
            Double drop = d.get(i);
            View bar = dropBar.get(i);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) bar.getLayoutParams();
            lp.weight = drop == null ? 0f : (float) Math.max(0, drop / max);
            bar.setLayoutParams(lp);
            boolean low = drop != null && n >= 3 && drop < avg * 0.6;
            bar.setBackground(box(low ? BAD : BLUE, low ? BAD : BLUE));
            dropValue.get(i).setText(drop == null ? "—" : String.format(Locale.US, "%+.0f", -drop));
            dropNote.get(i).setText(drop == null ? "" : n < 3 ? "" : low ? "low: check" : "normal");
        }
    }

    // ---------------- small helpers ----------------

    private TextView button(String label, String sub) {
        TextView b = new TextView(this);
        b.setTag(sub);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);
        b.setPadding(dp(6), dp(10), dp(6), dp(10));
        b.setBackground(box(BTN, EDGE));
        android.text.SpannableString s = new android.text.SpannableString(label + "\n" + sub);
        s.setSpan(new android.text.style.RelativeSizeSpan(0.7f), label.length() + 1, s.length(), 0);
        s.setSpan(new android.text.style.ForegroundColorSpan(DIM), label.length() + 1, s.length(), 0);
        b.setText(s);
        return b;
    }

    private GridLayout grid(int cols) {
        GridLayout g = new GridLayout(this);
        g.setColumnCount(cols);
        g.setUseDefaultMargins(false);
        return g;
    }

    private GridLayout.LayoutParams cell(int span) {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, span, 1f));
        lp.width = 0;
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        return lp;
    }

    private TextView header(String s) {
        TextView t = text(s, 12, DIM);
        t.setLetterSpacing(0.1f);
        t.setPadding(0, dp(12), 0, dp(6));
        return t;
    }

    private TextView number(LinearLayout parent, String label) {
        LinearLayout c = column();
        TextView v = text("—", 32, Color.WHITE);
        c.addView(v);
        c.addView(text(label, 11, DIM));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(28);
        lp.topMargin = dp(6);
        parent.addView(c, lp);
        return v;
    }

    private TextView chip(LinearLayout parent) {
        TextView t = text("", 13, DIM);
        t.setPadding(dp(10), dp(5), dp(10), dp(5));
        t.setBackground(box(BTN, BTN));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        parent.addView(t, lp);
        return t;
    }

    private static void setChip(TextView t, String s, boolean ok) {
        t.setText("● " + s);
        t.setTextColor(ok ? GOOD : BAD);
    }

    private TextView text(String s, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private GradientDrawable box(int fill, int edge) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(10));
        g.setStroke(dp(1), edge);
        return g;
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
