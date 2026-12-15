package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.strickland.jeepdash.core.DownloadPolicy;
import com.strickland.jeepdash.core.DownloadQueue;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Downloads screen: every job of the shared download service in one list, in the Jeep Center's black monospace look. Running jobs
 * (progress bar, MB done of total, speed, time left), waiting ones with the reason, paused, failed with the reason, and the ones that
 * finished or were cancelled recently. Per job: Pause, Resume, Retry, Cancel (asks first for a big one) and Move to top (ahead of the
 * other jobs of its lane; the manual and the maps are separate lanes and run side by side). Top right: Pause all / Resume all. The queue
 * is saved by the service, so the list is still here after the app restarts. Every action is logged with the tag DLQ by the service.
 * Reached from the notification, Jeep Center (Logs tab), the Map tab's Download area card and the Manual's download box.
 */
public class DownloadsActivity extends Activity {
    private static final int BG = Color.BLACK, PANEL = Color.rgb(16, 16, 16), EDGE = Color.rgb(40, 40, 40), TEXT = Color.rgb(235, 235, 235),
            DIM = Color.rgb(130, 135, 140), HEAD = Color.rgb(110, 150, 200), GOOD = Color.rgb(60, 220, 120), AMBER = Color.rgb(250, 190, 40),
            RED = Color.rgb(230, 70, 70), BTN = Color.rgb(28, 28, 28), TRACK = Color.rgb(34, 34, 34);

