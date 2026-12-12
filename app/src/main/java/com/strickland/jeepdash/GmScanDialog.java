package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;

/**
 * "Scan GM values" (Diagnostics, Silverado only): asks first, shows the scan's progress with a Cancel button, then the
 * result with a Share button for the log. The scan itself runs on the link thread (LinkService, core GmScan); closing
 * this window leaves it running and the menu entry comes back here. Same pattern as {@link TruckLinkDialog}.
 */
final class GmScanDialog {
    private static final long REFRESH_MS = 500;
    private static final String TITLE = "Scan GM values";

    private final Activity activity;
    private final LinkService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private AlertDialog dialog;

    private GmScanDialog(Activity activity, LinkService service) {
        this.activity = activity;
        this.service = service;
    }

    static void show(Activity activity, LinkService service) {
        GmScanDialog d = new GmScanDialog(activity, service);
        if (service.gmScanRunning()) d.progress();
        else if (service.savedLink() == null) {
            new AlertDialog.Builder(activity).setTitle(TITLE)
                    .setMessage("The truck link is not set up yet. Run Diagnostics › Find truck link first.")
                    .setPositiveButton("OK", null).show();
        } else d.confirm();
    }

    private void confirm() {
        new AlertDialog.Builder(activity)
                .setTitle(TITLE)
                .setMessage("Start the engine and let it idle until warm for the best results, and keep the key on. "
                        + "Park with the handbrake on.\n\n"
                        + "The app asks the engine computer for GM enhanced readings one by one (about 1,500 of them, "
                        + "roughly 8 minutes) and records which ones answer. It only reads: nothing is cleared, changed "
                        + "or tested. The result is saved as a text file in Downloads/JeepDash to share.")
                .setPositiveButton("Start", (d, w) -> {
                    if (service.startGmScan()) progress();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void progress() {
        dialog = new AlertDialog.Builder(activity)
                .setTitle(TITLE)
                .setMessage("Starting")
                .setPositiveButton("Close", null)
                .setNeutralButton("Cancel", null)
                .create();
        dialog.setOnDismissListener(d -> main.removeCallbacksAndMessages(null));
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            if (service.gmScanRunning()) service.cancelGmScan();
            else share();
        });
        refresh();
    }

    private void refresh() {
        if (dialog == null || !dialog.isShowing()) return;
        Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (service.gmScanRunning()) {
            dialog.setMessage(service.gmScanLine() + "\n\nKeep the key on and the engine idling. Closing this window leaves it running.");
            neutral.setText("Cancel");
        } else {
            Uri log = service.gmScanLog();
            String where = log != null ? "The log is saved in Downloads/JeepDash." : "The log could not be saved; Share sends nothing.";
            dialog.setMessage(service.gmScanLine() + "\n\nShare the log so it can be looked at.\n\n" + where);
            neutral.setText("Share");
            neutral.setEnabled(log != null);
            return;                                 // ended: nothing more to follow
        }
        main.postDelayed(this::refresh, REFRESH_MS);
    }

    private void share() {
        try {
            Uri log = service.gmScanLog();
            if (log != null) DriveLogStore.shareText(activity, log, "Jeep Dash GM scan");
        } catch (RuntimeException e) {
            new AlertDialog.Builder(activity).setTitle(TITLE)
                    .setMessage("Could not open the share sheet. The file is in Downloads/JeepDash.")
                    .setPositiveButton("OK", null).show();
        }
    }
}
