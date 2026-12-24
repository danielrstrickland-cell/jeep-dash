package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.LabDecode;
import com.strickland.jeepdash.core.LabExport;
import com.strickland.jeepdash.core.LabQueue;
import com.strickland.jeepdash.core.LabSnapshot;
import com.strickland.jeepdash.core.LabSource;
import com.strickland.jeepdash.core.LabTrace;
import com.strickland.jeepdash.core.LabWatch;
import com.strickland.jeepdash.core.ValueScan;
import com.strickland.jeepdash.core.Vehicle;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.function.Supplier;

/**
 * The Lab screen (Home, Lab tile; the Jeep and the Cayenne, reads only): a screen for debugging and decoding. Explorer (pick a source, read once or watch),
 * watch list with sparklines and the owner's labels, snapshots with a diff, export for sending off, and a trace viewer. All the logic is
 * in core ({@code Lab*}); the frames it can send are only those of {@code Protocols.allowedLab}. It reads only while it is on screen: the
 * LabActivity calls {@link #tick} every 300 ms, which renews the read lease in {@link LabQueue} (it runs out 3 s after the screen goes).
 */
final class LabView extends LinearLayout {
    private final int TEXT, DIM, HEAD, GOOD, AMBER, BTN, ON, RAW;
    private static final int[] TRACE_LINES = {50, 100, 200, 500};

    private final HomeGlassUi.Ink ink;
    private final Activity act;
    private final Supplier<LinkService> svc;
    private final SharedPreferences prefs;
    private final float dp;
    private final Vehicle vehicle = Catalog.vehicle();

    private LabWatch watch;
    private List<LabSnapshot> snaps;
    private final boolean cayenne = vehicle == Vehicle.PORSCHE;      // the Cayenne reads KWP measured-value groups; the Jeep reads SCI ids and memory
    private LabSource.Kind kind = cayenne ? LabSource.Kind.GROUP : LabSource.Kind.F4;
    private boolean word;
    private LabSource shown;                    // the explorer's source (and the next one in word view)
    private List<LabSource> asked = new ArrayList<>();
    private long askedAt;
    private int selA = -1, selB = -1, traceN = 1;
    private boolean sweepPending;
    private String sweepNote = "";
    private String lastName, lastText, lastMime;
    private long lastWatchDraw, lastTraceDraw;

    private TextView kindBtn, wordBtn, result, diffText, traceView, exportInfo, sweepInfo, nBtn;
    private EditText addr, noteIn, traceFilter;
    private LinearLayout watchHolder, snapHolder;

    LabView(Activity act, Supplier<LinkService> svc, HomeGlassUi.Ink ink) {
        super(act);
        this.ink = ink;
        boolean day = ink.day;
        TEXT = ink.text; DIM = ink.dim; BTN = ink.chip;
        HEAD = day ? 0xFF2F6FE0 : ink.info;
        GOOD = day ? 0xFF1F9D5B : ink.good;
        AMBER = day ? 0xFFC98200 : ink.warn;
        ON = day ? 0x553B6FE0 : 0xFF3C5A8C;
        RAW = day ? 0xFF2E7D4F : 0xFF46C078;
        this.act = act;
        this.svc = svc;
        this.dp = act.getResources().getDisplayMetrics().density;
        this.prefs = act.getSharedPreferences("lab", Context.MODE_PRIVATE);
        watch = LabWatch.load(prefs.getString("watch", ""));
        snaps = LabSnapshot.loadAll(prefs.getString("snaps", ""));
        setOrientation(VERTICAL);
        build();
    }

    // ---------------- build ----------------

