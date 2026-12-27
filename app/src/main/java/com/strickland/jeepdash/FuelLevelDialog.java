package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.strickland.jeepdash.core.FuelUse;

import java.util.Locale;

/**
 * "Fuel left": type what is in the tank (gallons, or a fraction of the tank) and the dash subtracts what it works out
 * it burns while connected. It is an estimate: the fuel burn is worked out from air flow and corrected by fill-ups
 * (see FuelDialog); the Jeep's fuel sender does not answer the dongle, so the gauge in the cluster is not read.
 */
final class FuelLevelDialog {
    private FuelLevelDialog() { }

    static void show(Activity a, Runnable onChanged) {
        final FuelUse fuel = FuelStore.get(a);
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(20 * d);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        Double left = fuel.levelGal();
        TextView now = new TextView(a);
        now.setTextSize(16);
        now.setText(left == null ? "No level entered yet. Tell the dash what is in the tank now."
                : String.format(Locale.US, "About %.1f gal left (an estimate, from %.0f gal tank).%s", left, fuel.tankGal(),
                fuel.levelIncomplete() ? " Readings were missing for part of the driving, so there may be less than shown." : ""));
        box.addView(now);

        box.addView(label(a, "Gallons in the tank now, or tap a fraction:", pad));
        final EditText gal = number(a, left == null ? "" : String.format(Locale.US, "%.1f", left));
        box.addView(gal);
        LinearLayout fr = new LinearLayout(a);
        fr.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"Empty", "1/4", "1/2", "3/4", "Full"};
        double[] shares = {0, 0.25, 0.5, 0.75, 1};
        for (int i = 0; i < names.length; i++) {
            final double share = shares[i];
            android.widget.Button b = new android.widget.Button(a);
            b.setText(names[i]);
            b.setAllCaps(false);
            b.setOnClickListener(v -> gal.setText(String.format(Locale.US, "%.1f", share * fuel.tankGal())));
            fr.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        box.addView(fr);

        box.addView(label(a, "Tank size, gallons (about 23 for a ZJ; check your own):", pad));
        final EditText tank = number(a, String.format(Locale.US, "%.1f", fuel.tankGal()));
        box.addView(tank);

        box.addView(label(a, "Miles driven since without the dash (optional; taken off at the economy the dash has learned):", pad));
        final EditText miles = number(a, "");
        box.addView(miles);

        TextView note = new TextView(a);
        note.setTextSize(12);
        note.setPadding(0, pad / 2, 0, 0);
        note.setText("Filling the tank to full and using Fuel: calibrate at fill-up sets this to a full tank and corrects "
                + "the burn figure. Treat the gauge as an estimate, and the cluster gauge as the final word.");
        box.addView(note);

        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        new AlertDialog.Builder(a)
                .setTitle("Fuel left")
                .setView(scroll)
                .setPositiveButton("Set", (dlg, w) -> {
                    double t = parse(tank.getText().toString());
                    if (t > 0) fuel.setTankGal(t);
                    double g = parse(gal.getText().toString());
                    double mi = parse(miles.getText().toString());
                    if (g >= 0 && !Double.isNaN(g)) {
                        fuel.setLevel(g);
                        if (mi > 0) {
                            Double mpg = fuel.learnedMpg();
                            if (mpg != null) fuel.takeOff(mi / mpg);
                            else message(a, "Miles not taken off", "The dash has not learned your economy yet (it needs 2 gal "
                                    + "counted since a fill-up), so it cannot work out the fuel for those miles.");
                        }
                    }
                    FuelStore.save();
                    onChanged.run();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static TextView label(Activity a, String s, int pad) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setPadding(0, pad / 2, 0, 0);
        return t;
    }

    private static EditText number(Activity a, String text) {
        EditText e = new EditText(a);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setEms(6);
        e.setText(text);
        return e;
    }

    private static void message(Activity a, String title, String text) {
        new AlertDialog.Builder(a).setTitle(title).setMessage(text).setPositiveButton("OK", null).show();
    }

    private static double parse(String s) {
        try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return Double.NaN; }
    }
}
