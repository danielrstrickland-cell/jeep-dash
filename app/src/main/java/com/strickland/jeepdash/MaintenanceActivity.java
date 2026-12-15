package com.strickland.jeepdash;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.MaintSchedule;
import com.strickland.jeepdash.core.Vehicle;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Maintenance (menu > Maintenance, Jeep only; mockup approved 2026-12-15): the factory severe schedule with the
 * miles counted from road speed, a service log, open issues, and the manuals (own PDFs and charm.li) with
 * search. Nothing here is mandatory. Programmatic views, like EngineTestsActivity.
 */
public class MaintenanceActivity extends GlassActivity {
    private String[] TABS = {"Due", "Log", "Issues", "Manual"};
    private boolean jeep() { return Catalog.vehicle() == Vehicle.JEEP; }
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("MMM d", Locale.US);

    private MaintStore store;
    private MaintSchedule m;
    private ManualPane manual;
    private FrameLayout content;
    private LinearLayout tabs, chipsRight;
    private int tab;
    private String selItem = MaintSchedule.OIL, selIssue;

    private int initialTab;
    private boolean manualDay;

    @Override protected String screenTitle() { return initialTab == 3 ? "Manual" : "Maintenance"; }

    @Override protected String screenSubtitle() { return initialTab == 3 ? "Service manual" : jeep() ? "Severe schedule, service log and issues" : "Service items, log and issues"; }

