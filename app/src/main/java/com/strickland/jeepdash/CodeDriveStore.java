package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;

import com.strickland.jeepdash.core.CodeDrives;

import java.util.List;

/**
 * The Jeep's stored codes drive by drive (see CodeDrives), kept in prefs "dash" under "code_drives". Every read of the
 * codes made while a drive log is open is added by the link service. Jeep only; clearing codes never touches it.
 */
final class CodeDriveStore {
    private CodeDriveStore() { }

    private static final String KEY = "code_drives";
    private static CodeDrives drives;

    static synchronized CodeDrives get(Context c) {
        if (drives == null) drives = CodeDrives.parse(prefs(c).getString(KEY, null));
        return drives;
    }

    private static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE); }

    /** A read of the codes came back while the drive log that started at driveStartMs was open. */
    static synchronized void record(Context c, long driveStartMs, long wallMs, long logMs, List<Integer> codes) {
        if (codes == null || driveStartMs <= 0) return;
        CodeDrives d = get(c);
        d.record(driveStartMs, wallMs, logMs, codes);
        prefs(c).edit().putString(KEY, d.toText()).apply();
    }

    /**
     * The drive log closed under this name. Returns the drive's reads as a CSV to save next to it, or null when no
     * read was made during that drive.
     */
    static synchronized String closed(Context c, long driveStartMs, String logName) {
        CodeDrives d = get(c);
        CodeDrives.Drive drive = d.drive(driveStartMs);
        if (drive == null || drive.reads.isEmpty()) return null;
        d.named(driveStartMs, logName);
        prefs(c).edit().putString(KEY, d.toText()).apply();
        return d.csv(drive, java.util.TimeZone.getDefault());
    }
}
