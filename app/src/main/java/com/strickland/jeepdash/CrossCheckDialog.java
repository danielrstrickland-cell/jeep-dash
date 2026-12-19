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

    private CrossCheckDialog(Activity activity, LinkService service) {
        this.activity = activity;
        this.service = service;
    }

    static void show(Activity activity, LinkService service) {
        CrossCheckDialog d = new CrossCheckDialog(activity, service);
        if (service.crossRunning() || service.crossCsv() != null) d.progress();
        else d.confirm();
    }

    private void confirm() {
        if (!service.crossAvailable()) {
            new AlertDialog.Builder(activity).setTitle("Get cross-check data")
                    .setMessage("The dongle is not connected to the car yet.").setPositiveButton("OK", null).show();
            return;
        }
        new AlertDialog.Builder(activity).setTitle("Get cross-check data")
                .setMessage("Do this AFTER Durametric is unplugged (they cannot share the car's port). Engine idling warm, in Park, foot ready on the pedal.\n\n"
                        + "About 5 minutes. The screen tells you each step: idle 2 minutes, three blips, hold 2000 rpm, hold 3000 rpm, idle again. "
                        + "It only reads (the same reads the gauges use) and changes nothing. The gauges are blank while it runs. "
                        + "The result is saved and sent to Dan's Drive by itself if this device has a Drive folder set up.")
                .setPositiveButton("Start", (d, w) -> {
                    if (service.startCross()) progress();
                })
                .setNegativeButton("Cancel", null)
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
            neutral.setText(c.cancelled() ? "Stopping" : "Stop");
            neutral.setEnabled(!c.cancelled());
        } else {
            step.setText(c.stoppedSilent() || c.cancelled() ? "Stopped" : "Done");
            text.setText(c.progress(now));
            small.setText((service.crossUri() != null ? "Saved in Downloads/JeepDash as " + service.crossName() + ".\n" : "Could not save the file.\n")
                    + (DriveShare.on(activity) ? "Sending to the Drive folder now; it retries by itself when the internet is back."
                    : "No Drive folder is set up on this device. Tap Share to send it, or take it from Downloads/JeepDash."));
            neutral.setText("Share");
            neutral.setEnabled(service.crossCsv() != null);
            return;
        }
        main.postDelayed(this::refresh, REFRESH_MS);
    }

    private void share() {
        try {
            if (service.crossUri() != null) {
                DriveLogStore.share(activity, service.crossUri(), "Cayenne cross-check");
            } else if (service.crossCsv() != null) {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, service.crossCsv());
                activity.startActivity(Intent.createChooser(i, "Cayenne cross-check"));
            }
        } catch (RuntimeException e) {
            new AlertDialog.Builder(activity).setTitle("Cross-check")
                    .setMessage("Could not open the share sheet. The file is in Downloads/JeepDash.")
                    .setPositiveButton("OK", null).show();
        }
    }
}
