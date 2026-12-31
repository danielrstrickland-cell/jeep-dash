package com.strickland.jeepdash;

import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.CodeDrives;
import com.strickland.jeepdash.core.CodeHistory;
import com.strickland.jeepdash.core.CodeSnapshots;
import com.strickland.jeepdash.core.CodeText;
import com.strickland.jeepdash.core.RamCodes;
import com.strickland.jeepdash.core.SciCodes;
import com.strickland.jeepdash.core.Vehicle;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Codes, on its own screen (Home, Codes tile): the engine computer's stored codes with Read and Clear, every code ever seen
 * (the Jeep's CodeHistoryStore) and the detail of the chosen one. Reading and clearing go through the same link service calls
 * and the same "Clear these codes?" question as the Codes dialog. The history keeps when a code was seen and in how many
 * reads; the engine values logged when a code newly set (CodeSnapshotStore) show as chips and small graphs, and when none
 * were logged it says so; none are made up. The Jeep's reads are also kept drive by drive (CodeDriveStore): the detail says
 * in which drive log, and how far into it, the code was first read, and the History panel lists the last drives.
 */
public class CodesActivity extends GlassActivity {
    private static final long RECENT_MS = 30L * 24 * 3600 * 1000;

    private List<Integer> stored;           // null until read
    private String note = "";
    private boolean busy, alive = true;
    private int selected = -1;
    private boolean hasSelection;
    private boolean firstRead;

    private final boolean jeep = Catalog.vehicle() == Vehicle.JEEP;
    private final boolean porsche = Catalog.vehicle() == Vehicle.PORSCHE;
    /** Code history (when each code was first and last seen) is kept for the Jeep and the Cayenne. */
    private final boolean hist = jeep || porsche;

    @Override protected String screenTitle() { return "Codes"; }

    @Override
    protected String screenSubtitle() {
        if (stored == null) return busy ? "Reading the engine computer" : "Trouble codes";
        if (stored.isEmpty()) return "No stored codes";
        return label(stored.get(0)) + " · " + describe(stored.get(0));
    }

    @Override
    protected void onDestroy() {
        alive = false;
        super.onDestroy();
    }

    @Override
    protected void serviceReady() {
        if (!firstRead) { firstRead = true; read(); }          // the dialog reads as it opens; so does this screen
    }

    // ---------------- the engine computer ----------------

    private void read() {
        if (busy) return;
        if (service == null) { toast("Not linked yet"); return; }
        if (com.strickland.jeepdash.core.Catalog.porsche() && service.cableLink() != null && service.cableLink().usable()) {
            note = "The cable is the source: the whole-car check opened. (The dongle read below only works with the dongle connected.)";
            rebuild();
            CableCodesDialog.show(this, service);          // every module, with progress; waits for the cable if it is still coming up
            return;
        }
        Diag.info("CODES", "read");
        busy = true;
        note = "Reading the engine computer…";
        rebuild();
        service.readCodes((list, cleared) -> result(list, null));
    }

    private void clear() {
        if (busy || service == null || stored == null || stored.isEmpty()) return;
        CodesDialog.confirmClear(this, stored, () -> {
            if (busy || service == null) return;
            Diag.info("CODES", "clear");
            busy = true;
            note = "Clearing…";
            rebuild();
            service.clearCodes(this::result);
        });
    }

    private void result(List<Integer> list, SciCodes.Outcome cleared) {
        if (!alive) return;
        busy = false;
        stored = list;
        boolean any = list != null && !list.isEmpty();
        String text = list == null ? CodeText.listing(null) : any ? "" : CodeText.listing(list);
        if (cleared != null) text = SciCodes.say(cleared) + (text.isEmpty() ? "" : "  " + text);
        String missing = service == null ? "" : service.codesNote();
        if (!missing.isEmpty()) text = text.isEmpty() ? missing : text + "  " + missing;
        note = text;
        if (!hasSelection || (selected >= 0 && !known(selected))) { selected = any ? list.get(0) : firstHistory(); hasSelection = selected >= 0; }
        rebuild();
    }

    /** Stored codes on the list, without the Ram computer's pending ones. */
    private int storedCount() { return jeep ? RamCodes.storedCount(stored) : stored.size(); }

    private boolean known(int code) {
        if (stored != null && stored.contains(code)) return true;
        if (hist) for (CodeHistory.Entry e : CodeHistoryStore.entries(this)) if (e.code == code) return true;
        return false;
    }

    private int firstHistory() {
        if (!hist) return -1;
        List<CodeHistory.Entry> h = CodeHistoryStore.entries(this);
        return h.isEmpty() ? -1 : h.get(0).code;
    }

    // ---------------- words ----------------

    private static String full(int code) { return CodeText.listing(Collections.singletonList(code)); }

    private static String label(int code) {
        String s = full(code);
        int i = s.indexOf("  ");
        return i > 0 ? s.substring(0, i) : s;
    }

    private static String describe(int code) {
        String s = full(code);
        int i = s.indexOf("  ");
        return i > 0 ? s.substring(i + 2) : "";
    }

    private static String when(long ms) { return new SimpleDateFormat("MMM d, h:mm a", Locale.US).format(new Date(ms)); }

    // ---------------- the screen ----------------

    @Override
    protected void buildBody(LinearLayout body) {
        body.addView(storedPanel(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout lower = new LinearLayout(this);
        if (narrow()) {          // a phone held upright: history above details, each the full width
            lower.setOrientation(LinearLayout.VERTICAL);
            lower.addView(historyPanel(), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
            LinearLayout.LayoutParams dp2 = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
            dp2.topMargin = px(12);
            lower.addView(detailPanel(), dp2);
            LinearLayout.LayoutParams ln = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
            ln.topMargin = px(12);
            body.addView(lower, ln);
            return;
        }
        lower.setOrientation(LinearLayout.HORIZONTAL);
        lower.addView(historyPanel(), lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout.LayoutParams dp2 = lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.8f);
        dp2.leftMargin = px(16);
        lower.addView(detailPanel(), dp2);
        LinearLayout.LayoutParams ll = lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        ll.topMargin = px(16);
        ll.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        body.addView(lower, ll);
        lower.setMinimumHeight(px(300));
    }

    /** A phone held upright (under 600 dp wide): panels stack instead of sitting side by side. */
    private boolean narrow() { return getResources().getConfiguration().screenWidthDp < 600; }

    private LinearLayout storedPanel() {
        boolean any = stored != null && !stored.isEmpty();
        boolean narrow = narrow();
        LinearLayout p = glassPanel(any ? ink.bad : stored != null ? ink.good : 0, 0.1f, 1f, 0.9f);
        p.setOrientation(narrow ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        p.setGravity(narrow ? Gravity.START : Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(caps("Stored now"));
        int count = stored == null ? 0 : storedCount(), waiting = stored == null ? 0 : stored.size() - count;
        String big = stored == null ? "—" : count == 0 ? "No codes" : count + (count == 1 ? " code" : " codes");
        TextView n = HomeGlassUi.text(this, big, narrow ? 40 : 56, ink.text, HomeGlassUi.THIN);
        n.setPadding(0, px(12), 0, 0);
        left.addView(n);
        if (waiting > 0) {
            TextView w = HomeGlassUi.text(this, waiting + " pending: seen, but not stored yet", 13, ink.warn, HomeGlassUi.REG);
            w.setSingleLine(false);
            if (!narrow) w.setMaxWidth(px(260));
            w.setPadding(0, px(8), 0, 0);
            left.addView(w);
        }
        if (!note.isEmpty()) {
            TextView t = HomeGlassUi.text(this, note, 13, ink.dim, HomeGlassUi.REG);
            t.setSingleLine(false);
            t.setMaxLines(3);
            if (!narrow) t.setMaxWidth(px(260));
            t.setPadding(0, px(8), 0, 0);
            left.addView(t);
        }
        p.addView(left, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        if (any) for (int code : stored) rows.addView(storedRow(code), rowLp());
        LinearLayout.LayoutParams rp = narrow ? lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0) : lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (narrow) rp.topMargin = px(12);
        else { rp.leftMargin = px(28); rp.rightMargin = px(24); }
        p.addView(rows, rp);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(narrow ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        TextView read = pill("Read", PRIMARY);
        read.setOnClickListener(v -> read());
        TextView clear = pill("Clear", DANGER);
        clear.setOnClickListener(v -> clear());
        if (porsche || (service != null && !service.codesClearable())) clear.setVisibility(View.GONE);       // reading is on for the Cayenne; clearing its codes stays off until Dan says go
        read.setAlpha(busy ? 0.5f : 1f);
        clear.setAlpha(busy || !any ? 0.5f : 1f);
        btns.addView(read, narrow ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1) : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams cl = narrow ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1) : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (narrow) cl.leftMargin = px(12); else cl.topMargin = px(12);
        btns.addView(clear, cl);
        LinearLayout.LayoutParams bp = narrow ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (narrow) bp.topMargin = px(16);
        p.addView(btns, bp);
        return p;
    }

    private LinearLayout.LayoutParams rowLp() {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l.bottomMargin = px(8);
        return l;
    }

    private View storedRow(int code) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        box(r, 16, 12);
        boolean trans = jeep && RamCodes.trans(code), likely = jeep && RamCodes.likely(code), waiting = jeep && RamCodes.pending(code);
        r.addView(HomeGlassUi.dot(this, !trans && (likely || waiting) ? ink.warn : ink.bad, 10));
        TextView c = HomeGlassUi.text(this, label(code), 20, ink.text, HomeGlassUi.REG);
        c.setPadding(px(16), 0, px(24), 0);
        if (!narrow()) c.setMinWidth(px(250));                 // one column for the words, "(pending)" or not
        r.addView(c);
        r.addView(HomeGlassUi.text(this, describe(code), 16, ink.dim, HomeGlassUi.REG), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView tap = HomeGlassUi.text(this, trans ? "transmission, tap" : likely ? "likely here, tap" : "tap for details", 13, trans ? ink.bad : ink.faint, HomeGlassUi.REG);
        tap.setPadding(px(12), 0, 0, 0);
        r.addView(tap);
        r.setOnClickListener(v -> select(code));
        return r;
    }

    private void select(int code) {
        if (hasSelection && selected == code) return;
        selected = code;
        hasSelection = true;
        rebuild();
    }

    private LinearLayout historyPanel() {
        List<CodeHistory.Entry> h = hist ? CodeHistoryStore.entries(this) : Collections.<CodeHistory.Entry>emptyList();
        LinearLayout p = glassPanel(0, 0, 0, 0);
        p.addView(caps(hist ? "History · " + h.size() : "History"));
        if (!hist || h.isEmpty()) {
            TextView t = HomeGlassUi.text(this, !hist ? "The dash keeps code history for the Jeep and the Cayenne only." : "No code has been seen on record.", 15, ink.dim, HomeGlassUi.REG);
            t.setSingleLine(false);
            t.setPadding(0, px(16), 0, 0);
            p.addView(t);
            return p;
        }
        long now = System.currentTimeMillis();
        for (CodeHistory.Entry e : h) {
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            box(r, 16, 12);
            if (hasSelection && selected == e.code) r.setBackground(HomeGlassUi.fill(this, ink.chip, 14));
            boolean now_ = stored != null && stored.contains(e.code);
            r.addView(HomeGlassUi.dot(this, now_ ? ink.bad : now - e.lastMs < RECENT_MS ? ink.warn : ink.faint, 10));
            TextView c = HomeGlassUi.text(this, label(e.code), 20, ink.text, HomeGlassUi.REG);
            c.setPadding(px(16), 0, 0, 0);
            r.addView(c, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(HomeGlassUi.text(this, e.reads + "×", 16, ink.dim, HomeGlassUi.REG));
            final int code = e.code;
            r.setOnClickListener(v -> select(code));
            LinearLayout.LayoutParams l = rowLp();
            if (p.getChildCount() == 1) l.topMargin = px(16);
            p.addView(r, l);
        }
        addDrives(p);
        return p;
    }

    /** The last drives that had a code read: when, how many codes, how many new or gone (from the reads only). */
    private void addDrives(LinearLayout p) {
        CodeDrives cd = CodeDriveStore.get(this);
        List<CodeDrives.Drive> ds = cd.drives();
        if (ds.isEmpty()) return;
        TextView cap = caps("By drive");
        cap.setPadding(0, px(16), 0, px(8));
        p.addView(cap);
        java.util.TimeZone tz = java.util.TimeZone.getDefault();
        for (int i = 0; i < ds.size() && i < 5; i++) {
            CodeDrives.Drive d = ds.get(i);
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.VERTICAL);
            box(r, 16, 8);
            r.addView(HomeGlassUi.text(this, CodeDrives.driveTitle(d, tz), 15, ink.text, HomeGlassUi.REG));
            int n = d.readCount();
            r.addView(HomeGlassUi.text(this, cd.driveLine(d) + " · " + n + (n == 1 ? " read" : " reads"), 13, ink.dim, HomeGlassUi.REG));
            p.addView(r, rowLp());
        }
    }

    private LinearLayout detailPanel() {
        LinearLayout p = glassPanel(ink.info, 0.75f, 0f, 0.8f);
        CodeHistory.Entry e = null;
        if (hist && hasSelection) for (CodeHistory.Entry x : CodeHistoryStore.entries(this)) if (x.code == selected) e = x;
        boolean nowStored = hasSelection && stored != null && stored.contains(selected);
        if (!hasSelection) {
            p.addView(caps("Details"));
            TextView t = HomeGlassUi.text(this, stored == null ? "Read the codes to see them here." : "Nothing to show: no code is stored or on record.", 15, ink.dim, HomeGlassUi.REG);
            t.setSingleLine(false);
            t.setPadding(0, px(16), 0, 0);
            p.addView(t);
            return p;
        }
        p.addView(caps(label(selected) + (e != null ? " · last seen " + when(e.lastMs) : nowStored ? jeep && RamCodes.pending(selected) ? " · pending now" : " · stored now" : "")));
        TextView d = HomeGlassUi.text(this, describe(selected), 20, ink.text, HomeGlassUi.REG);
        d.setSingleLine(false);
        d.setPadding(0, px(12), 0, px(16));
        p.addView(d);
        String why = jeep ? RamCodes.note(selected) : "";
        if (!why.isEmpty()) {
            TextView w = HomeGlassUi.text(this, why, 15, RamCodes.trans(selected) ? ink.bad : ink.dim, HomeGlassUi.REG);
            w.setSingleLine(false);
            w.setPadding(0, 0, 0, px(16));
            p.addView(w);
        }
        LinearLayout figs = new LinearLayout(this);
        if (e != null) {
            figs.addView(fig("First seen", when(e.firstMs)));
            figs.addView(fig("Last seen", when(e.lastMs)));
            figs.addView(fig("Seen in", e.reads + (e.reads == 1 ? " read" : " reads")));
        }
        if (nowStored) figs.addView(fig("Now", jeep && RamCodes.pending(selected) ? "Pending" : "Stored"));
        if (figs.getChildCount() > 0) p.addView(figs);
        if (jeep) addDriveLink(p);
        if (jeep) addSnapshot(p);
        else if (porsche) {
            TextView honest = HomeGlassUi.text(this, "The dash keeps when this code was first and last seen; it keeps no engine values from the moment it set.", 13, ink.faint, HomeGlassUi.REG);
            honest.setSingleLine(false);
            honest.setPadding(0, px(16), 0, px(16));
            p.addView(honest);
        } else {
            TextView honest = HomeGlassUi.text(this, "The dash keeps no history for this car; the code is shown while it is stored.", 13, ink.faint, HomeGlassUi.REG);
            honest.setSingleLine(false);
            honest.setPadding(0, px(16), 0, px(16));
            p.addView(honest);
        }
        TextView look = pill("Look up on Google", PLAIN);
        look.setOnClickListener(v -> lookUp(selected));
        p.addView(look, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return p;
    }

    /** Where in which drive log the chosen code was first read, and the drives it was read in (CodeDriveStore); says so when there is none. */
    private void addDriveLink(LinearLayout p) {
        CodeDrives cd = CodeDriveStore.get(this);
        java.util.TimeZone tz = java.util.TimeZone.getDefault();
        String line = cd.setLine(selected, tz);
        TextView t = HomeGlassUi.text(this, line != null ? line : "Not read during a drive log yet. From now on each drive's reads are kept with the time into its log.",
                13, line != null ? ink.dim : ink.faint, HomeGlassUi.REG);
        t.setSingleLine(false);
        t.setPadding(0, px(16), 0, 0);
        p.addView(t);
        if (line == null) return;
        CodeDrives.Moment m = cd.lastSet(selected);
        if (m != null && !m.drive.logName.isEmpty()) {
            TextView f = HomeGlassUi.text(this, "Log: " + m.drive.logName, 13, ink.faint, HomeGlassUi.REG);
            f.setSingleLine(false);
            f.setPadding(0, px(4), 0, 0);
            p.addView(f);
        }
        List<CodeDrives.Drive> in = cd.drivesWith(selected);
        if (in.size() > 1) {
            StringBuilder sb = new StringBuilder("Read in " + in.size() + " drives: ");
            for (int i = 0; i < in.size() && i < 4; i++) sb.append(i > 0 ? "; " : "").append(when(in.get(i).startMs));
            if (in.size() > 4) sb.append("; and ").append(in.size() - 4).append(" earlier");
            TextView d = HomeGlassUi.text(this, sb.toString(), 13, ink.faint, HomeGlassUi.REG);
            d.setSingleLine(false);
            d.setPadding(0, px(4), 0, 0);
            p.addView(d);
        }
    }

    /** The values logged when this code set (CodeSnapshotStore): chips for the five main ones and a small graph each when the window was kept. */
    private void addSnapshot(LinearLayout p) {
        CodeSnapshots.Snap sn = CodeSnapshotStore.latest(this, selected);
        if (sn == null) {
            TextView none = HomeGlassUi.text(this, "No values were logged when this code set; they will be from now on.", 13, ink.faint, HomeGlassUi.REG);
            none.setSingleLine(false);
            none.setPadding(0, px(16), 0, px(16));
            p.addView(none);
            return;
        }
        TextView cap = HomeGlassUi.text(this, "when it set, " + whenSet(sn.ms), 13, ink.dim, HomeGlassUi.REG);
        cap.setPadding(0, px(16), 0, px(8));
        p.addView(cap);
        int[] cols = {CodeSnapshots.RPM, CodeSnapshots.COOLANT, CodeSnapshots.STFT, CodeSnapshots.LTFT, CodeSnapshots.MAP};
        String[] units = {"", " F", "%", "%", " kPa"};
        String[] fmt = {"%.0f", "%.0f", "%+.1f", "%+.1f", "%.0f"};
        LinearLayout chips = new LinearLayout(this);
        for (int i = 0; i < cols.length; i++) {
            double v = sn.value(cols[i]);
            chips.addView(fig(CodeSnapshots.LABELS[i], Double.isNaN(v) ? "—" : String.format(Locale.US, fmt[i], v) + units[i]));
        }
        p.addView(chips);
        List<CodeSnapshots.Sample> series = sn.series();
        if (series.size() >= 2) {
            LinearLayout graphs = new LinearLayout(this);
            for (int i = 0; i < cols.length; i++) {
                double[] y = new double[series.size()];
                for (int k = 0; k < y.length; k++) y[k] = series.get(k).v[cols[i]];
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.addView(HomeGlassUi.text(this, CodeSnapshots.LABELS[i], 12, ink.faint, HomeGlassUi.REG));
                cell.addView(new Trace(this, y, ink.info, ink.faint), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(46)));
                LinearLayout.LayoutParams l = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                l.rightMargin = px(12);
                graphs.addView(cell, l);
            }
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gl.topMargin = px(12);
            p.addView(graphs, gl);
            TextView span = HomeGlassUi.text(this, "the minute before it, to the moment it set", 12, ink.faint, HomeGlassUi.REG);
            span.setPadding(0, px(4), 0, px(16));
            p.addView(span);
        } else {
            View gap = new View(this);
            p.addView(gap, new LinearLayout.LayoutParams(1, px(14)));
        }
    }

    private static String whenSet(long ms) {
        return new SimpleDateFormat("MMM d h:mm a", Locale.US).format(new Date(ms)).replace("AM", "am").replace("PM", "pm");
    }

    /** A plain line graph of one value (a gap where there was no reading); drawn once, nothing animates. */
    private static final class Trace extends View {
        private final double[] y;
        private final android.graphics.Paint line = new android.graphics.Paint(), base = new android.graphics.Paint();
        Trace(android.content.Context c, double[] y, int color, int faint) {
            super(c);
            this.y = y;
            line.setColor(color);
            line.setStrokeWidth(3f);
            base.setColor(faint);
            base.setStrokeWidth(1f);
        }
        @Override protected void onDraw(android.graphics.Canvas cv) {
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            for (double d : y) if (!Double.isNaN(d)) { lo = Math.min(lo, d); hi = Math.max(hi, d); }
            float w = getWidth(), h = getHeight();
            cv.drawLine(0, h - 1, w, h - 1, base);
            if (lo > hi) return;
            double span = hi - lo < 1e-9 ? 1 : hi - lo;
            float px = 0, py = 0;
            boolean have = false;
            for (int i = 0; i < y.length; i++) {
                if (Double.isNaN(y[i])) { have = false; continue; }
                float x = y.length == 1 ? 0 : w * i / (y.length - 1);
                float yy = (float) (h - 4 - (y[i] - lo) / span * (h - 8));
                if (have) cv.drawLine(px, py, x, yy, line);
                px = x; py = yy; have = true;
            }
        }
    }

    private View fig(String label, String value) {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        box(f, 16, 12);
        f.addView(HomeGlassUi.text(this, label, 13, ink.dim, HomeGlassUi.REG));
        TextView v = HomeGlassUi.text(this, value, 20, ink.text, HomeGlassUi.LIGHT);
        v.setPadding(0, px(4), 0, 0);
        f.addView(v);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l.rightMargin = px(12);
        f.setLayoutParams(l);
        return f;
    }

    /** Opens a Google search for the code, as the Codes dialog does. */
    private void lookUp(int code) {
        String query = CodeText.searchQuery(code);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(SciCodes.searchUrl(query))));
        } catch (RuntimeException e) {      // no browser on this device
            toast("Could not open a browser here. Search for: " + query);
        }
    }
}
