package com.strickland.jeepdash;

import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.CodeHistory;
import com.strickland.jeepdash.core.CodeText;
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
 * and the same "Clear these codes?" question as the Codes dialog. The history keeps only when a code was seen and in how many
 * reads, so that is all the detail shows; no engine values are stored with a code, and none are made up.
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
        note = text;
        if (!hasSelection || (selected >= 0 && !known(selected))) { selected = any ? list.get(0) : firstHistory(); hasSelection = selected >= 0; }
        rebuild();
    }

    private boolean known(int code) {
        if (stored != null && stored.contains(code)) return true;
        if (jeep) for (CodeHistory.Entry e : CodeHistoryStore.entries(this)) if (e.code == code) return true;
        return false;
    }

    private int firstHistory() {
        if (!jeep) return -1;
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
        lower.setOrientation(LinearLayout.HORIZONTAL);
        lower.addView(historyPanel(), lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout.LayoutParams dp2 = lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.8f);
        dp2.leftMargin = px(18);
        lower.addView(detailPanel(), dp2);
        LinearLayout.LayoutParams ll = lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        ll.topMargin = px(18);
        ll.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        body.addView(lower, ll);
        lower.setMinimumHeight(px(300));
    }

    private LinearLayout storedPanel() {
        boolean any = stored != null && !stored.isEmpty();
        LinearLayout p = glassPanel(any ? ink.bad : stored != null ? ink.good : 0, 0.1f, 1f, 0.9f);
        p.setOrientation(LinearLayout.HORIZONTAL);
        p.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(caps("Stored now"));
        String big = stored == null ? "—" : stored.isEmpty() ? "No codes" : stored.size() + (stored.size() == 1 ? " code" : " codes");
        TextView n = HomeGlassUi.text(this, big, 56, ink.text, HomeGlassUi.THIN);
        n.setPadding(0, px(10), 0, 0);
        left.addView(n);
        if (!note.isEmpty()) {
            TextView t = HomeGlassUi.text(this, note, 13, ink.dim, HomeGlassUi.REG);
            t.setSingleLine(false);
            t.setMaxLines(3);
            t.setMaxWidth(px(260));
            t.setPadding(0, px(6), 0, 0);
            left.addView(t);
        }
        p.addView(left, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        if (any) for (int code : stored) rows.addView(storedRow(code), rowLp());
        LinearLayout.LayoutParams rp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        rp.leftMargin = px(28);
        rp.rightMargin = px(24);
        p.addView(rows, rp);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.VERTICAL);
        TextView read = pill("Read", PRIMARY);
        read.setOnClickListener(v -> read());
        TextView clear = pill("Clear", DANGER);
        clear.setOnClickListener(v -> clear());
        read.setAlpha(busy ? 0.5f : 1f);
        clear.setAlpha(busy || !any ? 0.5f : 1f);
        btns.addView(read, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cl.topMargin = px(12);
        btns.addView(clear, cl);
        p.addView(btns, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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
        r.addView(HomeGlassUi.dot(this, ink.bad, 10));
        TextView c = HomeGlassUi.text(this, label(code), 20, ink.text, HomeGlassUi.REG);
        c.setPadding(px(14), 0, px(24), 0);
        r.addView(c);
        r.addView(HomeGlassUi.text(this, describe(code), 16, ink.dim, HomeGlassUi.REG), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView tap = HomeGlassUi.text(this, "tap for details", 13, ink.faint, HomeGlassUi.REG);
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
        List<CodeHistory.Entry> h = jeep ? CodeHistoryStore.entries(this) : Collections.<CodeHistory.Entry>emptyList();
        LinearLayout p = glassPanel(0, 0, 0, 0);
        p.addView(caps(jeep ? "History · " + h.size() : "History"));
        if (!jeep || h.isEmpty()) {
            TextView t = HomeGlassUi.text(this, !jeep ? "The dash keeps code history for the Jeep only." : "No code has been seen on record.", 15, ink.dim, HomeGlassUi.REG);
            t.setSingleLine(false);
            t.setPadding(0, px(14), 0, 0);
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
            c.setPadding(px(14), 0, 0, 0);
            r.addView(c, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(HomeGlassUi.text(this, e.reads + "×", 16, ink.dim, HomeGlassUi.REG));
            final int code = e.code;
            r.setOnClickListener(v -> select(code));
            LinearLayout.LayoutParams l = rowLp();
            if (p.getChildCount() == 1) l.topMargin = px(14);
            p.addView(r, l);
        }
        return p;
    }

    private LinearLayout detailPanel() {
        LinearLayout p = glassPanel(ink.info, 0.75f, 0f, 0.8f);
        CodeHistory.Entry e = null;
        if (jeep && hasSelection) for (CodeHistory.Entry x : CodeHistoryStore.entries(this)) if (x.code == selected) e = x;
        boolean nowStored = hasSelection && stored != null && stored.contains(selected);
        if (!hasSelection) {
            p.addView(caps("Details"));
            TextView t = HomeGlassUi.text(this, stored == null ? "Read the codes to see them here." : "Nothing to show: no code is stored or on record.", 15, ink.dim, HomeGlassUi.REG);
            t.setSingleLine(false);
            t.setPadding(0, px(14), 0, 0);
            p.addView(t);
            return p;
        }
        p.addView(caps(label(selected) + (e != null ? " · last seen " + when(e.lastMs) : nowStored ? " · stored now" : "")));
        TextView d = HomeGlassUi.text(this, describe(selected), 20, ink.text, HomeGlassUi.REG);
        d.setSingleLine(false);
        d.setPadding(0, px(12), 0, px(14));
        p.addView(d);
        LinearLayout figs = new LinearLayout(this);
        if (e != null) {
            figs.addView(fig("First seen", when(e.firstMs)));
            figs.addView(fig("Last seen", when(e.lastMs)));
            figs.addView(fig("Seen in", e.reads + (e.reads == 1 ? " read" : " reads")));
        }
        if (nowStored) figs.addView(fig("Now", "Stored"));
        if (figs.getChildCount() > 0) p.addView(figs);
        TextView honest = HomeGlassUi.text(this, jeep
                ? "The dash keeps when a code was seen, not the engine values at that moment, so none are shown here."
                : "The dash keeps no history for this car; the code is shown while it is stored.", 13, ink.faint, HomeGlassUi.REG);
        honest.setSingleLine(false);
        honest.setPadding(0, px(14), 0, px(14));
        p.addView(honest);
        TextView look = pill("Look up on Google", PLAIN);
        look.setOnClickListener(v -> lookUp(selected));
        p.addView(look, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return p;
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
