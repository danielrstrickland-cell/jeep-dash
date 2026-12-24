package com.strickland.jeepdash;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.strickland.jeepdash.core.CableTest;
import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.LogNames;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Read-only test of the Durametric USB cable plugged into this head unit (USB host). Shows each step as it happens,
 * saves one report with the raw bytes to Downloads/JeepDash. It only sends what CableTest allows (the frames the
 * captures show); the cable stays on the car's diagnostic plug and the dongle must be off it.
 */
public class CableTestActivity extends Activity {
    private static final int VID = 0x0483, PID = 0x5740;
    private static final String ACTION_PERM = "com.strickland.jeepdash.USB_PERMISSION";

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView out;
    private ScrollView scroll;
    private android.net.Uri reportUri;                 // the saved file: shared as an attachment, so nothing is cut off
    private Button start, share;
    private final StringBuilder shown = new StringBuilder();
    private String report;
    private String reportName;
    private UsbManager usb;
    private boolean running;
    private Button link;

    private void showLink() { link.setText(CableLink.enabled(this) ? "Cable gauges and codes: ON (tap to turn off)" : "Use the cable for gauges and codes"); }

    private void toggleLink() {
        boolean on = !CableLink.enabled(this);
        LinkService s = LinkService.current();
        if (s != null) s.setCableLink(on); else CableLink.setEnabled(this, on);
        showLink();
        show(on ? "Cable link on: the cluster and transmission values feed the gauges tagged Durametric, and Codes reads each module through the cable. Plug the cable in and take the dongle off the car's plug." : "Cable link off.");
    }
    private BroadcastReceiver permReceiver;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        usb = (UsbManager) getSystemService(Context.USB_SERVICE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(16, 18, 22));
        int pad = (int) (14 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        TextView head = new TextView(this);
        head.setText("USB cable test (reads only)");
        head.setTextColor(Color.WHITE);
        head.setTextSize(20);
        root.addView(head);
        TextView how = new TextView(this);
        how.setText("Take the dongle off the car's diagnostic plug. Plug the Durametric cable into this unit's USB port and into the car, key on. Tap Start; Allow the USB question. One tap does it all, about a minute or two, and only reads: the cable's identity, then the engine computer, instrument cluster and Tiptronic (their identity and every value group that answers). One report is saved.");
        how.setTextColor(Color.LTGRAY);
        how.setTextSize(14);
        root.addView(how);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        start = new Button(this);
        start.setText("Start");
        start.setOnClickListener(v -> begin());
        share = new Button(this);
        share.setText("Share / save a copy");
        share.setEnabled(false);
        share.setOnClickListener(v -> SaveCopy.share(this, reportUri, report, reportName == null ? "cable-test.txt" : reportName, "Cable test"));
        link = new Button(this);
        link.setOnClickListener(v -> toggleLink());
        showLink();
        Button close = new Button(this);
        close.setText("Close");
        close.setOnClickListener(v -> finish());
        row.addView(start);
        row.addView(share);
        row.addView(link);
        row.addView(close);
        root.addView(row);
        scroll = new ScrollView(this);
        out = new TextView(this);
        out.setTextColor(Color.rgb(200, 230, 200));
        out.setTypeface(Typeface.MONOSPACE);
        out.setTextSize(13);
        scroll.addView(out);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        show("Ready. " + devicesLine());
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        SaveCopy.onResult(this, request, result, data);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (permReceiver != null) {
            try { unregisterReceiver(permReceiver); } catch (RuntimeException ignored) { }
        }
    }

