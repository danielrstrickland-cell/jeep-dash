package com.strickland.jeepdash;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import com.strickland.jeepdash.core.CableTest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** The Durametric cable (USB serial 0483:5740) opened for the app: line setup as the captures show, then framed reads and writes. */
final class CableUsb implements CableTest.Io {
    static final int VID = 0x0483, PID = 0x5740;

    private final UsbDeviceConnection conn;
    private final UsbEndpoint in, out;
    private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
    final String setupResults;

    private CableUsb(UsbDeviceConnection conn, UsbEndpoint in, UsbEndpoint out, String setup) {
        this.conn = conn; this.in = in; this.out = out; this.setupResults = setup;
    }

    static UsbDevice find(UsbManager usb) {
        if (usb == null) return null;
        for (UsbDevice d : usb.getDeviceList().values()) if (d.getVendorId() == VID && d.getProductId() == PID) return d;
        return null;
    }

    /** Opens the cable (permission already granted); null with a reason in why[0] when it cannot be used. */
    static CableUsb open(UsbManager usb, UsbDevice d, String[] why) {
        UsbDeviceConnection c = usb.openDevice(d);
        if (c == null) { why[0] = "Android refused to open the cable"; return null; }
        UsbInterface ctl = null, data = null;
        UsbEndpoint in = null, out = null;
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            if (f.getInterfaceClass() == UsbConstants.USB_CLASS_COMM) ctl = f;
            for (int e = 0; e < f.getEndpointCount(); e++) {
                UsbEndpoint ep = f.getEndpoint(e);
                if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                data = f;
                if (ep.getDirection() == UsbConstants.USB_DIR_IN) in = ep; else out = ep;
            }
        }
        if (data == null || in == null || out == null) { c.close(); why[0] = "the cable has no bulk endpoints"; return null; }
        if (ctl != null) c.claimInterface(ctl, true);
        c.claimInterface(data, true);
        int ci = ctl == null ? 0 : ctl.getId();
        byte[] coding = {0x00, 0x10, 0x0e, 0x00, 0x00, 0x00, 0x08};          // 921600 baud 8N1, as the captures show
        int a = c.controlTransfer(0x21, 0x20, 0, ci, coding, coding.length, 500);
        int b = c.controlTransfer(0x21, 0x22, 2, ci, null, 0, 500);
        int e2 = c.controlTransfer(0x21, 0x20, 0, ci, coding, coding.length, 500);
        int f2 = c.controlTransfer(0x21, 0x22, 0, ci, null, 0, 500);
        CableUsb u = new CableUsb(c, in, out, a + " " + b + " " + e2 + " " + f2);
        u.drain();
        return u;
    }

    private void drain() {
        byte[] tmp = new byte[256];
        for (int i = 0; i < 8; i++) if (conn.bulkTransfer(in, tmp, tmp.length, 50) <= 0) break;
    }

    @Override public void write(byte[] f) throws IOException {
        int n = conn.bulkTransfer(out, f, f.length, 1000);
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
            int n = conn.bulkTransfer(in, tmp, tmp.length, (int) Math.min(left, 200));
            if (n > 0) buf.write(tmp, 0, n);
        }
    }

    void close() { try { conn.close(); } catch (RuntimeException ignored) { } }
}
