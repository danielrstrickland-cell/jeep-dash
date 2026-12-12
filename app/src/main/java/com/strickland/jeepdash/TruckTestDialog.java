package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;

/**
 * "Full truck test" (Diagnostics, Silverado only): asks first, shows the current step with a Cancel button, then the
 * result block with a Share button for the one log file. The test runs on the link thread (LinkService, core TruckTest);
 * closing this window leaves it running and the menu entry comes back here. Same pattern as {@link GmScanDialog}.
 */
final class TruckTestDialog {
    private static final long REFRESH_MS = 500;
    private static final String TITLE = "Full truck test";

    private final Activity activity;
    private final LinkService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private AlertDialog dialog;

    private TruckTestDialog(Activity activity, LinkService service) {
        this.activity = activity;
        this.service = service;
    }

    static void show(Activity activity, LinkService service) {
        TruckTestDialog d = new TruckTestDialog(activity, service);
        if (service.fullTestRunning()) d.progress();
        else d.confirm();
    }

    private void confirm() {
        String link = service.savedLink() == null ? "\n\nNo truck link setting is saved yet; the test finds it first." : "";
        new AlertDialog.Builder(activity)
                .setTitle(TITLE)
                .setMessage("Key on, engine idling and warm, parked. Takes about 10 minutes. Reads only: nothing is changed.\n\n"
                        + "One run does everything: dongle and battery voltage, the truck link, every supported reading, the trouble "
                        + "codes (stored and pending, with names) and the GM extras. Then tap Share and send the one log file; it is also "
                        + "saved in Downloads/JeepDash." + link)
                .setPositiveButton("Start", (d, w) -> {
                    if (service.startFullTest()) progress();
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
            if (service.fullTestRunning()) service.cancelFullTest();
            else share();
        });
        refresh();
    }

    private void refresh() {
        if (dialog == null || !dialog.isShowing()) return;
        Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (service.fullTestRunning()) {
            dialog.setMessage(service.fullTestLine() + "\n\nKeep the key on and the engine idling. Closing this window leaves it running; this menu item brings it back.");
            neutral.setText("Cancel");
        } else {
            Uri log = service.fullTestLog();
            String where = log != null ? "The log is saved in Downloads/JeepDash." : "The log could not be saved; Share sends nothing.";
            dialog.setMessage(service.fullTestLine() + "\n\nShare the log so it can be looked at. The first lines say how each step went.\n\n" + where);
            neutral.setText("Share");
            neutral.setEnabled(log != null);
            return;                                 // ended: nothing more to follow
        }
        main.postDelayed(this::refresh, REFRESH_MS);
    }

    private void share() {
        try {
            Uri log = service.fullTestLog();
            if (log != null) DriveLogStore.shareText(activity, log, "Jeep Dash full truck test");
        } catch (RuntimeException e) {
            new AlertDialog.Builder(activity).setTitle(TITLE)
                    .setMessage("Could not open the share sheet. The file is in Downloads/JeepDash.")
                    .setPositiveButton("OK", null).show();
        }
    }
}
