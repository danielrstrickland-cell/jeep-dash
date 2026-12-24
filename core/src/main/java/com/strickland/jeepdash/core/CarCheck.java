package com.strickland.jeepdash.core;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The whole-car check: the stored fault codes of every module that has a connect message in CableTest.MODULES, read over the
 * Durametric cable (read only, no clear), kept with the date and mileage, and compared with the check before. A module that does not
 * answer is "not read", never "no codes". A module added to CableTest.MODULES joins the check by itself.
 */
public final class CarCheck {
    private CarCheck() { }

    public static final class ModuleResult {
        public final String name, id;
        public final boolean read;
        public final List<DurametricCodes.Code> codes;
        ModuleResult(String name, String id, boolean read, List<DurametricCodes.Code> codes) {
            this.name = name; this.id = id == null ? "" : id; this.read = read; this.codes = codes;
        }
    }

    public static final class Check {
        public final long timeMs;
        public final double miles;                  // NaN when the odometer was not read
        public final List<ModuleResult> modules;
        public Check(long timeMs, double miles, List<ModuleResult> modules) { this.timeMs = timeMs; this.miles = miles; this.modules = modules; }
    }

    public interface Progress { void at(String text); }

    /** Reads every module in turn. The cable holds one session at a time, so each is connected, read and closed. */
    public static Check run(CableSession s, long nowMs, Progress progress) throws IOException {
        List<ModuleResult> out = new ArrayList<>();
        double miles = Double.NaN;
        for (String[] m : CableTest.MODULES) {
            if (progress != null) progress.at("Reading " + m[0] + "…");
            if (!s.connect(m[0])) { out.add(new ModuleResult(m[0], "", false, new ArrayList<>())); continue; }
            if (m[0].equals(CableTest.MODULES[1][0]) && Double.isNaN(miles)) {          // the cluster knows the mileage; groups first, as Durametric does
                Double odo = DurametricMap.decode(DurametricMap.CLUSTER, 2, s.rawGroup(2, 1500)).get("dm_cl_odometer");
                if (odo != null) miles = odo;
            }
            String id = s.identityText();
            List<DurametricCodes.Code> codes = s.codes(DurametricCodes.wordingKey(m[0]));
            out.add(codes == null ? new ModuleResult(m[0], id, false, new ArrayList<>()) : new ModuleResult(m[0], id, true, codes));
            s.close();
        }
        return new Check(nowMs, miles, out);
    }

    // ---- keeping a check ----

    private static String clean(String s) { return s.replace('|', '/').replace('\n', ' ').replace('\r', ' '); }

    public static String encode(Check c) {
        StringBuilder sb = new StringBuilder();
        sb.append("time=").append(c.timeMs).append('\n');
        sb.append("miles=").append(Double.isNaN(c.miles) ? "-" : String.format(Locale.US, "%.1f", c.miles)).append('\n');
        for (ModuleResult m : c.modules) {
            sb.append("module|").append(clean(m.name)).append('|').append(m.read ? 1 : 0).append('|').append(clean(m.id)).append('\n');
            for (DurametricCodes.Code k : m.codes) sb.append("code|").append(k.number).append('|').append(k.status).append('\n');
        }
        return sb.toString();
    }

    /** Null when the text is not a saved check. */
    public static Check decode(String text) {
        if (text == null) return null;
        long time = -1;
        double miles = Double.NaN;
        List<ModuleResult> mods = new ArrayList<>();
        String name = null, id = "";
        boolean read = false;
        List<DurametricCodes.Code> codes = null;
        for (String line : text.split("\n")) {
            try {
                if (line.startsWith("time=")) time = Long.parseLong(line.substring(5).trim());
                else if (line.startsWith("miles=")) { String v = line.substring(6).trim(); miles = v.equals("-") ? Double.NaN : Double.parseDouble(v); }
                else if (line.startsWith("module|")) {
                    if (name != null) mods.add(new ModuleResult(name, id, read, codes));
                    String[] p = line.split("\\|", -1);
                    name = p[1]; read = p[2].equals("1"); id = p.length > 3 ? p[3] : ""; codes = new ArrayList<>();
                } else if (line.startsWith("code|") && name != null) {
                    String[] p = line.split("\\|");
                    int n = Integer.parseInt(p[1]);
                    codes.add(DurametricCodes.make(DurametricCodes.wordingKey(name), n >> 8, n & 0xff, Integer.parseInt(p[2])));
                }
            } catch (RuntimeException e) {
                return null;
            }
        }
        if (name != null) mods.add(new ModuleResult(name, id, read, codes));
        return time < 0 ? null : new Check(time, miles, mods);
    }

