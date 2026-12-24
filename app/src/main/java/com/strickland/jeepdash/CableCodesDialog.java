package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.widget.ScrollView;
import android.widget.TextView;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.LogNames;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Fault codes per module through the Durametric cable (cluster, Tiptronic, vehicle electrical system). Read only: there is no clear here.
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
        AlertDialog d = new AlertDialog.Builder(a).setTitle("Codes through the Durametric cable (read only)").setView(sv)
                .setPositiveButton("Close", null).setNeutralButton("Share / save a copy", null).create();
        d.show();
        final String[] report = {null};
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            String name = LogNames.named(Catalog.vehicle(), "cable-codes-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt");
            DriveLogStore.saveText(a, name, report[0]);
            SaveCopy.share(a, null, report[0], name, "Cable codes");
        });
        if (link == null) {
            t.setText("The cable link is not running. Turn it on in USB cable test (Use the cable for gauges and codes), with the cable plugged in.");
            return;
        }
        t.setText("Reading each module through the cable (about a minute)…\n\n" + link.status());
        link.readCodes(rep -> {
            report[0] = rep;
            t.setText(rep.isEmpty() ? "No answer." : rep + "Nothing was cleared or changed.");
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(true);
        });
    }
}
