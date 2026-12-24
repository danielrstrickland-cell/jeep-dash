package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.core.CrossCheck;

/**
 * "Get cross-check data" (Cayenne): one big window that walks the person at the wheel through the steps (idle, blips,
 * hold 2000, hold 3000, idle) while the link thread records (LinkService.startCross). Closing it leaves the run going;
 * the CSV is saved to Downloads/JeepDash and handed to the auto-share folder when one is set up.
 */
final class CrossCheckDialog {
    private static final long REFRESH_MS = 300;

    private final Activity activity;
    private final LinkService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private AlertDialog dialog;
    private TextView step, text, small;
    private Button skipBtn;

    private CrossCheckDialog(Activity activity, LinkService service) {
        this.activity = activity;
        this.service = service;
    }

    static void show(Activity activity, LinkService service) {
        CrossCheckDialog d = new CrossCheckDialog(activity, service);
        if (service.crossRunning() || service.crossCsv() != null) d.progress();
        else d.confirm();
    }

    /** The fail-safe: one file with everything needed to diagnose the link (and the read-only value scan, if the dongle is linked). */
    private void debugTest() {
        String name = service.saveCrossDebug("debug test");
        boolean scanning = service.scanAvailable() && service.startScan();
        new AlertDialog.Builder(activity).setTitle("Debug test")
                .setMessage((name != null ? "Saved " + name + " in Downloads/JeepDash. " : "Could not save the debug file. ")
                        + (scanning ? "The read-only value scan is running too (about 2 minutes); its file is saved when it ends."
                        : "The dongle is not linked for reads, so only the link log was saved: that tells us why.")
                        + "\n\nSend Dan these files (Share, or Downloads/JeepDash).")
                .setPositiveButton("OK", null).show();
    }

    private void confirm() {
        if (!DriveLogStore.storageOk(activity)) {            // Android 9 and older: ask first, the file is saved to Downloads/JeepDash
            activity.requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 77);
            new AlertDialog.Builder(activity).setTitle("Allow storage")
                    .setMessage("Tap Allow on the next box so the result can be saved to Downloads/JeepDash. If you tap Deny it is still saved, in the app's own folder: " + DriveLogStore.whereText(activity) + ".\n\nThen tap Get cross-check data again.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        if (!service.crossAvailable()) {
            new AlertDialog.Builder(activity).setTitle("Get cross-check data")
                    .setMessage((service.noDongleWhy().startsWith("The Durametric") ? service.noDongleWhy() + " " : "The dongle is not connected to the car yet. ") + "Check the dongle is plugged in and the car is on, then try again. If it still will not connect, tap Debug test: it saves the whole connection log for Dan.")
                    .setPositiveButton("OK", null).setNegativeButton("Debug test", (d, w) -> debugTest()).show();
            return;
        }
        new AlertDialog.Builder(activity).setTitle("Get cross-check data")
                .setMessage("Do this AFTER Durametric is unplugged (they cannot share the car's port). Engine idling warm, in Park, foot ready on the pedal.\n\n"
                        + "About 5 minutes. If the engine can't be revved, tap Idle only. The screen tells you each step (you can skip a step or note that you couldn't hold the rpm): idle 2 minutes, three blips, hold 2000 rpm, hold 3000 rpm, idle again. "
                        + "It only reads (the same reads the gauges use) and changes nothing. The gauges are blank while it runs. "
                        + "The result is saved and sent to Dan's Drive by itself if this device has a Drive folder set up.")
                .setPositiveButton("Start", (d, w) -> {
                    if (service.startCross(false)) progress();
                })
                .setNeutralButton("Idle only (no revving)", (d, w) -> {
                    if (service.startCross(true)) progress();
                })
                .setNegativeButton("Debug test", (d, w) -> debugTest())
                .show();
    }

    private void progress() {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (24 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        step = new TextView(activity);
        step.setTextSize(34);
        step.setTypeface(Typeface.DEFAULT_BOLD);
        step.setGravity(Gravity.CENTER_HORIZONTAL);
        text = new TextView(activity);
        text.setTextSize(24);
        text.setGravity(Gravity.CENTER_HORIZONTAL);
        text.setPadding(0, pad / 2, 0, pad / 2);
        small = new TextView(activity);
        small.setTextSize(16);
        small.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(step);
        box.addView(text);
        box.addView(small);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        skipBtn = new Button(activity);
        skipBtn.setText("Skip this step");
        skipBtn.setOnClickListener(v -> service.crossSkip("skipped by the person at the car"));
        Button noHold = new Button(activity);
        noHold.setText("Could not hold the rpm");
        noHold.setOnClickListener(v -> {
            service.crossNote("could not hold the rpm asked; recorded what it did")  ;
            android.widget.Toast.makeText(activity, "Noted. It keeps recording what you can do.", android.widget.Toast.LENGTH_SHORT).show();
        });
        row.addView(skipBtn);
        row.addView(noHold);
        box.addView(row);
        dialog = new AlertDialog.Builder(activity)
                .setTitle("Cross-check")
                .setView(box)
                .setPositiveButton("Close", null)
                .setNeutralButton("Stop", null)
                .create();
        dialog.setOnDismissListener(d -> main.removeCallbacksAndMessages(null));
        dialog.show();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            if (service.crossRunning()) service.cancelCross();
            else share();
        });
        refresh();
    }

    private void refresh() {
        if (dialog == null || !dialog.isShowing()) return;
        CrossCheck c = service.cross();
        Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        long now = System.currentTimeMillis();
        if (c == null) {
            step.setText("No run");
            neutral.setEnabled(false);
        } else if (service.crossRunning()) {
            int left = c.secondsLeft(now);
            step.setText(c.stepName(now));
            text.setText(c.instruction(now));
            small.setText(String.format(java.util.Locale.US, "%d:%02d left\n%s", left / 60, left % 60, c.progress(now)));
            skipBtn.setEnabled(c.canSkip(now));
            neutral.setText(c.cancelled() ? "Stopping" : "Stop");
            neutral.setEnabled(!c.cancelled());
        } else {
            step.setText(c.stoppedSilent() || c.cancelled() ? "Stopped" : "Done");
            text.setText(c.progress(now));
            small.setText((service.crossUri() != null ? "Saved in " + DriveLogStore.whereText(activity) + " as " + service.crossName() + " (and a cross-debug file with the connection log).\n" : "Could not save the file.\n")
                    + (DriveShare.on(activity) ? "Sending to the Drive folder now; it retries by itself when the internet is back."
                    : "No Drive folder is set up on this device. Tap Share to send it, or use Save to USB / other, or take it from " + DriveLogStore.whereText(activity) + "."));
            neutral.setText("Share");
            neutral.setEnabled(service.crossCsv() != null);
            skipBtn.setEnabled(false);
            return;
        }
        main.postDelayed(this::refresh, REFRESH_MS);
    }

    private void share() {
        String name = service.crossName() != null ? service.crossName() : "cross-check.csv";
        SaveCopy.share(activity, service.crossUri(), service.crossCsv(), name, "Cayenne cross-check");
    }
}
