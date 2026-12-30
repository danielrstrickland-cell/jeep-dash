package com.strickland.jeepdash;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.core.CenterLogs;

import java.util.List;
import java.util.TimeZone;

/**
 * Logs, on its own screen (Home, Logs tile): every file the app writes, newest first, with the same actions as the Jeep
 * Center's Logs tab: tap a file to share it, Share all unsent, Save diagnostics log now, Debug bundle and Refresh. The files
 * are listed off the main thread and the screen is rebuilt once when the list arrives.
 */
public class LogsActivity extends GlassActivity {
    private final LogKit kit = new LogKit(this);
    private List<CenterLogs.Entry> entries;         // null while loading
    private boolean alive = true, loading;

    @Override protected String screenTitle() { return "Logs"; }

    @Override
    protected String screenSubtitle() { return entries == null ? "Share and debug" : CenterLogs.summary(entries); }

    @Override
    protected void onCreate(android.os.Bundle b) {
        super.onCreate(b);
        kit.onChanged = this::reload;
    }

    @Override
    protected void onStart() {
        super.onStart();
        reload();
    }

    @Override
    protected void onDestroy() {
        alive = false;
        super.onDestroy();
    }

    /** How many logs are listed, newest first; the button under them adds more. */
    private static final int MORE = 60;
    private int limit = MORE;

    private void reload() {
        if (loading) return;
        loading = true;
        new Thread(() -> {
            List<CenterLogs.Entry> all = LogKit.allLogs(this);
            main.post(() -> {
                loading = false;
                if (!alive) return;
                entries = all;
                rebuild();
            });
        }, "logs-list").start();
    }

    @Override
    protected void buildBody(LinearLayout body) {
        kit.service = service;
        LinearLayout top = glassPanel(ink.info, 0.9f, 0f, 0.7f);
        top.addView(caps("Share and debug"));
        String line = (entries == null ? "Reading the files…" : CenterLogs.summary(entries)) + "  ·  auto-share: " + DriveShare.status(this);
        TextView s = HomeGlassUi.text(this, line, 14, ink.dim, HomeGlassUi.REG);
        s.setSingleLine(false);
        s.setPadding(0, px(8), 0, px(16));
        top.addView(s);
        LinearLayout bar = new LinearLayout(this);
        TextView all = pill("Share all unsent", PRIMARY);
        all.setOnClickListener(v -> { kit.service = service; kit.shareUnsent(); });
        TextView bundle = pill("Debug bundle", PLAIN);
        bundle.setOnClickListener(v -> { kit.service = service; kit.debugBundle(); });
        TextView save = pill("Save diagnostics log now", PLAIN);
        save.setOnClickListener(v -> { kit.service = service; kit.saveDiag(); });
        TextView refresh = pill("Refresh", PLAIN);
        refresh.setOnClickListener(v -> reload());
        TextView downloads = pill("Downloads", PLAIN);
        downloads.setOnClickListener(v -> startActivity(new android.content.Intent(this, DownloadsActivity.class)));
        boolean narrow = getResources().getConfiguration().screenWidthDp < 600;       // a phone held upright: one button under another
        bar.setOrientation(narrow ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        for (View b : new View[]{all, bundle, save, refresh, downloads}) {
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(narrow ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (narrow) l.bottomMargin = px(8); else l.rightMargin = px(12);
            bar.addView(b, l);
        }
        top.addView(bar);
        body.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout list = glassPanel(0, 0, 0, 0);
        list.addView(caps(entries == null ? "Every log" : "Every log · " + entries.size()));
        if (entries != null && entries.isEmpty()) {
            TextView t = HomeGlassUi.text(this, "No logs yet.", 15, ink.dim, HomeGlassUi.REG);
            t.setPadding(0, px(16), 0, 0);
            list.addView(t);
        }
        if (entries != null) {
            boolean first = true;
            int shown = 0;
            for (CenterLogs.Entry e : entries) {
                if (shown++ == limit) {          // hundreds of rows at once held the screen for over a second
                    TextView more = pill("Show older logs (" + (entries.size() - limit) + ")", PLAIN);
                    more.setOnClickListener(v -> { limit += MORE; rebuild(); });
                    LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    m.topMargin = px(16);
                    list.addView(more, m);
                    break;
                }
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                l.topMargin = px(first ? 14 : 8);
                first = false;
                list.addView(row(e), l);
            }
        }
        TextView note = HomeGlassUi.text(this, "Tap a file to share it; Replay plays a drive or capture back on the dash. Every log the app writes is here: drive logs, captures, engine tests and tools, backup checks, Diag REC, "
                + "link log, crash reports, performance and graphics logs, probes, scans, power runs, brake tests, trail logs. Files live in Downloads/JeepDash; "
                + "crash reports and misfire captures are also kept in the app's own folder. The debug bundle is one zip for a bug report.", 12, ink.faint, HomeGlassUi.REG);
        note.setSingleLine(false);
        note.setPadding(0, px(16), 0, 0);
        list.addView(note);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ll.topMargin = px(16);
        body.addView(list, ll);
    }

    private View row(CenterLogs.Entry e) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        box(r, 16, 11);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(HomeGlassUi.text(this, e.kind.label, 16, ink.text, HomeGlassUi.REG));
        TextView name = HomeGlassUi.text(this, e.name, 12, ink.faint, HomeGlassUi.REG);
        name.setPadding(0, px(2), 0, 0);
        left.addView(name);
        r.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (ReplayActivity.canReplay(e)) {
            TextView replay = pill("Replay", PLAIN);
            replay.setOnClickListener(v -> startActivity(ReplayActivity.intent(this, e)));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.rightMargin = px(12);
            r.addView(replay, rp);
        }
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        right.addView(HomeGlassUi.text(this, CenterLogs.sizeText(e.size), 15, ink.text, HomeGlassUi.LIGHT));
        TextView when = HomeGlassUi.text(this, com.strickland.jeepdash.core.LogNames.when(e.timeMs, TimeZone.getDefault()), 12, ink.dim, HomeGlassUi.REG);
        when.setPadding(0, px(2), 0, 0);
        right.addView(when);
        r.addView(right);
        r.setOnClickListener(v -> kitShare(e));
        r.setOnLongClickListener(v -> { kitShare(e); return true; });
        return r;
    }

    private void kitShare(CenterLogs.Entry e) { kit.service = service; kit.shareEntry(e); }
}
