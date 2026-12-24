package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.MaintSchedule;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * The maintenance tracker (the Jeep's, or the Cayenne's), saved as one preference line (see MaintSchedule). One instance is shared by the
 * link service (which adds miles from road speed) and the Maintenance screen. Jeep or Cayenne.
 */
final class MaintStore {
    private static final String KEY_BASE = "maint_v1";
    private static MaintStore inst;

    final MaintSchedule m;
    private final SharedPreferences prefs;

    private MaintStore(Context c) {
        prefs = c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE);
        m = MaintSchedule.parse(prefs.getString(key(), null), Catalog.vehicle());
    }

    static synchronized MaintStore get(Context c) {
        if (inst == null) inst = new MaintStore(c);
        return inst;
    }

    /** The Jeep's key is as it always was; the Cayenne keeps its own tracker under its own suffix. */
    private static String key() { return Catalog.vehicle().key(KEY_BASE); }

    void save() { prefs.edit().putString(key(), m.format()).apply(); }

    /** Road speed counts miles; saved every tenth of a mile. */
    void add(double mph, double dtSec) { if (m.add(mph, dtSec)) save(); }

    Double oilLeft() { return m.oilMilesLeft(LocalDate.now()); }

    /** "oil due in 410 mi" for the menu; null when not known. */
    String oilLine() {
        Double left = oilLeft();
        if (left == null) return null;
        return left >= 0 ? String.format(Locale.US, "oil due in %,d mi", Math.round(left))
                : String.format(Locale.US, "oil %,d mi over", Math.round(-left));
    }

    /** The one reminder note when an item first turns due; null when nothing new. Marks it as announced. */
    String takeReminder() {
        List<String> a = m.takeAlerts(LocalDate.now());
        if (a.isEmpty()) return null;
        save();
        return (a.size() == 1 ? a.get(0) : a.size() + " items") + " due · tap for Maintenance";
    }
}
