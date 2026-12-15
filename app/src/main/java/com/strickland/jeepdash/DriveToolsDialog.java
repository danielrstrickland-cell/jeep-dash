package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.core.PowerRun;

import java.util.Locale;

/** The power run and brake test menu entries: instructions, the weight and drag settings, arm and disarm. */
final class DriveToolsDialog {
    private DriveToolsDialog() { }

    static void power(Activity a, DriveTools t, Runnable changed) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * a.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView msg = new TextView(a);
        msg.setText(String.format(Locale.US, "On a flat, clear road, roll up to %.0f mph in 2nd or Drive, then floor it past %.0f mph and lift off. "
                + "Wheel horsepower is weight x acceleration x speed, from the road speed (and GPS speed as a check). The weight is yours to set: "
                + "the ZJ 5.9 is about 4,000 lb plus you, plus fuel and anything in it. A hill spoils it, so the result says if the road was not flat.",
                t.power.startMph(), t.power.endMph()));
        msg.setTextSize(15);
        box.addView(msg);
        TextView lb = new TextView(a);
        lb.setText("Weight in pounds");
        lb.setPadding(0, pad / 2, 0, 0);
        box.addView(lb);
        EditText weight = new EditText(a);
        weight.setInputType(InputType.TYPE_CLASS_NUMBER);
        weight.setText(String.format(Locale.US, "%.0f", t.power.massLb()));
        box.addView(weight);
        CheckBox aero = new CheckBox(a);
        aero.setText("Add air and rolling drag (estimates, off = what accelerates the mass)");
        aero.setChecked(t.power.aero());
        box.addView(aero);
        TextView st = new TextView(a);
        st.setText(t.status());
        box.addView(st);
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Power run").setView(box)
                .setPositiveButton(t.powerArmed() ? "Re-arm" : "Arm", (d, w) -> {
                    apply(weight, aero, t);
                    t.armPower();
                    changed.run();
                })
                .setNegativeButton("Close", (d, w) -> apply(weight, aero, t));
        if (t.powerArmed()) b.setNeutralButton("Disarm", (d, w) -> { t.cancelPower(); changed.run(); });
        b.show();
    }

    private static void apply(EditText weight, CheckBox aero, DriveTools t) {
        try {
            double lb = Double.parseDouble(weight.getText().toString().trim());
            if (lb >= 2000 && lb <= 12000) t.setMassLb(lb);
        } catch (NumberFormatException ignored) {
            // the old weight stays
        }
        t.setAero(aero.isChecked());
    }

    static void brake(Activity a, DriveTools t, Runnable changed) {
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Brake test")
                .setMessage("On a clear, straight, dry road with nobody close behind: get over 30 mph, then brake hard to a full stop.\n\n"
                        + "Peak and average deceleration come from the tablet's accelerometer (so keep it still in its mount), the stopping distance "
                        + "from the road speed over time. Not a calibrated brake tester. A stop from under 30 mph is ignored.\n\n" + t.status())
                .setPositiveButton(t.brakeArmed() ? "Re-arm" : "Arm", (d, w) -> { t.armBrake(); changed.run(); })
                .setNegativeButton("Close", null);
        if (t.brakeArmed()) b.setNeutralButton("Disarm", (d, w) -> { t.cancelBrake(); changed.run(); });
        b.show();
    }
}