    private void build() {
        addView(text(cayenne
                ? "A screen for debugging and decoding. Reads only: it can ask the engine computer for measured-value groups 01-FF (the same request live data sends), "
                  + "and nothing else; it never writes, adapts or runs a test. It reads only while this screen is open, one group about every 0.6 s, in between the normal live-data reads."
                : "A screen for debugging and decoding. Reads only: it can ask the engine computer for F4 live-data ids 00-EF, command 14 ids 01-69, "
                  + "1A and 22 parameters 01-04, RAM $8000-$8A4B and flash banks 0-3, and nothing else; it never writes or runs a test. "
                  + "It reads only while this screen is open, one value about every 0.6 s, in between the normal live-data reads.", 12, DIM, false), pad(8, 6, 8, 6));

        // sniff drives
        LinearLayout ts = card("Sniff drives  (record while you drive, behind any screen; reads only)");
        ts.addView(text("Finds out what the engine computer's unmapped values are. Record next runs the drives in order: one wide drive (every unmapped value, "
                + "each about every minute and a half, to find the ones that change at all), then those in sections of 12, then what is still unexplained in "
                + "sections of 6, then 3, each read faster. Tap it when you get in and just drive; it stops and saves by itself 5 minutes after key off, and Home's "
                + "Sniff button does the same. Trans only records the transmission values (two bit fields about every 1.4 s, governor pressure, switches). "
                + "Each report gives a best guess for every value that changed. Other gauges update a little slower while it records.", 12, DIM, false), pad(8, 0, 8, 4));
        LinearLayout r0 = row();
        sniffBtn = button("Record next");
        sniffBtn.setOnClickListener(v -> sniffToggle());
        r0.addView(sniffBtn, gap());
        TextView tr0 = button("Trans only");
        tr0.setOnClickListener(v -> {
            LinkService s = svc.get();
            if (s == null) return;
            toast(s.sniff().running() ? "Already recording" : s.startSniff(com.strickland.jeepdash.core.TransSniff.Plan.trans()) ? "Recording the transmission values" : "Needs the Jeep's dongle linked");
            redrawSniff();
        });
        r0.addView(tr0, gap());
        TextView rp = button("Last report");
        rp.setOnClickListener(v -> { sniffShown = sniffShown == 1 ? 0 : 1; redrawSniff(); });
        r0.addView(rp, gap());
        TextView fd = button("Findings");
        fd.setOnClickListener(v -> { sniffShown = sniffShown == 2 ? 0 : 2; redrawSniff(); });
        r0.addView(fd, gap());
        TextView shr = button("Share");
        shr.setOnClickListener(v -> shareSniff());
        r0.addView(shr, gap());
        TextView rs = button("Start over");
        rs.setOnClickListener(v -> new android.app.AlertDialog.Builder(act).setMessage("Forget the sniff drives so far and begin again with the wide drive? Saved files are kept.")
                .setPositiveButton("Start over", (d, w) -> { LinkService s = svc.get(); if (s != null) { s.resetSniffCampaign(); redrawSniff(); } })
                .setNegativeButton("Cancel", null).show());
        r0.addView(rs, gap());
        ts.addView(r0);
        sniffInfo = mono("", 12, AMBER, false);
        sniffInfo.setPadding(px(8), px(2), px(8), px(4));
        ts.addView(sniffInfo);
        sniffText = mono("", 11, TEXT, false);
        sniffText.setPadding(px(8), px(2), px(8), px(8));
        ts.addView(sniffText);
        redrawSniff();

        // explorer
        LinearLayout ex = card("Explorer");
        LinearLayout r1 = row();
        kindBtn = button(kind.title);
        kindBtn.setOnClickListener(v -> {
            List<LabSource.Kind> ks = new ArrayList<>();
            for (LabSource.Kind k : LabSource.Kind.values()) if ((k == LabSource.Kind.GROUP) == cayenne) ks.add(k);      // each car has its own kinds
            kind = ks.get((ks.indexOf(kind) + 1) % ks.size());
            kindBtn.setText(kind.title);
            addr.setText(String.format(Locale.US, "%0" + (kind == LabSource.Kind.RAM ? 4 : kind == LabSource.Kind.FLASH ? 5 : 2) + "X", kind.first));
        });
        r1.addView(kindBtn, gap());
        addr = edit("hex", cayenne ? "01" : "00");
        r1.addView(addr, new LayoutParams(px(120), ViewGroup.LayoutParams.WRAP_CONTENT));
        wordBtn = button("word (+1)");
        wordBtn.setOnClickListener(v -> { word = !word; wordBtn.setBackground(HomeGlassUi.fill(act, word ? ON : BTN, 14)); });
        if (!cayenne) r1.addView(wordBtn, gap());        // a pair of Cayenne groups does not read as one value
        TextView once = button("Read once");
        once.setOnClickListener(v -> readOnce());
        r1.addView(once, gap());
        TextView add = button("+ Watch");
        add.setOnClickListener(v -> addWatch());
        r1.addView(add, gap());
        ex.addView(r1);
        result = mono(cayenne ? "Type a group (hex, 01-FF) and tap Read once. Each slot shows its kind byte, both number bytes and the reading where the kind is understood."
                : "Pick a source and tap Read once. F4 00-EF, 14 01-69, 1A/22 01-04, RAM 8000-8A4B, flash 00000-3FFFF.", 12, DIM, false);
        result.setPadding(px(8), px(4), px(8), px(8));
        ex.addView(result);

        // watch list
        LinearLayout wl = card("Watch list  (up to " + LabWatch.MAX + ", read one by one, about 1.7 per second in all)");
        watchHolder = new LinearLayout(act);
        watchHolder.setOrientation(VERTICAL);
        wl.addView(watchHolder);
        redrawWatch();

        // snapshots
        LinearLayout sn = card("Snapshots  (change one thing, take another, diff: the byte that moved is the clue)");
        noteIn = edit("note: brake pressed, A/C on ...", "");
        noteIn.setInputType(InputType.TYPE_CLASS_TEXT);
        sn.addView(noteIn, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout r2 = row();
        TextView s1 = button("Snapshot watch list");
        s1.setOnClickListener(v -> snapshotWatch());
        r2.addView(s1, gap());
        TextView s2 = button("Sweep F4 01-EF (about 1 min)");
        s2.setOnClickListener(v -> sweep());
        if (!cayenne) r2.addView(s2, gap());          // the sweep is the Jeep's F4 table; the Cayenne has Scan all values in the Center
        TextView df = button("Diff A to B");
        df.setOnClickListener(v -> diff());
        r2.addView(df, gap());
        TextView del = button("Delete A and B");
        del.setOnClickListener(v -> deleteSelected());
        r2.addView(del, gap());
        sn.addView(r2);
        sweepInfo = mono("", 12, AMBER, false);
        sweepInfo.setPadding(px(8), 0, px(8), px(4));
        sn.addView(sweepInfo);
        snapHolder = new LinearLayout(act);
        snapHolder.setOrientation(VERTICAL);
        sn.addView(snapHolder);
        redrawSnaps();
        diffText = mono("", 12, AMBER, false);
        diffText.setPadding(px(8), px(4), px(8), px(8));
        sn.addView(diffText);

        // export
        LinearLayout xp = card("Export  (labels, snapshots and the watch log, to Downloads/JeepDash, named \"" + vehicle.logTag() + " lab-date\")");
        LinearLayout r3 = row();
        TextView csv = button("Export CSV");
        csv.setOnClickListener(v -> export(false));
        r3.addView(csv, gap());
        TextView js = button("Export JSON");
        js.setOnClickListener(v -> export(true));
        r3.addView(js, gap());
        TextView sh = button("Share last export");
        sh.setOnClickListener(v -> shareLast());
        r3.addView(sh, gap());
        TextView clr = button("Clear watch log");
        clr.setOnClickListener(v -> { watch.clearLog(); toast("Watch log cleared"); redrawExportInfo(); });
        r3.addView(clr, gap());
        xp.addView(r3);
        exportInfo = mono("", 12, DIM, false);
        exportInfo.setPadding(px(8), px(2), px(8), px(8));
        xp.addView(exportInfo);
        redrawExportInfo();

        // trace
        LinearLayout tr = card("Trace  (what was sent to the dongle and what came back)");
        LinearLayout r4 = row();
        traceFilter = edit("command: f4 14 26 1a ...", "");
        r4.addView(traceFilter, new LayoutParams(px(220), ViewGroup.LayoutParams.WRAP_CONTENT));
        nBtn = button("last " + TRACE_LINES[traceN]);
        nBtn.setOnClickListener(v -> { traceN = (traceN + 1) % TRACE_LINES.length; nBtn.setText("last " + TRACE_LINES[traceN]); redrawTrace(); });
        r4.addView(nBtn, gap());
        TextView rf = button("Refresh");
        rf.setOnClickListener(v -> redrawTrace());
        r4.addView(rf, gap());
        tr.addView(r4);
        traceView = mono("", 10, RAW, false);
        traceView.setPadding(px(8), px(2), px(8), px(8));
        tr.addView(traceView);
        redrawTrace();
    }

    // ---------------- the tab is showing ----------------

    /** Called every 300 ms by LabActivity while the screen is showing. */
    void tick() {
        LinkService s = svc.get();
        if (s == null) return;
        LabQueue q = s.lab();
        long now = LinkService.now();
        q.show(watch.sources(), now);
        boolean got = false;
        for (LabQueue.Result r : q.drain()) {
            watch.record(r, System.currentTimeMillis());
            got = true;
        }
        if (got) redrawResult(q);
        if (got && now - lastWatchDraw > 900) { lastWatchDraw = now; redrawWatch(); redrawExportInfo(); }
        if (now - lastTraceDraw > 2000) { lastTraceDraw = now; redrawTrace(); }
        if (now - lastSniffDraw > 900) { lastSniffDraw = now; redrawSniff(); }
        if (sweepPending) {
            ValueScan sc = s.scan();
            if (s.scanRunning() && sc != null) sweepInfo.setText("Sweeping: " + sc.progress());
            else if (sc != null && sc.pass() >= 1) {
                sweepPending = false;
                LabSnapshot snap = LabSnapshot.fromScan(sc, 0, System.currentTimeMillis(), sweepNote);
                sweepInfo.setText("Sweep done: " + snap.size() + " ids answered. " + sc.progress());
                if (snap.size() > 0) addSnapshot(snap);
                s.logCenter("Lab sweep snapshot: " + snap.size() + " values");
            }
        }
    }

    // ---------------- sniff drives ----------------

    private TextView sniffBtn, sniffInfo, sniffText;
    private long lastSniffDraw;
    /** 0 nothing, 1 the last report, 2 the findings so far. */
    private int sniffShown;
    private boolean sniffWas;

    private void sniffToggle() {
        LinkService s = svc.get();
        if (s == null) return;
        boolean was = s.sniff().running();
        Toast.makeText(act, s.sniffToggle(), Toast.LENGTH_LONG).show();
        if (was) sniffShown = 1;
        redrawSniff();
    }

    private void redrawSniff() {
        if (sniffInfo == null) return;
        LinkService s = svc.get();
        if (s != null) s.sniffCheck();
        boolean on = s != null && s.sniff().running();
        if (sniffWas && !on) sniffShown = 1;                    // it ended by itself: show what it found
        sniffWas = on;
        sniffBtn.setText(on ? "Stop and save" : "Record next");
        sniffBtn.setBackground(HomeGlassUi.fill(act, on ? ON : BTN, 14));
        sniffInfo.setText(s == null ? "" : on ? s.sniff().status(LinkService.now()) : s.sniffCampaign().nextLine());
        String rep = prefs.getString("sniff_report", "");
        sniffText.setText(sniffShown == 0 ? "" : sniffShown == 2 ? (s == null ? "" : s.sniffCampaign().summary()) : rep.isEmpty() ? "No report yet." : rep);
    }

    private void shareSniff() {
        LinkService s = svc.get();
        String rep = sniffShown == 2 && s != null ? s.sniffCampaign().summary() : prefs.getString("sniff_report", "");
        if (rep.isEmpty()) { toast("No report yet"); return; }
        try {
            act.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Jeep sniff report").putExtra(Intent.EXTRA_TEXT, rep.length() > 100000 ? rep.substring(0, 100000) : rep), "Share report"));
        } catch (RuntimeException e) {
            toast("Could not share: " + e.getMessage());
        }
    }

    /** The screen was left or went to the background: nothing more is read. */
    void stop() {
        LinkService s = svc.get();
        if (s != null) s.lab().hide();
        save();
    }

    // ---------------- explorer ----------------

    private LabSource parseSource() {
        try {
            return LabSource.of(kind, Integer.parseInt(addr.getText().toString().trim().replace("$", "").replace("0x", ""), 16));
        } catch (IllegalArgumentException e) {
            toast(String.format(Locale.US, "%s: use hex from %X to %X", kind.title, kind.first, kind.last));
            return null;
        }
    }

    private List<LabSource> sources(LabSource s) {
        List<LabSource> l = new ArrayList<>();
        l.add(s);
        if (word && s.next() != null) l.add(s.next());
        return l;
    }

    private void readOnce() {
        LinkService s = svc.get();
        if (s == null || !s.labAvailable()) { toast(s == null ? "Not linked to the car yet" : s.noDongleWhy()); return; }
        LabSource src = parseSource();
        if (src == null) return;
        asked = sources(src);
        askedAt = LinkService.now();
        shown = src;
        s.lab().touch(askedAt);
        for (LabSource a : asked) s.lab().readOnce(a, askedAt);
        s.logCenter("Lab read once " + src.key() + (word ? " +1" : ""));
        result.setTextColor(DIM);
        result.setText("Reading " + src.key() + " ...");
    }

    private void addWatch() {
        LabSource src = parseSource();
        if (src == null) return;
        for (LabSource a : sources(src)) {
            if (watch.contains(a)) continue;
            if (!watch.add(a)) { toast("The watch list is full (" + LabWatch.MAX + ")"); break; }
        }
        save();
        redrawWatch();
    }

    private void redrawResult(LabQueue q) {
        if (asked.isEmpty()) return;
        List<LabQueue.Result> got = new ArrayList<>();
        for (LabSource a : asked) {
            LabQueue.Result r = q.latest(a);
            if (r != null && r.atMs >= askedAt) got.add(r);
        }
        if (got.size() < asked.size() && now() - askedAt < 4000) return;
        StringBuilder sb = new StringBuilder();
        byte[] all = new byte[0];
        for (LabSource a : asked) {
            LabQueue.Result r = q.latest(a);
            sb.append(a.key()).append("  ").append(r == null || r.atMs < askedAt ? "no answer" : r.reply == null ? "no answer" :
                    "reply " + LabDecode.hex(r.reply)).append('\n');
            if (r != null && r.atMs >= askedAt && r.data != null) {
                byte[] joined = new byte[all.length + r.data.length];
                System.arraycopy(all, 0, joined, 0, all.length);
                System.arraycopy(r.data, 0, joined, all.length, r.data.length);
                all = joined;
            }
        }
        if (asked.size() > 1 && all.length > 0) sb.append("-- the pair read as one value (").append(asked.get(0).key()).append(" first):\n");
        for (String l : LabDecode.lines(asked.get(0), all.length == 0 ? null : all)) sb.append(l).append('\n');
        result.setTextColor(all.length == 0 ? AMBER : TEXT);
        result.setText(sb.toString());
        asked = new ArrayList<>();
    }

    private static long now() { return LinkService.now(); }

    // ---------------- watch list ----------------

    private void redrawWatch() {
        watchHolder.removeAllViews();
        if (watch.entries().isEmpty()) {
            watchHolder.addView(mono("nothing watched yet: pick a source above and tap + Watch", 12, DIM, false), pad(8, 2, 8, 6));
            return;
        }
        for (LabWatch.Entry e : watch.entries()) {
            LinearLayout row = row();
            row.setPadding(px(8), px(4), px(8), px(4));
            TextView key = mono(e.source.key(), 14, HEAD, true);
            row.addView(key, new LayoutParams(px(110), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView val = mono(e.lastData == null ? "--" : LabDecode.hex(e.lastData).toUpperCase(Locale.US), 14, e.lastData == null ? DIM : GOOD, true);
            row.addView(val, new LayoutParams(px(80), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView dec = mono(e.lastData == null ? "" : String.valueOf((long) LabDecode.number(e.lastData)), 12, DIM, false);
            row.addView(dec, new LayoutParams(px(56), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView spark = mono(watch.sparkline(e.source, LabWatch.POINTS), 14, GOOD, false);
            spark.setSingleLine(true);
            row.addView(spark, new LayoutParams(px(260), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView lab = mono(e.label.isEmpty() ? "(what is it? tap to label)" : e.label, 12, e.label.isEmpty() ? DIM : AMBER, false);
            lab.setOnClickListener(v -> editLabel(e));
            row.addView(lab, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView info = button("decode");
            info.setOnClickListener(v -> {
                kind = e.source.kind;
                kindBtn.setText(kind.title);
                addr.setText(e.source.key().substring(e.source.key().indexOf(':') + 1));
                result.setTextColor(TEXT);
                result.setText(e.source.key() + (e.label.isEmpty() ? "" : "  \"" + e.label + "\"") + "\n" + String.join("\n", LabDecode.lines(e.lastData)));
            });
            row.addView(info, gap());
            TextView rm = button("x");
            rm.setOnClickListener(v -> { watch.remove(e.source); save(); redrawWatch(); });
            row.addView(rm, gap());
            watchHolder.addView(row);
        }
    }

    private void editLabel(LabWatch.Entry e) {
        EditText in = edit("what I think it is", e.label);
        in.setInputType(InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(act).setTitle("Label " + e.source.key()).setView(in)
                .setPositiveButton("Save", (d, w) -> { watch.setLabel(e.source, in.getText().toString()); save(); redrawWatch(); })
                .setNegativeButton("Cancel", null).show();
    }

    // ---------------- snapshots ----------------

    private void snapshotWatch() {
        if (watch.entries().isEmpty()) { toast("Nothing is watched yet"); return; }
        LabSnapshot s = LabSnapshot.fromWatch(watch, System.currentTimeMillis(), noteIn.getText().toString());
        if (s.size() == 0) { toast("Nothing has been read yet: wait for the watch list to fill"); return; }
        addSnapshot(s);
        LinkService sv = svc.get();
        if (sv != null) sv.logCenter("Lab snapshot (watch, " + s.size() + " values): " + s.note);
    }

    private void sweep() {
        LinkService s = svc.get();
        if (s == null || !s.labAvailable()) { toast(s == null ? "Not linked to the car yet" : s.noDongleWhy()); return; }
        if (!s.startLabSweep()) { toast("A scan is already running"); return; }
        sweepPending = true;
        sweepNote = noteIn.getText().toString();
        sweepInfo.setText("Sweeping ...");
        s.logCenter("Lab sweep started: " + sweepNote);
    }

    private void addSnapshot(LabSnapshot s) {
        snaps.add(s);
        while (snaps.size() > LabSnapshot.KEEP) snaps.remove(0);
        selA = -1;
        selB = -1;
        save();
        redrawSnaps();
        redrawExportInfo();
    }

    private void redrawSnaps() {
        snapHolder.removeAllViews();
        if (snaps.isEmpty()) snapHolder.addView(mono("no snapshots yet", 12, DIM, false), pad(8, 2, 8, 4));
        for (int i = 0; i < snaps.size(); i++) {
            final int idx = i;
            LabSnapshot s = snaps.get(i);
            String mark = i == selA ? "[A] " : i == selB ? "[B] " : "    ";
            TextView t = mono(mark + "S" + (i + 1) + "  " + s.line(TimeZone.getDefault()), 12, i == selA || i == selB ? AMBER : TEXT, false);
            t.setPadding(px(8), px(4), px(8), px(4));
            t.setOnClickListener(v -> {
                if (selA < 0 || (selA >= 0 && selB >= 0)) { selA = idx; selB = -1; }
                else if (idx != selA) selB = idx;
                redrawSnaps();
            });
            snapHolder.addView(t);
        }
    }

    private void diff() {
        if (selA < 0 || selB < 0) { toast("Tap one snapshot for A and another for B"); return; }
        List<LabSnapshot.Change> d = LabSnapshot.diff(snaps.get(selA), snaps.get(selB));
        StringBuilder sb = new StringBuilder("S" + (selA + 1) + " \"" + snaps.get(selA).note + "\"  to  S" + (selB + 1) + " \"" + snaps.get(selB).note + "\"\n");
        sb.append(d.isEmpty() ? "no differences" : d.size() + " changed ([ ] marks the changed bytes):").append('\n');
        for (LabSnapshot.Change c : d) {
            LabSource src = LabSource.parse(c.key);
            LabWatch.Entry e = src == null ? null : watch.entry(src);
            sb.append(c.text()).append(e == null || e.label.isEmpty() ? "" : "   <- " + e.label).append('\n');
        }
        diffText.setText(sb.toString());
        LinkService sv = svc.get();
        if (sv != null) sv.logCenter("Lab diff S" + (selA + 1) + " to S" + (selB + 1) + ": " + d.size() + " changed");
    }

    private void deleteSelected() {
        List<LabSnapshot> keep = new ArrayList<>();
        for (int i = 0; i < snaps.size(); i++) if (i != selA && i != selB) keep.add(snaps.get(i));
        snaps = keep;
        selA = -1;
        selB = -1;
        diffText.setText("");
        save();
        redrawSnaps();
    }

    // ---------------- export and trace ----------------

    private void export(boolean json) {
        long wall = System.currentTimeMillis();
        TimeZone tz = TimeZone.getDefault();
        String name = LabExport.fileName(vehicle, wall, tz, json ? "json" : "csv");
        String text = json ? LabExport.json(vehicle, watch, snaps, wall) : LabExport.csv(vehicle, watch, snaps, tz);
        String mime = json ? "application/json" : "text/csv";
        Uri u = DriveLogStore.saveText(act, name, text, mime);
        if (u == null) { toast("Could not save the file (needs Android 10 or newer)"); return; }
        lastName = name;
        lastText = text;
        lastMime = mime;
        DriveShare.kick(act);                                   // it is a vehicle-tagged log: auto-share picks it up
        LinkService s = svc.get();
        if (s != null) s.logCenter("Lab export " + name);
        toast("Saved " + name + " (also in Logs)");
        redrawExportInfo();
    }

    private void shareLast() {
        if (lastText == null) { toast("Export first"); return; }
        try {
            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, lastName)
                    .putExtra(Intent.EXTRA_TEXT, lastText.length() > 100000 ? lastText.substring(0, 100000) : lastText);
            act.startActivity(Intent.createChooser(i, "Share " + lastName));
        } catch (RuntimeException e) {
            toast("Could not share: " + e.getMessage());
        }
    }

    private void redrawExportInfo() {
        if (exportInfo == null) return;
        int labels = 0;
        for (LabWatch.Entry e : watch.entries()) if (!e.label.isEmpty()) labels++;
        exportInfo.setText(labels + " labels, " + snaps.size() + " snapshots, " + watch.log().size() + " watch readings"
                + (lastName == null ? "" : "\nlast export: " + lastName));
    }

    private void redrawTrace() {
        LinkService s = svc.get();
        if (traceView == null) return;
        if (s == null) { traceView.setText("not linked"); return; }
        List<String> lines = LabTrace.lines(s.traceText(), traceFilter.getText().toString(), TRACE_LINES[traceN]);
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(LabTrace.pretty(l)).append('\n');
        traceView.setText(lines.isEmpty() ? "no trace lines" + (traceFilter.getText().length() > 0 ? " for that command" : " yet") : sb.toString());
    }

    private void save() {
        prefs.edit().putString("watch", watch.save()).putString("snaps", LabSnapshot.saveAll(snaps)).apply();
    }

    // ---------------- little helpers ----------------

    private int px(int v) { return Math.round(v * dp); }

    private void toast(String s) { Toast.makeText(act, s, Toast.LENGTH_SHORT).show(); }

    private TextView mono(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        return t;
    }

    private TextView text(String s, int sp, int color, boolean bold) { return mono(s, sp, color, bold); }

    private TextView button(String s) {
        TextView t = mono(s, 13, TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(12), px(8), px(12), px(8));
        t.setBackground(HomeGlassUi.fill(act, BTN, 14));
        t.setClickable(true);
        return t;
    }

    private EditText edit(String hint, String value) {
        EditText e = new EditText(act);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        e.setTextSize(14);
        e.setTextColor(TEXT);
        e.setHintTextColor(DIM);
        e.setTypeface(Typeface.MONOSPACE);
        e.setBackground(HomeGlassUi.fill(act, BTN, 10));
        e.setPadding(px(8), px(8), px(8), px(8));
        return e;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(act);
        r.setOrientation(HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(VERTICAL);
        c.setBackground(HomeGlassUi.panel(act, ink, 18));
        c.setPadding(px(12), px(8), px(12), px(8));
        c.addView(mono(title, 12, HEAD, true), pad(8, 6, 8, 4));
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(8);
        addView(c, lp);
        return c;
    }

    private LayoutParams gap() {
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(px(4), px(4), px(4), px(4));
        return lp;
    }

    private LayoutParams pad(int l, int t, int r, int b) {
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(px(l), px(t), px(r), px(b));
        return lp;
    }
}
