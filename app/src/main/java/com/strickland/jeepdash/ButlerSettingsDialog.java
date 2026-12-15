package com.strickland.jeepdash;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.ButlerVoice;

/**
 * Map tab > Voice: Standard (Android) or Butler, the Butler's four speakers with a Play sample each, speed, a Test button, and the
 * download of the voice (Wi-Fi only, on the shared download service). Plain dialog, same style as the route steps list.
 */
final class ButlerSettingsDialog {
    private ButlerSettingsDialog() { }

    static void show(final Context ctx, final Nav nav) {
        final Handler main = new Handler(Looper.getMainLooper());
        final float dp = ctx.getResources().getDisplayMetrics().density;
        final LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Math.round(16 * dp), Math.round(8 * dp), Math.round(16 * dp), Math.round(8 * dp));

        // voice choice
        col.addView(heading(ctx, "Voice", dp));
        final RadioGroup mode = new RadioGroup(ctx);
        final RadioButton std = new RadioButton(ctx), but = new RadioButton(ctx);
        std.setText("Standard (Android)");
        but.setText("Butler (calm British voice, works with no connection)");
        std.setId(View.generateViewId());
        but.setId(View.generateViewId());
        mode.addView(std);
        mode.addView(but);
        mode.check(ButlerStore.wanted(ctx) ? but.getId() : std.getId());
        col.addView(mode);

        // download state
        final TextView status = new TextView(ctx);
        status.setTextSize(14);
        status.setTextColor(Color.DKGRAY);
        status.setPadding(0, Math.round(6 * dp), 0, 0);
        col.addView(status);
        final Button dl = new Button(ctx);
        col.addView(dl);

        // speakers
        col.addView(heading(ctx, "Butler speaker", dp));
        final RadioButton[] radios = new RadioButton[ButlerVoice.SPEAKERS.length];
        int cur = ButlerStore.speaker(ctx);
        for (int i = 0; i < ButlerVoice.SPEAKERS.length; i++) {
            final ButlerVoice.Speaker sp = ButlerVoice.SPEAKERS[i];
            LinearLayout line = new LinearLayout(ctx);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            RadioButton rb = new RadioButton(ctx);
            rb.setText(sp.label);
            rb.setId(View.generateViewId());
            radios[i] = rb;
            Button play = new Button(ctx);
            play.setText("Play sample");
            play.setOnClickListener(v -> playSample(ctx, sp.id));
            line.addView(rb, new LinearLayout.LayoutParams(0, -2, 1));
            line.addView(play);
            // the rows hold a button each, so they are not one RadioGroup: the checks are kept in step by hand
            rb.setOnClickListener(v -> {
                ButlerStore.setSpeaker(ctx, sp.id);
                for (RadioButton r : radios) r.setChecked(r == v);
            });
            col.addView(line);
            rb.setChecked(sp.id == cur);
        }

        // speed
        col.addView(heading(ctx, "Butler speed", dp));
        final TextView speedText = new TextView(ctx);
        speedText.setTextSize(14);
        speedText.setTextColor(Color.DKGRAY);
        col.addView(speedText);
        final SeekBar bar = new SeekBar(ctx);
        final int lo = (int) Math.round(ButlerVoice.MIN_SPEED * 100), hi = (int) Math.round(ButlerVoice.MAX_SPEED * 100);
        bar.setMax(hi - lo);
        bar.setProgress((int) Math.round(ButlerStore.speed(ctx) * 100) - lo);
        speedText.setText("Speed " + ButlerVoice.speedText(ButlerStore.speed(ctx)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (!user) return;
                double v = (lo + p) / 100.0;
                ButlerStore.setSpeed(ctx, v);
                speedText.setText("Speed " + ButlerVoice.speedText(v));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        col.addView(bar);

        Button test = new Button(ctx);
        test.setText("Test the voice");
        test.setOnClickListener(v -> nav.testVoice());
        col.addView(test);

        TextView credit = new TextView(ctx);
        credit.setText(ButlerVoice.CREDIT + ". Speech engine: sherpa-onnx (Apache-2.0). Runs on the tablet's CPU only.");
        credit.setTextSize(12);
        credit.setTextColor(Color.GRAY);
        credit.setPadding(0, Math.round(12 * dp), 0, 0);
        col.addView(credit);

        final Runnable refresh = new Runnable() {
            @Override public void run() {
                boolean installed = ButlerStore.installed(ctx);
                boolean queued = DownloadService.isQueued(ButlerJob.ID);
                if (queued) {
                    String line = DownloadService.line;
                    status.setText(line == null || line.isEmpty() ? "Butler voice: waiting to download (Wi-Fi only)" : line);
                    dl.setText("Downloading (Pause or Stop in the notification)");
                    dl.setEnabled(false);
                } else if (installed) {
                    dl.setEnabled(true);
                    status.setText("Butler voice is on the tablet (" + OfflineAreas.sizeText(ButlerStore.bytes(ctx)) + ").");
                    dl.setText("Delete the voice");
                } else {
                    dl.setEnabled(true);
                    status.setText("Butler voice is not on the tablet yet (" + OfflineAreas.sizeText(ButlerVoice.MODEL_BYTES) + ", Wi-Fi only). Until it is downloaded the Standard voice speaks.");
                    dl.setText("Download the Butler voice");
                }
            }
        };
        final Runnable[] tick = new Runnable[1];
        final boolean[] open = {true};
        tick[0] = () -> { if (!open[0]) return; refresh.run(); main.postDelayed(tick[0], 1000); };
        dl.setOnClickListener(v -> {
            if (ButlerStore.installed(ctx)) ButlerStore.delete(ctx);
            else ButlerJob.enqueue(ctx);
            refresh.run();
        });
        mode.setOnCheckedChangeListener((g, id) -> {
            boolean wantButler = id == but.getId();
            ButlerStore.setMode(ctx, wantButler ? ButlerVoice.BUTLER : ButlerVoice.STANDARD);
            if (wantButler && !ButlerStore.installed(ctx))
                Toast.makeText(ctx, ButlerVoice.NOT_DOWNLOADED_NOTE, Toast.LENGTH_LONG).show();
        });

        ScrollView sv = new ScrollView(ctx);
        sv.addView(col);
        AlertDialog d = new AlertDialog.Builder(ctx).setTitle("Voice").setView(sv).setPositiveButton("Close", null).create();
        d.setOnDismissListener(x -> open[0] = false);
        d.show();
        tick[0].run();
    }

    private static TextView heading(Context ctx, String s, float dp) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.BLACK);
        t.setPadding(0, Math.round(14 * dp), 0, Math.round(4 * dp));
        return t;
    }

    private static void playSample(Context ctx, int speaker) {
        if (!ButlerStore.installed(ctx)) {
            Toast.makeText(ctx, "Download the Butler voice first.", Toast.LENGTH_LONG).show();
            return;
        }
        ButlerEngine.get(ctx).say(ButlerVoice.SAMPLE_TEXT, speaker, ButlerStore.speed(ctx));
    }
}
