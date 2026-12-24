package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Talks to one module at a time over the Durametric cable, read only: connect, identity, group reads, stored fault codes, close. Every
 * frame goes through the CableTest allowlist before it is written (anything else throws and is never sent), and the cable's
 * 01 41 block query and 06 06 setup are never sent. The caller (CableLink) owns the schedule.
 */
public final class CableSession {
    private final CableTest.Io io;
    private boolean open;
    private String module;

    public CableSession(CableTest.Io io) { this.io = io; }

    private static byte[] hex(String s) {
        String[] p = s.split(" ");
        byte[] b = new byte[p.length];
        for (int i = 0; i < p.length; i++) b[i] = (byte) Integer.parseInt(p[i], 16);
        return b;
    }

    private byte[] ask(String frame, int timeoutMs) throws IOException {
        byte[] f = hex(frame);
        if (!CableTest.allowed(f)) throw new IllegalStateException("not on the allowed list: " + frame);
        return CableTest.exchange(io, f, timeoutMs, null);
    }

    /** The cable's own five identity queries; false when it does not answer (the stop rule: nothing else is tried). */
    public boolean identity() throws IOException {
        for (String q : CableTest.CABLE_IDENTITY) if (ask(q, 1500) == null) return false;
        return true;
    }

    /** Connects to a module from CableTest.MODULES by name; false when it does not answer. */
    public boolean connect(String moduleName) throws IOException {
        close();
        for (String[] m : CableTest.MODULES) {
            if (!m[0].equals(moduleName)) continue;
            byte[] r = ask(m[1], 6000);
            if (r == null || r.length < 3 || (r[1] & 0xff) != 0x81) {            // one more try after a pause, clean slate first
                ask(CableTest.STOP, 800);
                ask("02 32 00", 500);
                pause(CableTest.RETRY_GAP_MS);
                r = ask(m[1], 6000);
                if (r == null || r.length < 3 || (r[1] & 0xff) != 0x81) return false;
                retries++;
            }
            open = true;
            module = moduleName;
            return true;
        }
        throw new IllegalArgumentException("no connect message for " + moduleName);
    }

    /** The module's whole answer to a group read: a 61 answer, a refusal (7f), or null when silent. */
    public byte[] rawGroup(int g, int timeoutMs) throws IOException {
        return ask(String.format(Locale.US, "03 82 21 %02x", g), timeoutMs);
    }

    /** Tester present: true when the module answers. */
    public boolean testerPresent() throws IOException {
        byte[] r = ask(CableTest.TESTER_PRESENT, 800);
        return r != null && r.length >= 3 && (r[2] & 0xff) == 0x7e;
    }

    /** The module's answer to a group read (null when silent or refused). */
    public byte[] group(int g) throws IOException {
        byte[] r = ask(String.format(Locale.US, "03 82 21 %02x", g), 2000);
        return r != null && r.length > 3 && (r[1] & 0xff) == 0x82 && (r[2] & 0xff) == 0x61 ? r : null;
    }

    /** The module's identity record as text (part number and name), or null. */
    public String identityText() throws IOException {
        for (String[] m : CableTest.MODULES) {
            if (!m[0].equals(module)) continue;
            byte[] r = ask(m[2], 3000);
            if (r == null) return null;
            StringBuilder sb = new StringBuilder();
            for (int i = 4; i < r.length; i++) { int c = r[i] & 0xff; sb.append(c >= 32 && c < 127 ? (char) c : ' '); }
            return sb.toString().trim().replaceAll(" +", " ");
        }
        return null;
    }

    /** Stored fault codes (null when the module does not answer). */
    public List<DurametricCodes.Code> codes(String codeModule) throws IOException {
        byte[] r = ask(CableTest.DTC_READ, 3000);
        if (r == null || r.length < 5 || (r[1] & 0xff) != 0x82 || (r[2] & 0xff) != 0x58) return null;
        List<DurametricCodes.Code> out = new ArrayList<>();
        int count = r[3] & 0xff, inline = Math.max(0, (r.length - 4) / 3);
        for (int i = 0; i < inline && out.size() < count; i++)
            out.add(DurametricCodes.make(codeModule, r[4 + i * 3], r[5 + i * 3], r[6 + i * 3]));
        while (out.size() < count && out.size() < 40) {
            byte[] n = ask(CableTest.DTC_NEXT, 2000);
            if (n == null || n.length < 6 || (n[2] & 0xff) != 0x58) break;
            out.add(DurametricCodes.make(codeModule, n[3], n[4], n[5]));
        }
        return out;
    }

    /** Ends the session politely (the car times out by itself if this is skipped). */
    public void close() throws IOException {
        if (!open) return;
        open = false;
        ask(CableTest.STOP, 2000);
        ask("02 32 00", 500);                       // the cable's status query Durametric sends after every close
        pause(CableTest.GAP_MS);
    }

    /** How many connects needed their second try (for the log). */
    public int retries() { return retries; }

    private int retries;

    private static void pause(int ms) {
        if (ms <= 0) return;
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