    @Override protected boolean scrollBody() { return false; }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Catalog.vehicle() != Vehicle.JEEP && Catalog.vehicle() != Vehicle.PORSCHE) { finish(); return; }
        if (!jeep()) TABS = new String[]{"Due", "Log", "Issues"};          // the Cayenne has no service manual in the app yet
        store = MaintStore.get(this);
        m = store.m;
        if (getIntent().getBooleanExtra(DownloadService.EXTRA_RESUME, false)) DownloadService.resume(this);   // "Manual download paused ... Tap to continue"
        tab = Math.max(0, Math.min(TABS.length - 1, getIntent().getIntExtra("tab", 0)));     // Home's Maintenance and Manual tiles open the Manual tab this way
        initialTab = tab;
    }

    @Override
    protected void buildBody(LinearLayout root) {
        if (store == null) return;
        Ui.apply(ink);
        if (manual == null || manualDay != ink.day) {            // the manual's views took the old colours: start it again after a Day/Night change
            if (manual != null) manual.close();
            manual = new ManualPane(this, this::drawChips);
            manualDay = ink.day;
        }
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, 0, Ui.dp(this, 10));
        tabs = new LinearLayout(this);
        bar.addView(tabs, Ui.lp(-2, -2, 0, 0, 0, 0, this));
        View sp = new View(this);
        bar.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
        chipsRight = new LinearLayout(this);
        chipsRight.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(chipsRight);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));
        render();
        String pdf = getIntent().getStringExtra("open_pdf");         // the Map tab's FWC brochure
        if (pdf != null) { tab = 3; render(); manual.openLink("pdf:" + pdf); }
    }

    @Override
    public void onBackPressed() {
        if (tab == 3 && manual != null && manual.onBack()) return;
        HomeNav.back(this, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (store != null && tab != 3 && content != null) render();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (manual != null) manual.close();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == ManualPane.REQ_IMPORT && res == RESULT_OK && manual != null) manual.onImported(data);
    }

    // ---------------- frame ----------------

    private void drawChips() {
        if (chipsRight == null) return;
        chipsRight.removeAllViews();
        if (tab == 3) {
            if (!manual.contentsShown()) chipsRight.addView(Ui.chip(this, manual.summary(), false, Ui.BTN, Ui.T2, null), Ui.lp(-2, -2, 0, 0, 8, 0, this));
            chipsRight.addView(manual.modeSwitch());
            return;
        }
        Double left = m.oilMilesLeft(LocalDate.now());
        if (left != null) {
            MaintSchedule.Due d = m.due(m.item(MaintSchedule.OIL), LocalDate.now());
            LinearLayout c = new LinearLayout(this);
            c.setGravity(Gravity.CENTER_VERTICAL);
            c.setBackground(Ui.shape(this, Ui.BTN, 18, Ui.EDGE));
            c.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
            c.setMinimumHeight(Ui.dp(this, 36));
            c.addView(Ui.dot(this, color(d.status)), Ui.lp(Ui.dp(this, 10), Ui.dp(this, 10), 0, 0, 8, 0, this));
            c.addView(Ui.text(this, left >= 0 ? String.format(Locale.US, "Oil due in %,d mi", Math.round(left))
                    : String.format(Locale.US, "Oil %,d mi over", Math.round(-left)), 14, Ui.T1));
            chipsRight.addView(c, Ui.lp(-2, -2, 0, 0, 8, 0, this));
        }
        if (jeep()) chipsRight.addView(Ui.chip(this, "Severe schedule", false, Ui.BTN, Ui.T2, null));
    }

    private void render() {
        tabs.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            final int t = i;
            String label = TABS[i] + (i == 2 && m.openIssues() > 0 ? " " + m.openIssues() : "");
            tabs.addView(Ui.chip(this, label, tab == i, Ui.ACCENT, Ui.T2, v -> { tab = t; render(); }), Ui.lp(-2, -2, 0, 0, 8, 0, this));
        }
        drawChips();
        content.removeAllViews();
        View v = tab == 0 ? dueTab() : tab == 1 ? logTab() : tab == 2 ? issuesTab() : manual.view();
        if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
        content.addView(v, new FrameLayout.LayoutParams(-1, -1));
    }

    private boolean wide() { return getResources().getConfiguration().screenWidthDp >= 800; }

    /** Two panes (about 55 / 45) on the tablet, one column on a narrow screen. */
    private View split(View left, View right) {
        LinearLayout row = new LinearLayout(this);
        if (wide()) {
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(Ui.scroll(this, pad(left)), new LinearLayout.LayoutParams(0, -1, 55f));
            View edge = new View(this);
            edge.setBackgroundColor(Ui.EDGE);
            row.addView(edge, new LinearLayout.LayoutParams(1, -1));
            row.addView(Ui.scroll(this, pad(right)), new LinearLayout.LayoutParams(0, -1, 45f));
            return row;
        }
        row.setOrientation(LinearLayout.VERTICAL);
        row.addView(left, new LinearLayout.LayoutParams(-1, -2));
        row.addView(right, new LinearLayout.LayoutParams(-1, -2));
        return Ui.scroll(this, pad(row));
    }

    private View pad(View v) {
        FrameLayout f = new FrameLayout(this);
        f.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));
        f.addView(v, new FrameLayout.LayoutParams(-1, -2));
        return f;
    }

    private static int color(MaintSchedule.Status s) {
        return s == MaintSchedule.Status.GREEN ? Ui.GREEN : s == MaintSchedule.Status.YELLOW ? Ui.YELLOW
                : s == MaintSchedule.Status.RED ? Ui.RED : Ui.MUTED_DOT;
    }

    private static String miles(double v) { return String.format(Locale.US, "%,d", Math.round(v)); }

    private static String dateShort(String iso) {
        try { return LocalDate.parse(iso).format(SHORT); } catch (RuntimeException e) { return iso; }
    }

    private LinearLayout col() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout hrow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }


    // ---------------- Due ----------------

    private View dueTab() {
        LinearLayout left = col();
        LinearLayout odo = Ui.panel(this);
        LinearLayout orow = hrow();
        LinearLayout otext = col();
        otext.addView(Ui.text(this, "Odometer (yours, plus miles the dash counted)", 13, Ui.T2));
        if (m.odometerSet()) {
            otext.addView(Ui.text(this, miles(m.odometer()) + " mi", 32, Ui.T1), Ui.lp(-2, -2, 0, 4, 0, 0, this));
            otext.addView(Ui.text(this, "set " + miles(m.baseMiles()) + " on " + dateShort(m.baseDate())
                    + " · +" + miles(m.counted()) + " counted", 13, Ui.T2), Ui.lp(-2, -2, 0, 4, 0, 0, this));
        } else {
            otext.addView(Ui.text(this, "Not set", 24, Ui.T3), Ui.lp(-2, -2, 0, 4, 0, 0, this));
            otext.addView(Ui.text(this, "Enter what the cluster shows once; the dash adds the miles it sees", 13, Ui.T2), Ui.lp(-2, -2, 0, 4, 0, 0, this));
        }
        orow.addView(otext, new LinearLayout.LayoutParams(0, -2, 1f));
        orow.addView(Ui.button(this, m.odometerSet() ? "Correct it" : "Set odometer", !m.odometerSet(), v -> setOdometer()));
        odo.addView(orow);
        left.addView(odo, new LinearLayout.LayoutParams(-1, -2));
        left.addView(Ui.text(this, jeep() ? "Factory severe schedule (ZJ 4WD V8). Tap a row. Nothing here is required." : "Your service items. Tap a row, or add your own. Nothing here is required.", 13, Ui.T2),
                Ui.lp(-2, -2, 0, 16, 0, 8, this));
        LocalDate today = LocalDate.now();
        boolean any = false;
        for (MaintSchedule.Item it : m.visible()) {
            any = true;
            left.addView(dueRow(it, m.due(it, today)), Ui.lp(-1, Ui.dp(this, Ui.ROW_DP), 0, 0, 0, 4, this));
        }
        if (!any) left.addView(Ui.text(this, "All items are hidden", 15, Ui.T3));
        LinearLayout btns = hrow();
        btns.addView(Ui.button(this, "Add your own item", false, v -> editItem(null)));
        int hidden = 0;
        for (MaintSchedule.Item it : m.items) if (it.hidden) hidden++;
        if (hidden > 0)
            btns.addView(Ui.button(this, "Hidden items (" + hidden + ")", false, v -> showHidden()), Ui.lp(-2, -2, 8, 0, 0, 0, this));
        left.addView(btns, Ui.lp(-2, -2, 0, 12, 0, 0, this));
        return split(left, dueDetail());
    }

    private View dueRow(MaintSchedule.Item it, MaintSchedule.Due d) {
        LinearLayout r = hrow();
        boolean sel = it.id.equals(selItem);
        r.setBackground(Ui.shape(this, Ui.PANEL, 8, sel ? Ui.T2 : Ui.EDGE));
        r.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        r.addView(Ui.dot(this, color(d.status)), Ui.lp(Ui.dp(this, 10), Ui.dp(this, 10), 0, 0, 12, 0, this));
        LinearLayout t = col();
        TextView name = Ui.text(this, it.name + (it.note.equals("inspect") ? " (inspect)" : ""), 15, Ui.T1);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.addView(name);
        String sub = (it.note.isEmpty() || it.note.equals("inspect") ? "" : shortNote(it) + " · ") + miles(it.miles) + " mi"
                + (it.months > 0 ? " or " + it.months + " months" : "");
        t.addView(Ui.text(this, sub, 12, Ui.T2), Ui.lp(-2, -2, 0, 2, 0, 0, this));
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        r.addView(Ui.bar(this, d.fraction, d.status == MaintSchedule.Status.NOT_LOGGED ? Ui.MUTED_DOT : color(d.status)),
                Ui.lp(Ui.dp(this, 120), Ui.dp(this, 4), 12, 0, 12, 0, this));
        TextView lab = Ui.text(this, d.label, 15, d.status == MaintSchedule.Status.NOT_LOGGED ? Ui.T3
                : d.status == MaintSchedule.Status.RED ? Ui.RED : Ui.T1);
        lab.setGravity(Gravity.END);
        r.addView(lab, new LinearLayout.LayoutParams(Ui.dp(this, 120), -2));
        r.setOnClickListener(v -> { selItem = it.id; render(); });
        return r;
    }

    private static String shortNote(MaintSchedule.Item it) {
        return it.note.length() > 24 ? it.note.substring(0, 22).trim() + "..." : it.note;
    }

    private View dueDetail() {
        LinearLayout right = col();
        MaintSchedule.Item it = m.item(selItem);
        if (it == null || it.hidden) {
            List<MaintSchedule.Item> v = m.visible();
            it = v.isEmpty() ? null : v.get(0);
            if (it != null) selItem = it.id;
        }
        if (it != null) right.addView(itemPanel(it), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout issues = Ui.panel(this);
        issues.addView(Ui.text(this, "Open issues", 13, Ui.T2), Ui.lp(-2, -2, 0, 0, 0, 8, this));
        int n = 0;
        for (MaintSchedule.Issue s : m.issues) {
            if (!s.open) continue;
            n++;
            LinearLayout r = hrow();
            r.setMinimumHeight(Ui.dp(this, 40));
            r.addView(Ui.dot(this, Ui.YELLOW), Ui.lp(Ui.dp(this, 10), Ui.dp(this, 10), 0, 0, 12, 0, this));
            r.addView(Ui.text(this, s.title, 15, Ui.T1), new LinearLayout.LayoutParams(0, -2, 1f));
            r.setOnClickListener(v -> { selIssue = s.id; tab = 2; render(); });
            issues.addView(r, new LinearLayout.LayoutParams(-1, -2));
        }
        if (n == 0) issues.addView(Ui.text(this, "None open", 15, Ui.T3));
        issues.addView(Ui.button(this, "New issue", false, v -> editIssue(null)), Ui.lp(-2, -2, 0, 12, 0, 0, this));
        right.addView(issues, Ui.lp(-1, -2, 0, 16, 0, 0, this));
        right.addView(Ui.text(this, "One note on the dash when an item turns due, then quiet until you log it or snooze it.", 13, Ui.T3),
                Ui.lp(-2, -2, 0, 16, 0, 0, this));
        return right;
    }

    private View itemPanel(MaintSchedule.Item it) {
        LocalDate today = LocalDate.now();
        MaintSchedule.Due d = m.due(it, today);
        LinearLayout p = Ui.panel(this);
        p.addView(Ui.text(this, it.name, 20, Ui.T1));
        String last = d.last == null ? "Not logged yet." : "Last done " + dateShort(d.last.date) + " at " + miles(d.last.miles) + ".";
        p.addView(Ui.text(this, MaintSchedule.every(it) + (jeep() ? " (severe). " : ". ") + last, 13, Ui.T2), Ui.lp(-2, -2, 0, 4, 0, 0, this));
        LinearLayout nums = hrow();
        nums.addView(stat(d.milesLeft == null ? "–" : (d.milesLeft < 0 ? "-" : "") + miles(Math.abs(d.milesLeft)) + " mi",
                d.milesLeft != null && d.milesLeft < 0 ? "miles over" : "miles left"), Ui.lp(-2, -2, 0, 0, 24, 0, this));
        if (it.months > 0 && d.last != null) {
            String by = "";
            try { by = LocalDate.parse(d.last.date).plusMonths(it.months).format(SHORT); } catch (RuntimeException e) { by = "–"; }
            nums.addView(stat(by, "by date"), Ui.lp(-2, -2, 0, 0, 24, 0, this));
        }
        String note = !it.note.isEmpty() ? it.note : d.last != null && !d.last.notes.isEmpty() ? d.last.notes : "";
        if (!note.isEmpty()) {
            LinearLayout s = stat(note.length() > 28 ? note.substring(0, 26) + "..." : note, it.note.isEmpty() ? "your note" : "note");
            nums.addView(s);
        }
        p.addView(nums, Ui.lp(-2, -2, 0, 16, 0, 0, this));
        if (it.note.length() > 28) p.addView(Ui.text(this, it.note, 13, Ui.T2), Ui.lp(-2, -2, 0, 8, 0, 0, this));
        LinearLayout btns = hrow();
        String at = m.odometerSet() ? " at " + miles(m.odometer()) : "";
        btns.addView(Ui.button(this, "Done today" + at, true, v -> editRecord(null, it.id)), Ui.lp(-2, -2, 0, 0, 8, 0, this));
        if (!it.howTo.isEmpty()) btns.addView(Ui.button(this, "How-to", false, v -> { tab = 3; render(); manual.openLink(it.howTo); }), Ui.lp(-2, -2, 0, 0, 8, 0, this));
        if (d.milesLeft != null || d.last != null)
            btns.addView(Ui.button(this, "Snooze " + MaintSchedule.SNOOZE_MILES + " mi", false, v -> { m.snooze(it.id); store.save(); render(); }), Ui.lp(-2, -2, 0, 0, 8, 0, this));
        btns.addView(Ui.button(this, "Edit", false, v -> editItem(it)));
        p.addView(btns, Ui.lp(-2, -2, 0, 16, 0, 0, this));
        if (d.snoozed) p.addView(Ui.text(this, "Snoozed to " + miles(it.snoozeTo) + " mi", 13, Ui.T2), Ui.lp(-2, -2, 0, 8, 0, 0, this));

        List<MaintSchedule.Record> hist = new ArrayList<>();
        for (MaintSchedule.Record r : m.newestFirst()) if (r.itemId.equals(it.id)) hist.add(r);
        if (!hist.isEmpty()) {
            p.addView(Ui.text(this, "History", 13, Ui.T2), Ui.lp(-2, -2, 0, 20, 0, 4, this));
            for (MaintSchedule.Record r : hist) {
                p.addView(Ui.divider(this));
                p.addView(recordLine(r, false), new LinearLayout.LayoutParams(-1, Ui.dp(this, 40)));
            }
        }
        return p;
    }

    private LinearLayout stat(String big, String small) {
        LinearLayout l = col();
        l.addView(Ui.text(this, big, 20, Ui.T1));
        l.addView(Ui.text(this, small, 13, Ui.T2), Ui.lp(-2, -2, 0, 2, 0, 0, this));
        return l;
    }

    private LinearLayout recordLine(MaintSchedule.Record r, boolean withItem) {
        LinearLayout row = hrow();
        TextView when = Ui.text(this, dateShort(r.date) + " · " + miles(r.miles), 14, Ui.T2);
        row.addView(when, new LinearLayout.LayoutParams(Ui.dp(this, 120), -2));
        MaintSchedule.Item it = m.item(r.itemId);
        String what = (withItem ? (it == null ? "Other" : it.name) + (r.notes.isEmpty() ? "" : ", ") : "") + r.notes;
        if (what.isEmpty()) what = it == null ? "Other" : it.name;
        TextView t = Ui.text(this, what, 14, Ui.T1);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (r.cost >= 0) {
            TextView c = Ui.text(this, String.format(Locale.US, "$%.2f", r.cost), 14, Ui.T2);
            c.setGravity(Gravity.END);
            row.addView(c, new LinearLayout.LayoutParams(Ui.dp(this, 80), -2));
        }
        row.setOnClickListener(v -> editRecord(r, r.itemId));
        return row;
    }

    // ---------------- forms: odometer, items, records ----------------

    private void setOdometer() {
        Ui.form(this, "Odometer", new String[]{"What the cluster shows now (miles)"},
                new String[]{m.odometerSet() ? miles(m.odometer()).replace(",", "") : ""}, new String[]{"e.g. 170004"},
                new int[]{Ui.NUM}, "Save", v -> {
                    try { m.setOdometer(Double.parseDouble(v[0]), LocalDate.now()); store.save(); render(); }
                    catch (NumberFormatException e) { toast("Not a number"); }
                }, null, null);
    }

    private static int intOf(String s) { try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; } }

    private void editItem(MaintSchedule.Item it) {
        final boolean isNew = it == null;
        String[] labels = {"Name", "Every (miles)", "Or every (months, blank for none)", "How-to link (charm.li address, or pdf:manual name#page)"};
        String[] vals = isNew ? new String[]{"", "", "", ""}
                : new String[]{it.name, String.valueOf(it.miles), it.months > 0 ? String.valueOf(it.months) : "", it.howTo};
        Ui.form(this, isNew ? "Add your own item" : "Edit " + it.name, labels, vals, null,
                new int[]{Ui.TEXT, Ui.NUM, Ui.NUM, Ui.URL}, "Save", v -> {
                    if (v[0].isEmpty() || intOf(v[1]) <= 0) { toast("Needs a name and miles"); return; }
                    MaintSchedule.Item t = isNew ? m.addItem(v[0], intOf(v[1]), intOf(v[2])) : it;
                    t.name = v[0]; t.miles = intOf(v[1]); t.months = intOf(v[2]); t.howTo = v[3];
                    if (isNew) selItem = t.id;
                    store.save();
                    render();
                }, isNew ? null : it.custom ? "Delete" : "Hide", isNew ? null : () -> { m.removeItem(it.id); store.save(); render(); });
    }

    private void showHidden() {
        List<MaintSchedule.Item> hid = new ArrayList<>();
        for (MaintSchedule.Item it : m.items) if (it.hidden) hid.add(it);
        String[] names = new String[hid.size()];
        for (int i = 0; i < names.length; i++) names[i] = hid.get(i).name;
        Ui.builder(this).setTitle("Tap one to show it again")
                .setItems(names, (d, w) -> { hid.get(w).hidden = false; store.save(); render(); })
                .setNegativeButton("Close", null).show();
    }

    private void editRecord(MaintSchedule.Record r, String itemId) {
        final boolean isNew = r == null;
        LinearLayout box = col();
        box.setPadding(Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 24), 0);
        List<MaintSchedule.Item> its = new ArrayList<>(m.items);
        List<String> names = new ArrayList<>();
        int pos = its.size();
        for (int i = 0; i < its.size(); i++) { names.add(its.get(i).name); if (its.get(i).id.equals(itemId)) pos = i; }
        names.add("Other");
        Spinner sp = new Spinner(this);
        sp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        sp.setSelection(pos);
        box.addView(Ui.text(this, "Job", 13, Ui.T2), Ui.lp(-2, -2, 0, 12, 0, 4, this));
        box.addView(sp, new LinearLayout.LayoutParams(-1, -2));
        String[] labels = {"Date (yyyy-mm-dd)", "Odometer (miles)", "Parts and notes", "Cost (optional)"};
        String[] vals = isNew ? new String[]{LocalDate.now().toString(), m.odometerSet() ? String.valueOf(Math.round(m.odometer())) : "", "", ""}
                : new String[]{r.date, String.valueOf(Math.round(r.miles)), r.notes, r.cost >= 0 ? String.format(Locale.US, "%.2f", r.cost) : ""};
        int[] types = {Ui.TEXT, Ui.NUM, Ui.LONG, Ui.DEC};
        android.widget.EditText[] f = new android.widget.EditText[4];
        for (int i = 0; i < 4; i++) {
            box.addView(Ui.text(this, labels[i], 13, Ui.T2), Ui.lp(-2, -2, 0, 12, 0, 4, this));
            f[i] = Ui.field(this, "", vals[i], types[i]);
            box.addView(f[i], new LinearLayout.LayoutParams(-1, -2));
        }
        AlertDialog.Builder b = Ui.builder(this).setTitle(isNew ? "Log a job" : "Edit record").setView(Ui.scroll(this, box))
                .setPositiveButton("Save", (dlg, w) -> {
                    LocalDate day;
                    try { day = LocalDate.parse(f[0].getText().toString().trim()); } catch (RuntimeException e) { toast("Date should look like 2026-12-15"); return; }
                    double mi;
                    try { mi = Double.parseDouble(f[1].getText().toString().trim()); } catch (NumberFormatException e) { toast("Odometer needs a number"); return; }
                    double cost = -1;
                    String cs = f[3].getText().toString().trim().replace("$", "");
                    if (!cs.isEmpty()) try { cost = Double.parseDouble(cs); } catch (NumberFormatException e) { /* no cost */ }
                    int sel = sp.getSelectedItemPosition();
                    String id = sel < its.size() ? its.get(sel).id : "";
                    String notes = f[2].getText().toString().trim();
                    if (isNew) m.log(id, day, mi, notes, cost);
                    else { r.itemId = id; r.date = day.toString(); r.miles = mi; r.notes = notes; r.cost = cost; }
                    store.save();
                    render();
                })
                .setNegativeButton("Cancel", null);
        if (!isNew) b.setNeutralButton("Delete", (dlg, w) -> { m.deleteRecord(r.id); store.save(); render(); });
        b.show();
    }

    // ---------------- Log ----------------

    private View logTab() {
        LinearLayout l = col();
        LinearLayout top = hrow();
        TextView h = Ui.text(this, m.records.size() + (m.records.size() == 1 ? " record" : " records") + ", newest first", 13, Ui.T2);
        top.addView(h, new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(Ui.button(this, "Export CSV", false, v -> exportCsv()), Ui.lp(-2, -2, 0, 0, 8, 0, this));
        top.addView(Ui.button(this, "Add record", true, v -> editRecord(null, "")));
        l.addView(top, Ui.lp(-1, -2, 0, 0, 0, 12, this));
        if (m.records.isEmpty()) l.addView(Ui.text(this, "Nothing logged yet. Use Done today on the Due tab, or Add record.", 15, Ui.T3));
        for (MaintSchedule.Record r : m.newestFirst()) {
            LinearLayout row = recordLine(r, true);
            row.setBackground(Ui.shape(this, Ui.PANEL, 8, Ui.EDGE));
            row.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
            l.addView(row, Ui.lp(-1, Ui.dp(this, Ui.ROW_DP), 0, 0, 0, 4, this));
        }
        return Ui.scroll(this, pad(l));
    }

    private void exportCsv() {
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new java.util.Date());
        Uri u = DriveLogStore.saveText(this, "jeepdash-maintenance-log-" + stamp + ".csv", m.csv(), "text/csv");
        if (u == null) { toast("Could not save the CSV"); return; }
        if (DriveShare.on(this)) {
            DriveShare.kick(this);
            toast("Saved to Downloads/JeepDash and sent to the Drive folder");
        } else {
            toast("Saved to Downloads/JeepDash (turn on Auto-share to copy it to Drive)");
            DriveLogStore.share(this, u, "Share maintenance log");
        }
    }

    // ---------------- Issues ----------------

    private View issuesTab() {
        LinearLayout left = col();
        LinearLayout top = hrow();
        top.addView(Ui.text(this, m.openIssues() + " open, " + (m.issues.size() - m.openIssues()) + " fixed", 13, Ui.T2),
                new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(Ui.button(this, "New issue", true, v -> editIssue(null)));
        left.addView(top, Ui.lp(-1, -2, 0, 0, 0, 12, this));
        if (m.issues.isEmpty()) left.addView(Ui.text(this, "No issues. Add one to keep notes, drive logs and codes together.", 15, Ui.T3));
        List<MaintSchedule.Issue> order = new ArrayList<>(m.issues);
        order.sort((a, b) -> a.open != b.open ? (a.open ? -1 : 1) : b.date.compareTo(a.date));
        if (selIssue == null && !order.isEmpty()) selIssue = order.get(0).id;
        for (MaintSchedule.Issue s : order) {
            LinearLayout r = hrow();
            r.setBackground(Ui.shape(this, Ui.PANEL, 8, s.id.equals(selIssue) ? Ui.T2 : Ui.EDGE));
            r.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
            r.addView(Ui.dot(this, s.open ? Ui.YELLOW : Ui.GREEN), Ui.lp(Ui.dp(this, 10), Ui.dp(this, 10), 0, 0, 12, 0, this));
            TextView t = Ui.text(this, s.title, 15, Ui.T1);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView d = Ui.text(this, (s.open ? "open" : "fixed") + " · " + dateShort(s.date), 13, Ui.T2);
            d.setGravity(Gravity.END);
            r.addView(d, new LinearLayout.LayoutParams(Ui.dp(this, 130), -2));
            r.setOnClickListener(v -> { selIssue = s.id; render(); });
            left.addView(r, Ui.lp(-1, Ui.dp(this, Ui.ROW_DP), 0, 0, 0, 4, this));
        }
        LinearLayout right = col();
        MaintSchedule.Issue s = selIssue == null ? null : m.issue(selIssue);
        if (s != null) {
            LinearLayout p = Ui.panel(this);
            p.addView(Ui.text(this, s.title, 20, Ui.T1));
            p.addView(Ui.text(this, (s.open ? "Open" : "Fixed") + " · " + dateShort(s.date), 13, Ui.T2), Ui.lp(-2, -2, 0, 4, 0, 0, this));
            if (!s.notes.isEmpty()) p.addView(Ui.text(this, s.notes, 15, Ui.T1), Ui.lp(-2, -2, 0, 16, 0, 0, this));
            if (!s.logs.isEmpty()) {
                p.addView(Ui.text(this, "Drive logs", 13, Ui.T2), Ui.lp(-2, -2, 0, 16, 0, 4, this));
                p.addView(Ui.text(this, s.logs, 14, Ui.T1));
            }
            if (!s.codes.isEmpty()) {
                p.addView(Ui.text(this, "Trouble codes", 13, Ui.T2), Ui.lp(-2, -2, 0, 16, 0, 4, this));
                p.addView(Ui.text(this, s.codes, 14, Ui.T1));
            }
            LinearLayout btns = hrow();
            btns.addView(Ui.button(this, s.open ? "Mark fixed" : "Reopen", false, v -> { s.open = !s.open; store.save(); render(); }), Ui.lp(-2, -2, 0, 0, 8, 0, this));
            btns.addView(Ui.button(this, "Edit", false, v -> editIssue(s)));
            p.addView(btns, Ui.lp(-2, -2, 0, 20, 0, 0, this));
            right.addView(p, new LinearLayout.LayoutParams(-1, -2));
        }
        return split(left, right);
    }

    private void editIssue(MaintSchedule.Issue s) {
        final boolean isNew = s == null;
        String[] labels = {"Title", "Notes", "Drive log file names (optional, comma separated)", "Trouble codes (optional)"};
        String[] vals = isNew ? new String[]{"", "", "", ""} : new String[]{s.title, s.notes, s.logs, s.codes};
        Ui.form(this, isNew ? "New issue" : "Edit issue", labels, vals, null, new int[]{Ui.TEXT, Ui.LONG, Ui.LONG, Ui.TEXT}, "Save", v -> {
            if (v[0].isEmpty()) { toast("Needs a title"); return; }
            MaintSchedule.Issue t = isNew ? m.addIssue(v[0], v[1], LocalDate.now(), v[2], v[3]) : s;
            t.title = v[0]; t.notes = v[1]; t.logs = v[2]; t.codes = v[3];
            selIssue = t.id;
            store.save();
            tab = 2;
            render();
        }, isNew ? null : "Delete", isNew ? null : () -> { m.deleteIssue(s.id); selIssue = null; store.save(); render(); });
    }
}
