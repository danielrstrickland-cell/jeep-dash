package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;

/**
 * "Find truck link" (Diagnostics, Silverado only): asks first, shows the probe's progress with a Cancel button, then
 * the result with a Share button for the log. The probe itself runs on the link thread (LinkService, core
 * SilveradoProbe); closing this window leaves it running and the menu entry comes back here.
 */
final class TruckLinkDialog {
    private static final long REFRESH_MS = 500;
    /** The automatic offer is made once per app run. */
    private static boolean offered;

    private final Activity activity;
    private final LinkService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private AlertDialog dialog;

    private TruckLinkDialog(Activity activity, LinkService service) {
        this.activity = activity;
        this.service = service;
    }

    /** When no setting is saved yet: offers the probe, once per run. */
    static void offerIfNeeded(Activity activity, LinkService service) {
        if (offered || service.savedLink() != null || service.probeRunning()) return;
        offered = true;
        show(activity, service);
    }

    static void show(Activity activity, LinkService service) {
        TruckLinkDialog d = new TruckLinkDialog(activity, service);
        if (service.probeRunning()) d.progress();
        else d.confirm();
    }

    private void confirm() {
        String saved = service.savedLink() == null ? "" : "\n\nA setting is already saved (" + service.savedLink()
                + "). Running this again looks for it afresh.";
        new AlertDialog.Builder(activity)
                .setTitle("Find truck link")
                .setMessage("Turn the key on (engine off or idling) and make sure the dongle is plugged into the truck.\n\n"
                        + "The app tries the dongle's line settings one by one and asks the truck which readings it supports. "
                        + "It takes up to a few minutes. It only reads: nothing is cleared or changed. "
                        + "The result is saved as a text file in Downloads/JeepDash to share." + saved)
                .setPositiveButton("Start", (d, w) -> {
                    if (service.startProbe()) progress();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void progress() {
        dialog = new AlertDialog.Builder(activity)
                .setTitle("Find truck link")
                .setMessage("Starting")
                .setPositiveButton("Close", null)
                .setNeutralButton("Cancel", null)
                .create();
        dialog.setOnDismissListener(d -> main.removeCallbacksAndMessages(null));
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            if (service.probeRunning()) service.cancelProbe();
            else share();
        });
        refresh();
    }

    private void refresh() {
        if (dialog == null || !dialog.isShowing()) return;
        Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (service.probeRunning()) {
            dialog.setMessage(service.probeLine() + "\n\nKeep the key on. Closing this window leaves it running.");
            neutral.setText("Cancel");
        } else {
            Uri log = service.probeLog();
            String where = log != null ? "The log is saved in Downloads/JeepDash." : "The log could not be saved; Share sends nothing.";
            String end = service.savedLink() != null ? "\n\nThe truck link is set up; the gauges start in a moment."
                    : "\n\nNo setting found. Share the log so it can be looked at.";
            dialog.setMessage(service.probeLine() + end + "\n\n" + where);
            neutral.setText("Share");
            neutral.setEnabled(log != null);
            return;                                 // ended: nothing more to follow
        }
        main.postDelayed(this::refresh, REFRESH_MS);
    }

    private void share() {
        try {
            Uri log = service.probeLog();
            if (log != null) DriveLogStore.shareText(activity, log, "Jeep Dash Silverado link probe");
        } catch (RuntimeException e) {
            new AlertDialog.Builder(activity).setTitle("Find truck link")
                    .setMessage("Could not open the share sheet. The file is in Downloads/JeepDash.")
                    .setPositiveButton("OK", null).show();
        }
    }
}
