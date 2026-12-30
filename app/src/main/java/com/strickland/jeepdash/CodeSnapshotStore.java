package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.CodeSnapshots;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The engine values logged when a trouble code newly appeared (see CodeSnapshots): the last 20 snapshots, in a small text file
 * in the app's private files. Jeep only. Clearing codes never touches it.
 */
final class CodeSnapshotStore {
    private CodeSnapshotStore() { }

    private static final String FILE = "code_snapshots.txt";
    private static CodeSnapshots.Log log;

    private static File file(Context c) { return new File(c.getApplicationContext().getFilesDir(), FILE); }

    private static synchronized CodeSnapshots.Log get(Context c) {
        if (log == null) {
            String text = null;
            File f = file(c);
            if (f.isFile() && f.length() < 1_000_000) {
                try {
                    java.io.FileInputStream in = new java.io.FileInputStream(f);
                    try {
                        byte[] b = new byte[(int) f.length()];
                        int n = 0, r;
                        while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
                        text = new String(b, 0, n, StandardCharsets.UTF_8);
                    } finally {
                        in.close();
                    }
                } catch (IOException e) {
                    Diag.info("CODES", "snapshot file unreadable: " + e.getMessage());
                }
            }
            log = CodeSnapshots.Log.parse(text);
            File kept = new File(f.getPath() + com.strickland.jeepdash.core.TrimScale.KEPT);
            if (com.strickland.jeepdash.core.TrimScale.oldText(text) && !kept.exists()) {          // the original stays, next to the converted one
                try { java.nio.file.Files.copy(f.toPath(), kept.toPath()); } catch (IOException e) { Diag.info("CODES", "snapshot original not kept: " + e.getMessage()); }
            }
        }
        return log;
    }

    /** Saves the snapshot of a code that just appeared; one with no real value is not kept. */
    static synchronized void add(Context c, int code, long wallMs, CodeSnapshots.Sample at, List<CodeSnapshots.Sample> before) {
        CodeSnapshots.Log l = get(c);
        int was = l.size();
        l.add(new CodeSnapshots.Snap(code, wallMs, at, before));
        File f = file(c), tmp = new File(f.getPath() + ".tmp");
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(l.toText().getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            if (!tmp.renameTo(f)) Diag.info("CODES", "snapshot file not saved");
        } catch (IOException e) {
            Diag.info("CODES", "snapshot file not saved: " + e.getMessage());
        }
    }

    /** The newest snapshot for this code, or null when none was logged. */
    static synchronized CodeSnapshots.Snap latest(Context c, int code) { return get(c).latest(code); }
}
