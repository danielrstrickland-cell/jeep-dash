package com.strickland.jeepdash;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;

import com.strickland.jeepdash.core.Catalog;

import java.util.Arrays;
import java.util.LinkedHashSet;

/**
 * The Map on its own full-screen page (Home, Map tile; Jeep only): the offline map and everything in {@link MapPanel}, with no
 * header of its own so the map gets the whole screen (only the system bars are kept clear). It hosts the panel the way the Jeep
 * Center's Map tab did: the panel starts when the screen does, GPS and the map's drawing run only while it is on screen, and the
 * link service is bound only while on screen. Back returns to Home when opened from Home.
 */
public class MapActivity extends Activity implements ServiceConnection {
    private LinkService service;
    private boolean bound;
    private MapPanel map;

    @Override
    public void onBackPressed() { HomeNav.back(this, false); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            int l, t, r, bt;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                l = i.left; t = i.top; r = i.right; bt = i.bottom;
            } else {
                l = ins.getSystemWindowInsetLeft(); t = ins.getSystemWindowInsetTop();
                r = ins.getSystemWindowInsetRight(); bt = ins.getSystemWindowInsetBottom();
            }
            v.setPadding(l, t, r, bt);
            return ins;
        });
        map = new MapPanel(new MapPanel.Host() {
            @Override public LinkService service() { return service; }
            @Override public Activity activity() { return MapActivity.this; }
        });
        root.addView(map, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        Diag.info("MAP", "Map screen opened");
    }

    @Override
    protected void onStart() {
        super.onStart();
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
        if (map != null) map.start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (map != null) map.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onStop() {
        if (map != null) map.stop();                       // before the service is let go: the panel turns its GPS request off through it
        if (service != null) service.setActiveParams(new LinkedHashSet<>(Arrays.asList("rpm", "batt_v", "coolant")));
        service = null;
        if (bound) {
            unbindService(this);
            bound = false;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (map != null) { map.destroy(); map = null; }
        super.onDestroy();
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ((LinkService.LocalBinder) binder).service();
        service.setActiveParams(new LinkedHashSet<>(Arrays.asList("rpm", "batt_v", "coolant", "speed", Catalog.SOCKET_V)));   // what the Center read off its Live tab
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }
}
