package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.strickland.jeepdash.core.QualityMode;
import com.strickland.jeepdash.scene.ModelStore;

import java.util.Arrays;
import java.util.Locale;

/**
 * The Holo look's 3D truck and quality settings: the truck model (the owner's full-detail file and an optional
 * lite one, or the built-in stand-in), how hard it leans, its lighting, the Quality mode, the hologram effects,
 * calm while moving and heat protection. Opened from the menu or by tapping the truck in edit mode.
 */
final class HoloSettingsDialog {
    private HoloSettingsDialog() { }

    static final String MOTION = "truck_motion", LIGHT = "truck_ev", QUALITY = "holo_quality", EFFECTS = "holo_effects",
            CALM = "holo_calm", DRIVE = "holo_trail", DASH_CAM = "holo_dashcam", ROAD_DEMO = "holo_road_demo", HIGHWAY_TIME = "holo_time", CLASSIC = "holo_classic",
            MAP_GROUND = GroundData.PREF;
    static final String[] SCENES = {"Projector room", "Drive: garage parked, highway moving"};
    static final String[] TRUCK_LOOKS = {"New: reflections, lamps, time of day", "Classic: the lighter, older look"};
    static final String[] GAUGE_LOOKS = {"Cinematic", "Dash cam"};

    interface Actions {
        void loadModel(String kind);
        void forgetModels();
        /** A different model slot was chosen: show it. */
        void modelChosen();
        void hideTruck();
        void settingsChanged();
    }

    /** "realistic", "lively", "exaggerated": how the motion setting reads in the menu. */
    static String motionLabel(float s) { return s < 0.25f ? "realistic" : s < 0.7f ? "lively" : "exaggerated"; }

