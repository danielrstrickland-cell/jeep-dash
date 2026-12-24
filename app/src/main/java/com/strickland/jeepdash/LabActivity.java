package com.strickland.jeepdash;

import android.os.Bundle;
import android.widget.LinearLayout;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.Vehicle;

/**
 * Lab, on its own screen (Home, Lab tile; the Jeep and the Cayenne, reads only): the same LabView the Jeep Center's Lab tab used, in the glass
 * frame. It asks the engine computer for values only while it is on screen: a 300 ms tick renews the read lease in LabQueue
 * (it runs out 3 s after the screen goes), and the screen's own state is saved when it stops.
 */
public class LabActivity extends GlassActivity {
    private static final long TICK_MS = 300;
    private LabView lab;
    private boolean ticking;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!ticking) return;
            if (lab != null) lab.tick();
            main.postDelayed(this, TICK_MS);
        }
    };

    @Override protected String screenTitle() { return "Lab"; }

    @Override protected String screenSubtitle() { return "Decode and explore; reads only"; }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Catalog.vehicle() != Vehicle.JEEP && Catalog.vehicle() != Vehicle.PORSCHE) finish();
    }

    @Override
    protected void buildBody(LinearLayout body) {
        if (lab != null) lab.stop();
        if (Catalog.vehicle() != Vehicle.JEEP && Catalog.vehicle() != Vehicle.PORSCHE) { lab = null; return; }
        lab = new LabView(this, () -> service, ink);
        body.addView(lab, new LinearLayout.LayoutParams(-1, -2));
    }

    @Override
    protected void onStart() {
        super.onStart();
        ticking = true;
        main.post(tick);
    }

    @Override
    protected void onStop() {
        ticking = false;
        main.removeCallbacks(tick);
        if (lab != null) lab.stop();
        super.onStop();
    }
}
