package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.strickland.jeepdash.core.KindleBoard;

import java.util.List;

/**
 * The Kindle board setting (menu > App): the on/off switch, the address to type on the Kindle, and how often the
 * page refreshes while the engine runs and while parked. A small dialog, not a screen.
 */
final class KindleDialog {
    private KindleDialog() { }

    private static final int[] RUNNING = {30, 60, 120, 300}, PARKED = {120, 300, 600, 900};

    static void show(Activity a) {
        KindleServer srv = KindleServer.get(a);
        SharedPreferences prefs = a.getSharedPreferences(DashApp.PREFS, Activity.MODE_PRIVATE);
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(20 * d);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        CheckBox on = new CheckBox(a);
        on.setText("Kindle board (plain HTTP, port " + KindleBoard.PORT + ", this tablet's network only)");
        on.setChecked(srv.wanted());
        box.addView(on);
        TextView urls = text(a, "", 14, d);
        box.addView(urls);
        box.addView(text(a, "On the Kindle: join this tablet's hotspot, open the browser and type the address. "
                + "Pages: / (the board), /board.png (a picture for eips), /status.json. The address can change when the hotspot "
                + "restarts. In the Kindle's search bar, type ~ds and press Enter to stop its screensaver until it restarts.", 12, d));
        box.addView(text(a, "Refresh while the engine runs or the dongle is connected", 13, d));
        Spinner running = spinner(a, RUNNING, prefs.getInt(KindleServer.REFRESH_RUNNING_PREF, KindleBoard.RUNNING_REFRESH_S));
        box.addView(running);
        box.addView(text(a, "Refresh while parked", 13, d));
        Spinner parked = spinner(a, PARKED, prefs.getInt(KindleServer.REFRESH_PARKED_PREF, KindleBoard.PARKED_REFRESH_S));
        box.addView(parked);

        Runnable show = () -> {
            if (!on.isChecked()) { urls.setText("Off"); return; }
            List<String> list = KindleServer.urls();
            String state = srv.running() ? "" : "Could not start the server (port " + KindleBoard.PORT + " busy?)\n";
            urls.setText(state + (list.isEmpty() ? "No network address found: turn the hotspot or Wi-Fi on." : "Type one of these:\n" + android.text.TextUtils.join("\n", list)));
        };
        show.run();
        on.setOnCheckedChangeListener((b, isOn) -> { srv.setWanted(isOn); show.run(); });
        AdapterView.OnItemSelectedListener save = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                prefs.edit().putInt(KindleServer.REFRESH_RUNNING_PREF, RUNNING[Math.max(0, running.getSelectedItemPosition())])
                        .putInt(KindleServer.REFRESH_PARKED_PREF, PARKED[Math.max(0, parked.getSelectedItemPosition())]).apply();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        };
        running.setOnItemSelectedListener(save);
        parked.setOnItemSelectedListener(save);

        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        new AlertDialog.Builder(a).setTitle("Kindle board").setView(scroll).setPositiveButton("Done", null).show();
    }

    private static Spinner spinner(Activity a, int[] secs, int current) {
        String[] names = new String[secs.length];
        int at = 0;
        for (int i = 0; i < secs.length; i++) {
            names[i] = secs[i] < 60 || secs[i] % 60 != 0 ? secs[i] + " seconds" : secs[i] / 60 + (secs[i] == 60 ? " minute" : " minutes");
            if (secs[i] == current) at = i;
        }
        Spinner s = new Spinner(a);
        ArrayAdapter<String> ad = new ArrayAdapter<>(a, android.R.layout.simple_spinner_item, names);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(ad);
        s.setSelection(at);
        return s;
    }

    private static TextView text(Activity a, String s, int size, float d) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setPadding(0, Math.round(8 * d), 0, 0);
        return t;
    }
}