    // ---- what changed ----

    private static ModuleResult find(Check c, String name) {
        if (c != null) for (ModuleResult m : c.modules) if (m.name.equals(name)) return m;
        return null;
    }

    private static Map<Integer, DurametricCodes.Code> byNumber(ModuleResult m) {
        Map<Integer, DurametricCodes.Code> out = new LinkedHashMap<>();
        for (DurametricCodes.Code k : m.codes) out.put(k.number, k);
        return out;
    }

    private static String when(long ms) { return new SimpleDateFormat("EEE d MMM yyyy, h:mm a", Locale.US).format(new Date(ms)); }

    /** The check as text, with what is new, gone or unchanged since {@code prev} (null for the first check). */
    public static String report(Check cur, Check prev) {
        int nNew = 0, nGone = 0, nSame = 0, nUnread = 0;
        StringBuilder body = new StringBuilder();
        for (ModuleResult m : cur.modules) {
            body.append(m.name).append('\n');
            if (!m.id.isEmpty()) body.append("  ").append(m.id).append('\n');
            ModuleResult old = find(prev, m.name);
            if (!m.read) {
                nUnread++;
                body.append("  NOT READ: the module did not answer, so there is no word on its codes\n");
                if (old != null && old.read) body.append("  last time it had ").append(old.codes.size()).append(old.codes.size() == 1 ? " code" : " codes").append('\n');
                body.append('\n');
                continue;
            }
            boolean compare = old != null && old.read;
            Map<Integer, DurametricCodes.Code> before = compare ? byNumber(old) : new LinkedHashMap<>();
            if (m.codes.isEmpty()) body.append("  no stored codes\n");
            for (DurametricCodes.Code k : m.codes) {
                String tag = !compare ? "" : before.containsKey(k.number) ? "same     " : "NEW      ";
                if (compare) { if (before.containsKey(k.number)) nSame++; else nNew++; }
                body.append("  ").append(tag).append(k).append('\n');
            }
            if (compare) {
                Map<Integer, DurametricCodes.Code> now = byNumber(m);
                for (DurametricCodes.Code k : old.codes) if (!now.containsKey(k.number)) { nGone++; body.append("  GONE     ").append(k).append('\n'); }
            }
            if (!compare && prev != null) body.append("  (not read last time: nothing to compare)\n");
            body.append('\n');
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Whole-car check, ").append(when(cur.timeMs)).append('\n');
        sb.append(Double.isNaN(cur.miles) ? "Mileage: not read" : String.format(Locale.US, "Mileage: %,.0f mi", cur.miles)).append('\n');
        if (prev == null) sb.append("First check: saved, nothing to compare with yet.\n");
        else sb.append("Compared with ").append(when(prev.timeMs))
                .append(Double.isNaN(prev.miles) ? "" : String.format(Locale.US, " (%,.0f mi)", prev.miles)).append(":\n")
                .append(nNew).append(" new, ").append(nGone).append(" gone, ").append(nSame).append(" unchanged\n");
        if (nUnread > 0) sb.append(nUnread).append(nUnread == 1 ? " module" : " modules").append(" not read\n");
        sb.append('\n').append(body).append("Read only: nothing was cleared or changed.\n");
        return sb.toString();
    }
}
