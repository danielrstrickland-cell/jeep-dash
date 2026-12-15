package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;

import com.strickland.jeepdash.core.FlashCheck;

/**
 * "Check computer matches backup" (Diagnostics, Jeep only, engine off): asks first, shows that it is running, then lists
 * each flash byte as a match or a mismatch against the backup. Reads only (SCI command 26, the same read Jeep Tune's backup
 * uses). The check itself runs on the link thread (LinkService.flashStep).
 */
final class FlashCheckDialog {
    private final Activity activity;
    private final LinkService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private AlertDialog dialog;

    private FlashCheckDialog(Activity activity, LinkService service) {
        this.activity = activity;
        this.service = service;
    }

    static void show(Activity activity, LinkService service) {
        FlashCheckDialog d = new FlashCheckDialog(activity, service);
        if (service.flashCheckRunning()) d.progress();
        else if (service.flashCheckResult() != null) d.result();
        else d.confirm();
    }

    private void confirm() {
        if (!service.flashCheckAvailable()) {
            new AlertDialog.Builder(activity).setTitle("Check computer matches backup")
                    .setMessage("The dongle is not connected to the Jeep yet.").setPositiveButton("OK", null).show();
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle("Check computer matches backup")
                .setMessage("Run this with the engine OFF and the key on, the battery good.\n\nThe dash reads " + FlashCheck.TABLE.size()
                        + " fixed bytes of the engine computer's calibration (the rev limit, the checksum byte and a few more) and compares each with the"
                        + " value in your backup. It reads only (the same read Jeep Tune's backup uses) and changes nothing. A mismatch means the"
                        + " computer is not carrying the calibration that was backed up. The gauges are blank for a few seconds.")
                .setPositiveButton("Check", (d, w) -> {
                    if (service.startFlashCheck()) progress();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void progress() {
        dialog = new AlertDialog.Builder(activity).setTitle("Check computer matches backup").setMessage("Reading the computer...")
                .setNegativeButton("Close", null).create();
        dialog.setOnDismissListener(d -> main.removeCallbacksAndMessages(null));
        dialog.show();
        poll();
    }

    private void poll() {
        if (dialog == null || !dialog.isShowing()) return;
        if (service.flashCheckRunning()) {
            main.postDelayed(this::poll, 400);
            return;
        }
        dialog.dismiss();
        result();
    }

    private void result() {
        FlashCheck.Result r = service.flashCheckResult();
        if (r == null) {
            new AlertDialog.Builder(activity).setTitle("Check computer matches backup").setMessage("The check did not run (the link went away). Try again.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        StringBuilder sb = new StringBuilder(r.summary());
        for (FlashCheck.Line l : r.lines) sb.append("\n").append(l.matches() ? "ok   " : l.answered() ? "BAD  " : "--   ").append(l.text());
        if (service.flashCheckUri() != null) sb.append("\n\nSaved in Downloads/JeepDash.");
        AlertDialog.Builder b = new AlertDialog.Builder(activity).setTitle(r.outcome == FlashCheck.Outcome.MATCH ? "Computer matches the backup" : "Check computer matches backup")
                .setMessage(sb.toString()).setPositiveButton("OK", null)
                .setNeutralButton("Check again", (d, w) -> { if (service.startFlashCheck()) new FlashCheckDialog(activity, service).progress(); });
        if (service.flashCheckUri() != null)
            b.setNegativeButton("Share", (d, w) -> DriveLogStore.shareText(activity, service.flashCheckUri(), "Jeep Dash backup check"));
        b.show();
    }
}
