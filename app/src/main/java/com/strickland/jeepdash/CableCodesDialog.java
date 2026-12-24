package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.widget.ScrollView;
import android.widget.TextView;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.CarCheck;
import com.strickland.jeepdash.core.LogNames;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The whole-car check through the Durametric cable: the stored codes of every module with a known connect message (engine, cluster, Tiptronic, vehicle electrical system, more as they are added), saved with date and mileage and compared with the check before. Read only: there is no clear here.
 * Durametric's wording is used only for codes seen on its screen; others show their number.
 */
final class CableCodesDialog {
    private CableCodesDialog() { }

    static void show(Activity a, LinkService service) {
        CableLink link = service.cableLink();
        TextView t = new TextView(a);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextSize(13);
        int pad = Math.round(16 * a.getResources().getDisplayMetrics().density);
        t.setPadding(pad, pad, pad, pad);
        ScrollView sv = new ScrollView(a);
        sv.addView(t);
        AlertDialog d = new AlertDialog.Builder(a).setTitle("Whole-car check (Durametric cable, read only)").setView(sv)
                .setPositiveButton("Close", null).setNeutralButton("Share / save a copy", null).create();
        d.show();
        final String[] report = {null}, savedName = {null};
        final android.net.Uri[] saved = {null};
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            SaveCopy.share(a, saved[0], report[0], savedName[0], "Whole-car check");
        });
        if (link == null) {
            t.setText("The cable link is not running. Turn it on in USB cable test (Use the cable for gauges and codes), with the cable plugged in.");
            return;
        }
        final CableLink l = link;
        final android.content.SharedPreferences prefs = a.getSharedPreferences("carcheck", Activity.MODE_PRIVATE);
        final boolean[] asked = {false};
        final long[] since = {System.currentTimeMillis()};
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (report[0] != null || !d.isShowing()) return;
            if (!asked[0]) {
                if (l.cableReady()) {                              // the link is up (it takes a moment after a test or a plug-in)
                    asked[0] = true;
                    l.readCodes(chk -> {
                        CarCheck.Check prev = CarCheck.decode(prefs.getString("last", null));
                        String rep = CarCheck.report(chk, prev);
                        prefs.edit().putString("last", CarCheck.encode(chk)).apply();          // the next check compares with this one
                        report[0] = rep;
                        String name = LogNames.named(Catalog.vehicle(), "car-check-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(chk.timeMs)) + ".txt");
                        saved[0] = DriveLogStore.saveText(a, name, rep);
                        savedName[0] = name;
                        t.setText(rep + "Saved as " + name + ".");
                        d.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(true);
                    });
                } else if (System.currentTimeMillis() - since[0] > 25_000) {
                    report[0] = "";
                    t.setText("The cable is not ready: " + l.status() + "\n\nNothing was read. Check the cable is plugged in and USB is allowed, then open this again.");
                    return;
                } else {
                    t.setText("Whole-car check: waiting for the cable…\n" + l.status());
                }
            } else {
                t.setText("Whole-car check, reading each module through the cable (about a minute)…\n" + l.status());
            }
            t.postDelayed(tick[0], 400);
        };
        t.setText("Whole-car check: starting…");
        t.post(tick[0]);
    }
}
