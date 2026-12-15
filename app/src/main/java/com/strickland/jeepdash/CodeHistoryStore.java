package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;

import com.strickland.jeepdash.core.CodeHistory;
import com.strickland.jeepdash.core.KindleBoard;

import java.util.List;
import java.util.TimeZone;

/**
 * The Jeep's trouble-code history (see CodeHistory), kept in prefs "dash" under "code_history". Jeep only; clearing
 * codes never touches it.
 */
final class CodeHistoryStore {
    private CodeHistoryStore() { }

    private static final String KEY = "code_history", READ_KEY = "code_history_read", LAST_READ_KEY = "code_last_read", LIST_KEY = "code_last_list";
    private static CodeHistory history;

    private static synchronized CodeHistory get(Context c) {
        if (history == null)
            history = CodeHistory.parse(c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).getString(KEY, null));
        return history;
    }

    /** One read of the stored codes just came back. Returns the codes that were not in the read before (newly set), empty when none. */
    static synchronized List<Integer> record(Context c, List<Integer> codes) {
        if (codes == null) return new java.util.ArrayList<>();
        SharedPreferences sp = c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE);
        String prevText = sp.getString(LIST_KEY, null);
        List<Integer> prev = null;
        if (prevText != null) {
            prev = new java.util.ArrayList<>();
            for (String t : prevText.split(",")) {
                try { if (!t.isEmpty()) prev.add(Integer.parseInt(t)); } catch (NumberFormatException e) { /* skipped */ }
            }
        }
        List<Integer> fresh = com.strickland.jeepdash.core.CodeSnapshots.newlySet(prev, codes);
        sp.edit().putString(LIST_KEY, android.text.TextUtils.join(",", new java.util.LinkedHashSet<>(codes))).apply();
        CodeHistory h = get(c);
        h.record(codes, System.currentTimeMillis());
        c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY, h.toText()).putBoolean(READ_KEY, true)
                .putString(LAST_READ_KEY, KindleBoard.lastReadText(System.currentTimeMillis(), codes)).apply();   // the codes standing at the newest read (the Kindle board's open codes)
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
        boolean everRead = !h.isEmpty() || c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).getBoolean(READ_KEY, false);
        return everRead ? h.seenSince(sinceMs) : null;
    }

    /** The Kindle board's open codes: the list from the newest read (nothing is filled in until codes have been read once). */
    static synchronized void fill(Context c, KindleBoard.Data d) {
        KindleBoard.fillCodes(d, get(c), c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).getString(LAST_READ_KEY, null));
    }
}