    static void show(Activity a, SharedPreferences prefs, String found, Actions act) {
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(20 * d);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        String chosen = ModelStore.active(a);
        String showing = ModelStore.pick(a, QualityMode.pick(prefs.getString(QUALITY, null)));
        int tris = ModelStore.triangles(a, showing);
        String shownName = ModelStore.name(a, showing);
        TextView models = text(a, "Truck on show: " + ModelStore.label(showing) + (shownName == null ? "" : " (" + shownName + ")")
                + (tris > 0 ? String.format(Locale.US, ", %,d triangles", tris) : "")
                + (found == null ? "" : "\nMoving parts found: " + found)
                + "\nTap a model to show it. Tap an empty one to load its file; hold one to replace its file.", 14);
        box.addView(models);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final java.util.List<Button> slots = new java.util.ArrayList<>();
        final java.util.List<String> slotKinds = new java.util.ArrayList<>();
        slotKinds.add(ModelStore.AUTO);
        slotKinds.addAll(Arrays.asList(ModelStore.SLOTS));
        for (String k : slotKinds) {
            Button b = new Button(a);
            boolean has = ModelStore.AUTO.equals(k) || ModelStore.has(a, k);
            int n = ModelStore.triangles(a, k);
            b.setText((k.equals(chosen) ? "\u25cf " : "") + ModelStore.label(k)
                    + (ModelStore.AUTO.equals(k) ? "" : !has ? "\n(load)" : n > 0 ? String.format(Locale.US, "\n%,dk", Math.round(n / 1000f)) : "\n(loaded)"));
            b.setTextSize(12);
            b.setAllCaps(false);
            row.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            slots.add(b);
        }
        box.addView(row);
        Button standIn = new Button(a);
        standIn.setText("Forget all models (use the built-in stand-in)");
        standIn.setEnabled(!ModelStore.available(a).isEmpty());
        box.addView(standIn);

        box.addView(text(a, "Body lean", 13));
        final TextView motionText = text(a, "", 14);
        SeekBar motion = new SeekBar(a);
        motion.setMax(100);
        motion.setProgress(Math.round(prefs.getFloat(MOTION, 0.35f) * 100));
        motionText.setText(motionLabel(motion.getProgress() / 100f));
        box.addView(motion);
        box.addView(motionText);

        box.addView(text(a, "Lighting", 13));
        final TextView lightText = text(a, "", 14);
        SeekBar light = new SeekBar(a);
        light.setMax(8);
        light.setProgress(Math.round((prefs.getFloat(LIGHT, 0) + 2) * 2));
        lightText.setText(ev(light.getProgress()));
        box.addView(light);
        box.addView(lightText);

        box.addView(text(a, "Scene", 13));
        Spinner sceneSpin = new Spinner(a);
        ArrayAdapter<String> sa = new ArrayAdapter<>(a, android.R.layout.simple_spinner_item, SCENES);
        sa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sceneSpin.setAdapter(sa);
        sceneSpin.setSelection(prefs.getBoolean(DRIVE, false) ? 1 : 0);
        box.addView(sceneSpin);
        box.addView(text(a, "Truck look (Drive scene)", 13));
        Spinner truckSpin = new Spinner(a);
        ArrayAdapter<String> tl = new ArrayAdapter<>(a, android.R.layout.simple_spinner_item, TRUCK_LOOKS);
        tl.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        truckSpin.setAdapter(tl);
        truckSpin.setSelection(prefs.getBoolean(CLASSIC, false) ? 1 : 0);
        box.addView(truckSpin);
        box.addView(text(a, "Highway gauges (Drive scene)", 13));
        Spinner lookSpin = new Spinner(a);
        ArrayAdapter<String> la = new ArrayAdapter<>(a, android.R.layout.simple_spinner_item, GAUGE_LOOKS);
        la.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        lookSpin.setAdapter(la);
        lookSpin.setSelection(prefs.getBoolean(DASH_CAM, false) ? 1 : 0);
        box.addView(lookSpin);
        box.addView(text(a, "Highway time of day (new look)", 13));
        Spinner timeSpin = new Spinner(a);
        ArrayAdapter<String> ta = new ArrayAdapter<>(a, android.R.layout.simple_spinner_item, com.strickland.jeepdash.core.DayLight.CHOICES);
        ta.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        timeSpin.setAdapter(ta);
        timeSpin.setSelection(Math.max(0, Math.min(com.strickland.jeepdash.core.DayLight.CHOICES.length - 1, prefs.getInt(HIGHWAY_TIME, 0))));
        box.addView(timeSpin);
        CheckBox demo = check(a, "Highway demo (show the highway while parked, as if at 55 mph)", prefs.getBoolean(ROAD_DEMO, false));
        box.addView(demo);
        CheckBox mapGround = check(a, "Map ground (Drive scene: the truck on the satellite picture and terrain of where the Jeep is)",
                prefs.getBoolean(MAP_GROUND, false));
        box.addView(mapGround);
        final TextView groundText = text(a, "", 12);
        final Runnable groundNote = () -> groundText.setText(groundNote(a, prefs));
        groundNote.run();
        box.addView(groundText);

        box.addView(text(a, "Quality mode", 13));
        Spinner quality = new Spinner(a);
        ArrayAdapter<String> ad = new ArrayAdapter<>(a, android.R.layout.simple_spinner_item, QualityMode.MODES);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        quality.setAdapter(ad);
        quality.setSelection(Arrays.asList(QualityMode.MODES).indexOf(QualityMode.pick(prefs.getString(QUALITY, null))));
        box.addView(quality);
        TextView hint = text(a, "Ultra: 30 a second, soft shadow and shading. High: 60 a second. Power saver: 30 a second, "
                + "cooler and lighter on the battery. Drag the truck to look round it, pinch to zoom, double-tap to reset.", 12);
        box.addView(hint);

        CheckBox effects = check(a, "Hologram effects (scanlines, glow, flicker)", prefs.getBoolean(EFFECTS, true));
        CheckBox calm = check(a, "Calm while moving (no flicker or big animations above 5 mph)", prefs.getBoolean(CALM, true));
        CheckBox heat = check(a, "Heat protection (lower the quality when the tablet runs hot)", prefs.getBoolean(TabletHealth.PREF_PROTECT, true));
        box.addView(effects);
        box.addView(calm);
        box.addView(heat);

        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        AlertDialog dlg = HoloDialogs.show(HoloDialogs.builder(a, true)
                .setTitle("3D truck and quality")
                .setView(scroll)
                .setPositiveButton("Done", null)
                .setNegativeButton("Hide the truck", (x, w) -> act.hideTruck()), true, true);

        Runnable save = () -> {
            prefs.edit()
                    .putFloat(MOTION, motion.getProgress() / 100f)
                    .putFloat(LIGHT, light.getProgress() / 2f - 2)
                    .putString(QUALITY, QualityMode.MODES[Math.max(0, quality.getSelectedItemPosition())])
                    .putBoolean(EFFECTS, effects.isChecked())
                    .putBoolean(CALM, calm.isChecked())
                    .putBoolean(TabletHealth.PREF_PROTECT, heat.isChecked())
                    .putBoolean(DRIVE, sceneSpin.getSelectedItemPosition() == 1)
                    .putBoolean(CLASSIC, truckSpin.getSelectedItemPosition() == 1)
                    .putBoolean(DASH_CAM, lookSpin.getSelectedItemPosition() == 1)
                    .putBoolean(ROAD_DEMO, demo.isChecked())
                    .putInt(HIGHWAY_TIME, timeSpin.getSelectedItemPosition())
                    .putBoolean(MAP_GROUND, mapGround.isChecked())
                    .apply();
            act.settingsChanged();
            groundNote.run();
            // what it says a moment later (waiting for GPS, no imagery here, or what the ground was made from)
            groundText.postDelayed(groundNote, 3000);
        };
        SeekBar.OnSeekBarChangeListener bars = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p, boolean user) {
                motionText.setText(motionLabel(motion.getProgress() / 100f));
                lightText.setText(ev(light.getProgress()));
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { save.run(); }
        };
        motion.setOnSeekBarChangeListener(bars);
        light.setOnSeekBarChangeListener(bars);
        AdapterView.OnItemSelectedListener picked = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { save.run(); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        };
        quality.setOnItemSelectedListener(picked);
        sceneSpin.setOnItemSelectedListener(picked);
        lookSpin.setOnItemSelectedListener(picked);
        truckSpin.setOnItemSelectedListener(picked);
        timeSpin.setOnItemSelectedListener(picked);
        for (CheckBox c : new CheckBox[]{effects, calm, heat, demo}) c.setOnCheckedChangeListener((b, on) -> save.run());
        mapGround.setOnCheckedChangeListener((b, on) -> {
            // it needs the GPS position: ask for location the first time it is switched on
            if (on && a.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                a.requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, 22);
            save.run();
        });
        for (int i = 0; i < slots.size(); i++) {
            final String k = slotKinds.get(i);
            slots.get(i).setOnClickListener(v -> {
                dlg.dismiss();
                if (ModelStore.AUTO.equals(k) || ModelStore.has(a, k)) {
                    ModelStore.setActive(a, k);
                    act.modelChosen();
                } else {
                    act.loadModel(k);
                }
            });
            if (!ModelStore.AUTO.equals(k)) slots.get(i).setOnLongClickListener(v -> {
                dlg.dismiss();
                act.loadModel(k);
                return true;
            });
        }
        standIn.setOnClickListener(v -> {
            dlg.dismiss();
            act.forgetModels();
        });
    }

    /** The line under the Map ground switch: where it stands now, in plain words. */
    static String groundNote(Activity a, SharedPreferences prefs) {
        if (!prefs.getBoolean(MAP_GROUND, false))
            return "Off: the garage while parked, the highway while moving.";
        if (!prefs.getBoolean(DRIVE, false)) return "Map ground shows in the Drive scene: pick it under Scene.";
        if (prefs.getBoolean(ROAD_DEMO, false)) return "Map ground waits while the highway demo is on.";
        String now = GroundData.status();
        return now.isEmpty() ? "Map ground: starting. It needs a GPS fix and a downloaded map area with satellite (Map tab)." : now;
    }

    private static String ev(int progress) {
        float ev = progress / 2f - 2;
        return ev == 0 ? "as made" : String.format(Locale.US, "%s%.1f stops %s", ev > 0 ? "+" : "", ev, ev > 0 ? "brighter" : "darker");
    }

    private static TextView text(Activity a, String s, int size) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setPadding(0, Math.round(8 * a.getResources().getDisplayMetrics().density), 0, 0);
        return t;
    }

    private static CheckBox check(Activity a, String s, boolean on) {
        CheckBox c = new CheckBox(a);
        c.setText(s);
        c.setChecked(on);
        return c;
    }
}