    /** Opens the screen from anywhere. */
    static void open(Context c) {
        Intent i = new Intent(c, DownloadsActivity.class);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private float dp;
    private LinearLayout list;
    private TextView noteView, toggle;
    private String shownSig = "";
    private boolean visible;

    /** The views of one row that change while it runs, so a refresh does not rebuild (and swallow a tap on) the buttons. */
    private static final class Live {
        TextView status, line, stats;
        LinearLayout track;
        View fill, rest;
    }

    private final Map<String, Live> live = new HashMap<>();

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            render();
            main.postDelayed(this, 1000);
        }
    };
    private final Runnable changed = this::render;

    @Override
    public void onBackPressed() { finish(); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        dp = getResources().getDisplayMetrics().density;
        setContentView(build());
        handleIntent(getIntent());
        Diag.info("CENTER", "Downloads opened");
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleIntent(i);
    }

    /** The "tap to continue" notification (Android's six-hour limit) opens this screen with the resume extra. */
    private void handleIntent(Intent i) {
        if (i != null && i.getBooleanExtra(DownloadService.EXTRA_RESUME, false)) {
            i.removeExtra(DownloadService.EXTRA_RESUME);
            DownloadService.resume(this);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        DownloadService.addListener(changed);
        DownloadService.resumeIfWanted(this);
        shownSig = "";
        main.post(tick);
    }

    @Override
    protected void onStop() {
        visible = false;
        DownloadService.removeListener(changed);
        main.removeCallbacks(tick);
        super.onStop();
    }

    // ---------------- layout ----------------

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(px(10), px(8), px(10), px(8));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = button("Back");
        back.setOnClickListener(v -> finish());
        bar.addView(back, gapped());
        TextView title = mono("Downloads", 18, TEXT, true);
        title.setPadding(px(12), 0, px(8), 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        toggle = button("Pause all");
        toggle.setOnClickListener(v -> DownloadService.setPausedAll(this, !DownloadService.pausedAll()));
        bar.addView(toggle, gapped());
        root.addView(bar);
        noteView = mono("", 12, AMBER, false);
        noteView.setPadding(px(6), px(4), px(6), px(2));
        root.addView(noteView);
        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        Ui.fitSystemBars(root);
        return root;
    }

    // ---------------- drawing the list ----------------

    private static final String[] SECTIONS = {"RUNNING", "WAITING", "PAUSED", "FAILED"};

    private static int section(DownloadService.Row r) {
        if (r.failed) return 3;
        switch (r.state) {
            case RUNNING: case WAITING_WIFI: case BACKOFF: return 0;
            case PAUSED: case TIMED_OUT: return 2;
            case LOW_STORAGE: case ERROR: return 3;
            default: return 1;
        }
    }

    private void render() {
        boolean all = DownloadService.pausedAll();
        toggle.setText(all ? "Resume all" : "Pause all");
        toggle.setBackgroundColor(all ? Color.rgb(60, 90, 140) : BTN);
        String note = DownloadService.note();
        noteView.setText(note);
        noteView.setVisibility(note.isEmpty() ? View.GONE : View.VISIBLE);
        List<DownloadService.Row> rows = DownloadService.rows();
        List<DownloadQueue.Recent> recent = DownloadService.recent();
        StringBuilder sig = new StringBuilder(all ? "P|" : "R|");
        for (DownloadService.Row r : rows) sig.append(r.id).append(':').append(r.state).append(':').append(r.failed).append(':').append(r.pausedOwn).append(':').append(r.big).append(';');
        for (DownloadQueue.Recent r : recent) sig.append(r.id).append(r.endedMs).append(';');
        if (!sig.toString().equals(shownSig)) {
            shownSig = sig.toString();
            rebuild(rows, recent, all);
        }
        for (DownloadService.Row r : rows) update(r);
    }

    private void rebuild(List<DownloadService.Row> rows, List<DownloadQueue.Recent> recent, boolean all) {
        list.removeAllViews();
        live.clear();
        boolean any = false;
        for (int s = 0; s < SECTIONS.length; s++) {
            List<DownloadService.Row> in = new ArrayList<>();
            for (DownloadService.Row r : rows) if (section(r) == s) in.add(r);
            if (in.isEmpty()) continue;
            any = true;
            list.addView(mono(SECTIONS[s] + " (" + in.size() + ")", 12, HEAD, true), pad(px(6), px(10), px(6), px(2)));
            for (DownloadService.Row r : in) list.addView(rowView(r, rows), pad(0, px(3), 0, px(3)));
        }
        if (!recent.isEmpty()) {
            any = true;
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(mono("DONE RECENTLY (" + recent.size() + ")", 12, HEAD, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView clear = button("Clear list");
            clear.setOnClickListener(v -> { DownloadService.clearRecent(this); shownSig = ""; render(); });
            head.addView(clear);
            list.addView(head, pad(px(6), px(12), px(6), px(2)));
            SimpleDateFormat f = new SimpleDateFormat("EEE h:mm a", Locale.US);
            for (DownloadQueue.Recent r : recent) {
                boolean done = "Done".equals(r.result);
                TextView t = mono(r.result + " · " + r.title + " · " + f.format(new Date(r.endedMs)) + (r.detail.isEmpty() ? "" : "\n" + r.detail), 12, done ? GOOD : DIM, false);
                t.setPadding(px(10), px(6), px(10), px(6));
                t.setBackgroundColor(PANEL);
                list.addView(t, pad(0, px(3), 0, px(3)));
            }
        }
        if (!any) {
            TextView t = mono("Nothing is downloading. Downloads you start (the manual, a map area, the Butler voice) show up here, "
                    + "and stay here after the app restarts.", 13, DIM, false);
            t.setPadding(px(8), px(14), px(8), px(8));
            list.addView(t);
        }
        list.addView(mono("ADDRESS PACKS (street address search, offline)", 12, HEAD, true), pad(px(6), px(14), px(6), px(2)));
        for (final com.strickland.jeepdash.core.AddressSources.County cty : com.strickland.jeepdash.core.AddressSources.COUNTIES) {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackgroundColor(PANEL);
            box.setPadding(px(10), px(8), px(10), px(8));
            String have = AddressPack.summary(this, cty);
            boolean queued = DownloadService.isQueued(cty.id);
            box.addView(mono(cty.name, 14, TEXT, true));
            box.addView(mono(queued ? "In the list above." : have.isEmpty() ? "Not downloaded. About " + Math.round(cty.estPointsMb + cty.estRangesMb) + " MB on Wi-Fi."
                    : "Done: " + have, 12, have.isEmpty() ? DIM : GOOD, false));
            box.addView(mono("Source: " + cty.license, 11, DIM, false));
            if (!queued) {
                TextView b = button(have.isEmpty() ? "Download" : "Download again");
                b.setOnClickListener(v -> {
                    if (!have.isEmpty()) AddressPack.reset(this, cty);
                    AddressJob.enqueue(this, cty, true);
                    shownSig = "";
                    render();
                });
                box.addView(b, pad(0, px(6), 0, 0));
            }
            list.addView(box, pad(0, px(3), 0, px(3)));
        }
        list.addView(mono("The manual and the maps download side by side, each in its own lane with its own speed limits (charm.li 2 at a time, "
                + "2 requests a second). A job waiting for Wi-Fi or a busy server does not hold up the other lanes. Move to top puts a job "
                + "ahead of the other jobs of its own lane. Pause keeps what is already downloaded; Cancel takes the job out of the list "
                + "but keeps what it stored, so starting it again carries on.", 11, DIM, false), pad(px(8), px(14), px(8), px(10)));
    }

    private View rowView(final DownloadService.Row r, List<DownloadService.Row> all) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(PANEL);
        c.setPadding(px(10), px(8), px(10), px(8));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.addView(mono(r.title, 14, TEXT, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(mono(r.laneLabel, 11, DIM, false));
        c.addView(head);
        Live lv = new Live();
        lv.status = mono("", 13, TEXT, false);
        c.addView(lv.status, pad(0, px(2), 0, 0));
        lv.line = mono("", 11, DIM, false);
        c.addView(lv.line);
        lv.track = new LinearLayout(this);
        lv.track.setBackgroundColor(TRACK);
        lv.fill = new View(this);
        lv.rest = new View(this);
        lv.fill.setBackgroundColor(GOOD);
        lv.track.addView(lv.fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0));
        lv.track.addView(lv.rest, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(6));
        tp.setMargins(0, px(5), 0, px(3));
        c.addView(lv.track, tp);
        lv.stats = mono("", 12, DIM, false);
        c.addView(lv.stats);
        live.put(r.id, lv);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        boolean running = section(r) == 0;
        if (r.failed) {
            btns.addView(rowButton("Retry", () -> DownloadService.resumeJob(this, r.id, true)), gapped());
        } else if (running || r.state == DownloadService.State.QUEUED) {
            btns.addView(rowButton("Pause", () -> DownloadService.pauseJob(this, r.id)), gapped());
        } else {
            btns.addView(rowButton("Resume", () -> DownloadService.resumeJob(this, r.id, false)), gapped());
        }
        if (canMoveUp(r, all)) btns.addView(rowButton("Move to top", () -> DownloadService.moveToTop(this, r.id)), gapped());
        btns.addView(rowButton("Cancel", () -> askCancel(r)), gapped());
        c.addView(btns, pad(0, px(4), 0, 0));
        return c;
    }

    /** True when another job of the same lane is ahead of this one in the queue. */
    private static boolean canMoveUp(DownloadService.Row r, List<DownloadService.Row> all) {
        for (DownloadService.Row o : all) {
            if (o.id.equals(r.id)) return false;
            if (o.lane.equals(r.lane)) return true;
        }
        return false;
    }

    private void askCancel(final DownloadService.Row r) {
        if (!r.big) { DownloadService.cancelJob(this, r.id); return; }
        String size = DownloadPolicy.sizeText(Math.max(0, r.bytes), r.bytesTotal);
        new AlertDialog.Builder(this).setTitle("Cancel " + r.title + "?")
                .setMessage((size.isEmpty() ? "This is a big download. " : "This is a big download (" + size + "). ")
                        + "Cancel takes it out of the list. What it already stored stays on the tablet, and starting it again carries on from there.")
                .setPositiveButton("Cancel download", (d, w) -> DownloadService.cancelJob(this, r.id))
                .setNegativeButton("Keep it", null).show();
    }

    /** Refreshes the texts and the bar of one row in place. */
    private void update(DownloadService.Row r) {
        Live lv = live.get(r.id);
        if (lv == null) return;
        int col;
        String status;
        if (r.failed) { status = r.reason; col = RED; }
        else switch (r.state) {
            case RUNNING: status = "Downloading"; col = GOOD; break;
            case WAITING_WIFI: status = "Waiting for Wi-Fi"; col = AMBER; break;
            case BACKOFF: status = "Site is busy, waiting to retry"; col = AMBER; break;
            case PAUSED: case TIMED_OUT: status = r.reason; col = DIM; break;
            default: status = r.reason; col = AMBER;
        }
        lv.status.setText(status);
        lv.status.setTextColor(col);
        lv.line.setText(r.line);
        lv.line.setVisibility(r.line.isEmpty() ? View.GONE : View.VISIBLE);
        float f = (float) Math.max(0, Math.min(1, r.fraction < 0 ? 0 : r.fraction));
        ((LinearLayout.LayoutParams) lv.fill.getLayoutParams()).weight = f;
        ((LinearLayout.LayoutParams) lv.rest.getLayoutParams()).weight = 1 - f;
        lv.fill.setBackgroundColor(r.failed ? RED : r.state == DownloadService.State.RUNNING ? GOOD : AMBER);
        lv.track.requestLayout();
        List<String> parts = new ArrayList<>();
        if (r.fraction >= 0) parts.add(Math.round(r.fraction * 100) + "%");
        String size = DownloadPolicy.sizeText(r.bytes, r.bytesTotal);
        if (!size.isEmpty()) parts.add(size);
        if (r.state == DownloadService.State.RUNNING) {
            String sp = DownloadPolicy.speedText(r.bps);
            if (!sp.isEmpty()) parts.add(sp);
            String eta = DownloadPolicy.etaText(r.eta);
            if (!eta.isEmpty()) parts.add(eta);
        }
        StringBuilder sb = new StringBuilder();
        for (String p : parts) { if (sb.length() > 0) sb.append("  ·  "); sb.append(p); }
        lv.stats.setText(sb);
        lv.stats.setVisibility(sb.length() == 0 ? View.GONE : View.VISIBLE);
    }

    // ---------------- views ----------------

    private int px(int v) { return Math.round(v * dp); }

    private TextView mono(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        return t;
    }

    private TextView button(String s) {
        TextView t = mono(s, 14, TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(12), px(8), px(12), px(8));
        t.setBackgroundColor(BTN);
        t.setClickable(true);
        return t;
    }

    private TextView rowButton(String s, final Runnable action) {
        TextView t = button(s);
        t.setTextSize(13);
        t.setMinHeight(px(40));
        t.setOnClickListener(v -> { action.run(); shownSig = ""; main.postDelayed(this::render, 150); });
        return t;
    }

    private LinearLayout.LayoutParams gapped() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(px(3), px(4), px(3), px(4));
        return lp;
    }

    private LinearLayout.LayoutParams pad(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }
}
