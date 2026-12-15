package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;

import com.strickland.jeepdash.core.CodeHistory;
import com.strickland.jeepdash.core.KindleBoard;

import java.util.List;
import java.util.TimeZone;

/**
 * The trouble-code history (see CodeHistory) of the Jeep and the Cayenne, kept in prefs "dash" under "code_history" (the Cayenne's with its suffix); clearing
 * codes never touches it.
 */
final class CodeHistoryStore {
    private CodeHistoryStore() { }

    private static final String KEY_BASE = "code_history", READ_BASE = "code_history_read", LAST_BASE = "code_last_read", LIST_BASE = "code_last_list";
    // the Jeep's keys are as they always were; the Cayenne's have its suffix
    private static String k(String base) { return com.strickland.jeepdash.core.Catalog.vehicle().key(base); }
    private static CodeHistory history;

    private static synchronized CodeHistory get(Context c) {
        if (history == null)
            history = CodeHistory.parse(c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).getString(k(KEY_BASE), null));
        return history;
    }

    /** One read of the stored codes just came back. Returns the codes that were not in the read before (newly set), empty when none. */
    static synchronized List<Integer> record(Context c, List<Integer> codes) {
        if (codes == null) return new java.util.ArrayList<>();
        SharedPreferences sp = c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE);
        String prevText = sp.getString(k(LIST_BASE), null);
        List<Integer> prev = null;
        if (prevText != null) {
            prev = new java.util.ArrayList<>();
            for (String t : prevText.split(",")) {
                try { if (!t.isEmpty()) prev.add(Integer.parseInt(t)); } catch (NumberFormatException e) { /* skipped */ }
            }
        }
        List<Integer> fresh = com.strickland.jeepdash.core.CodeSnapshots.newlySet(prev, codes);
        sp.edit().putString(k(LIST_BASE), android.text.TextUtils.join(",", new java.util.LinkedHashSet<>(codes))).apply();
        CodeHistory h = get(c);
        h.record(codes, System.currentTimeMillis());
        c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).edit()
                .putString(k(KEY_BASE), h.toText()).putBoolean(k(READ_BASE), true)
                .putString(k(LAST_BASE), KindleBoard.lastReadText(System.currentTimeMillis(), codes)).apply();   // the codes standing at the newest read (the Kindle board's open codes)
        return fresh;
    }

    /** The History section's text, or null when no code has ever been seen. */
    static synchronized String text(Context c) {
        CodeHistory h = get(c);
        return h.isEmpty() ? null : android.text.TextUtils.join("\n", h.lines(TimeZone.getDefault()));
    }

    /** Every code ever seen, most recently seen first (Jeep only; the caller checks the vehicle). */
    static synchronized List<CodeHistory.Entry> entries(Context c) { return get(c).entries(); }

    /** How many different codes were seen in a read since this wall-clock time; null when the codes were never read. */
    static synchronized Integer countSince(Context c, long sinceMs) {
        CodeHistory h = get(c);
        boolean everRead = !h.isEmpty() || c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).getBoolean(k(READ_BASE), false);
        return everRead ? h.seenSince(sinceMs) : null;
    }

    /** The Kindle board's open codes: the list from the newest read (nothing is filled in until codes have been read once). */
    static synchronized void fill(Context c, KindleBoard.Data d) {
        KindleBoard.fillCodes(d, get(c), c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).getString(k(LAST_BASE), null));
    }
}