    private void show(String line) {
        shown.append(line).append('\n');
        out.setText(shown.toString());
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private String devicesLine() {
        if (usb == null) return "This device has no USB host support.";
        StringBuilder sb = new StringBuilder("USB devices seen: ");
        if (usb.getDeviceList().isEmpty()) sb.append("none");
        for (UsbDevice d : usb.getDeviceList().values())
            sb.append(String.format(Locale.US, "%04x:%04x ", d.getVendorId(), d.getProductId()));
        return sb.toString();
    }

    private UsbDevice find() {
        if (usb == null) return null;
        for (UsbDevice d : usb.getDeviceList().values())
            if (d.getVendorId() == VID && d.getProductId() == PID) return d;
        return null;
    }

    private void begin() {
        if (running) return;
        UsbDevice d = find();
        if (d == null) {
            show("The cable is not showing as a USB device (0483:5740). " + devicesLine()
                    + "\nIf nothing is listed, this unit's USB port may not support devices (it may only be for storage). Nothing was sent.");
            saveReport("STOPPED: no cable device. " + devicesLine(), "no USB device 0483:5740");
            return;
        }
        if (usb.hasPermission(d)) { run(d); return; }
        permReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                try { unregisterReceiver(this); } catch (RuntimeException ignored) { }
                permReceiver = null;
                UsbDevice dev = find();
                if (dev != null && usb.hasPermission(dev)) run(dev);
                else show("USB permission was refused. Nothing was sent.");
            }
        };
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, new Intent(ACTION_PERM).setPackage(getPackageName()), flags);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(permReceiver, new IntentFilter(ACTION_PERM), Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(permReceiver, new IntentFilter(ACTION_PERM));
        show("Asking for USB permission...");
        usb.requestPermission(d, pi);
    }

    private void run(UsbDevice d) {
        LinkService ls = LinkService.current();
        final CableLink held = ls == null ? null : ls.cableLink();
        if (ls != null) ls.holdDongle(true);                 // the test has the car's plug to itself: no dongle, no cable link
        if (held != null) held.pause();
        running = true;
        start.setEnabled(false);
        new Thread(() -> {
            String info = String.format(Locale.US, "device %04x:%04x, %s, Android %s (API %d)", d.getVendorId(), d.getProductId(),
                    d.getProductName() == null ? "" : d.getProductName(), Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
                    + "; cable gauges and codes were " + (held == null ? "OFF" : "ON (paused for this test)");
            UsbDeviceConnection conn = usb.openDevice(d);
            if (conn == null) {
                post("Could not open the cable (Android refused).");
                finishRun(null, info + "; open refused");
                return;
            }
            try {
                UsbInterface ctl = null, data = null;
                UsbEndpoint in = null, outEp = null;
                for (int i = 0; i < d.getInterfaceCount(); i++) {
                    UsbInterface f = d.getInterface(i);
                    if (f.getInterfaceClass() == UsbConstants.USB_CLASS_COMM) ctl = f;
                    for (int e = 0; e < f.getEndpointCount(); e++) {
                        UsbEndpoint ep = f.getEndpoint(e);
                        if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                        data = f;
                        if (ep.getDirection() == UsbConstants.USB_DIR_IN) in = ep; else outEp = ep;
                    }
                }
                if (data == null || in == null || outEp == null) {
                    post("The cable has no bulk endpoints (" + d.getInterfaceCount() + " interfaces). Stopped.");
                    finishRun(null, info + "; no bulk endpoints");
                    return;
                }
                if (ctl != null) conn.claimInterface(ctl, true);
                conn.claimInterface(data, true);
                int ci = ctl == null ? 0 : ctl.getId();
                // the same line setup the captures show: 921600 baud 8N1, then the control lines (2, then 0)
                byte[] coding = {0x00, 0x10, 0x0e, 0x00, 0x00, 0x00, 0x08};
                int a = conn.controlTransfer(0x21, 0x20, 0, ci, coding, coding.length, 500);
                int b = conn.controlTransfer(0x21, 0x22, 2, ci, null, 0, 500);
                int c = conn.controlTransfer(0x21, 0x20, 0, ci, coding, coding.length, 500);
                int e = conn.controlTransfer(0x21, 0x22, 0, ci, null, 0, 500);
                post("Line setup results (bytes or -1): " + a + " " + b + " " + c + " " + e);
                final UsbEndpoint rin = in, rout = outEp;
                final UsbDeviceConnection cn = conn;
                drain(cn, rin);
                CableTest.Io io = new CableTest.Io() {
                    private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    @Override public void write(byte[] f) throws IOException {
                        int n = cn.bulkTransfer(rout, f, f.length, 1000);
                        if (n != f.length) throw new IOException("write failed (" + n + ")");
                    }
                    @Override public byte[] readFrame(int timeoutMs) throws IOException {
                        long end = System.currentTimeMillis() + timeoutMs;
                        byte[] tmp = new byte[256];
                        while (true) {
                            byte[] have = buf.toByteArray();
                            if (have.length > 0 && have.length >= (have[0] & 0xff) + 1) {
                                int len = (have[0] & 0xff) + 1;
                                byte[] frame = java.util.Arrays.copyOf(have, len);
                                buf.reset();
                                buf.write(have, len, have.length - len);
                                return frame;
                            }
                            long left = end - System.currentTimeMillis();
                            if (left <= 0) return null;
                            int n = cn.bulkTransfer(rin, tmp, tmp.length, (int) Math.min(left, 200));
                            if (n > 0) buf.write(tmp, 0, n);
                        }
                    }
                };
                CableTest t = new CableTest(io, this::post);
                t.run();
                finishRun(t, info);
            } catch (RuntimeException ex) {
                post("Error: " + ex);
                finishRun(null, info + "; error " + ex);
            } finally {
                conn.close();
            }
        }, "cable-test").start();
    }

    private static void drain(UsbDeviceConnection c, UsbEndpoint in) {
        byte[] tmp = new byte[256];
        for (int i = 0; i < 8; i++) if (c.bulkTransfer(in, tmp, tmp.length, 50) <= 0) break;
    }

    private void post(String line) { main.post(() -> show(line)); }

    private void finishRun(CableTest t, String info) {
        String rep = t != null ? t.report(info) : "# Durametric cable test (read only)\n# " + info + "\n# result: STOPPED before any message was sent\n";
        saveReport(rep, info);
        main.post(() -> { running = false; start.setEnabled(true); });
        LinkService ls = LinkService.current();
        if (ls != null) ls.holdDongle(false);
        if (ls != null && ls.cableLink() != null) ls.cableLink().resume();
    }

    private void saveReport(String rep, String info) {
        reportName = LogNames.named(Catalog.vehicle(), "cable-test-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt");
        report = rep;
        android.net.Uri u = DriveLogStore.saveText(this, reportName, rep);
        reportUri = u;
        main.post(() -> {
            show(u != null ? "Report saved: " + DriveLogStore.whereText(this) + "/" + reportName : "Could not save the report; tap Share to send it.");
            share.setEnabled(true);
        });
    }
}
