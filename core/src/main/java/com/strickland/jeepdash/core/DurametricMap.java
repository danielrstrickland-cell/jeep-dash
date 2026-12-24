package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the Durametric cable's reads mean, for the values whose name and scale matched both Dan's photos of Durametric's screen and the
 * Dec 24 capture (cluster and Tiptronic). Anything not matched both ways stays out of the gauges. Ids start with "dm_": they are fed by
 * the cable only, never by the dongle, so a gauge with one shows a dash when the cable is not connected.
 */
public final class DurametricMap {
    private DurametricMap() { }

    public static final String CLUSTER = "Instrument cluster", TIPTRONIC = "Tiptronic";
    private static final double PSI_PER_BAR = 14.5038, MI_PER_KM = 0.621371;

    /** One gauge value: where it is in the module's answer and how to turn it into the app's unit. */
    public static final class Spec {
        public final String id, name, unit, module;
        public final int group, slot, kind;
        public final double min, max;
        final Conv conv;
        Spec(String id, String name, String unit, double min, double max, String module, int group, int slot, int kind, Conv conv) {
            this.id = id; this.name = name; this.unit = unit; this.min = min; this.max = max;
            this.module = module; this.group = group; this.slot = slot; this.kind = kind; this.conv = conv;
        }
    }

    interface Conv { double apply(int a, int b); }

    private static final List<Spec> SPECS = new ArrayList<>();

    private static void spec(String id, String name, String unit, double min, double max, String module, int group, int slot, int kind, Conv c) {
        SPECS.add(new Spec(id, name, unit, min, max, module, group, slot, kind, c));
    }

    private static double f(double c) { return c * 9 / 5 + 32; }

    static {
        // the cluster (955-KOMBI); VAG-style kinds as in KwpBlocks plus 36 (odometer) and 0x53 (boost count)
        spec("dm_cl_coolant", "Coolant (Durametric, cluster)", "°F", 100, 260, CLUSTER, 0x03, 0, 5, (a, b) -> f(a * (b - 100) * 0.1));
        spec("dm_cl_oil_temp", "Oil temp (Durametric, cluster)", "°F", 100, 300, CLUSTER, 0x03, 2, 5, (a, b) -> f(a * (b - 100) * 0.1));
        spec("dm_cl_odometer", "Odometer (Durametric, cluster)", "mi", 0, 300000, CLUSTER, 0x02, 0, 36, (a, b) -> (a * 2560 + b * 10) * MI_PER_KM);
        spec("dm_cl_batt_v", "Battery (Durametric, cluster)", "V", 10, 16, CLUSTER, 0x04, 0, 6, (a, b) -> a * b * 0.001);
        spec("dm_cl_boost", "Boost (Durametric, cluster)", "psi", 0, 20, CLUSTER, 0x33, 0, 0x53, (a, b) -> b * 0.045 * PSI_PER_BAR);
        // the Tiptronic (09D927750AA)
        spec("dm_tr_rpm", "Engine speed (Durametric, transmission)", "rpm", 0, 7000, TIPTRONIC, 0x01, 0, 1, (a, b) -> a * b * 0.2);
        spec("dm_tr_atf_temp", "ATF temp (Durametric, transmission)", "°F", 60, 300, TIPTRONIC, 0x06, 0, 26, (a, b) -> f(b - a));
        spec("dm_tr_lockup_a", "Converter lockup (Durametric, transmission)", "A", 0, 1.2, TIPTRONIC, 0x06, 1, 24, (a, b) -> a * b * 0.001);
        spec("dm_tr_atf_v", "ATF temp sensor (Durametric, transmission)", "V", 0, 5, TIPTRONIC, 0x0a, 1, 6, (a, b) -> a * b * 0.001);
        spec("dm_tr_torque_req", "Torque request (Durametric, transmission)", "%", 0, 100, TIPTRONIC, 0x0c, 3, 33, (a, b) -> a == 0 ? Double.NaN : 100.0 * b / a);
    }

    public static List<Spec> specs() { return SPECS; }

    /** The groups to poll in a module, in order. */
    public static int[] groups(String module) {
        List<Integer> g = new ArrayList<>();
        for (Spec s : SPECS) if (s.module.equals(module) && !g.contains(s.group)) g.add(s.group);
        int[] out = new int[g.size()];
        for (int i = 0; i < out.length; i++) out[i] = g.get(i);
        return out;
    }

    /** The values in one reply (a 61 answer to a group read) from the named module; empty when nothing matches. */
    public static Map<String, Double> decode(String module, int group, byte[] reply) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (reply == null || reply.length < 4 || (reply[1] & 0xff) != 0x82 || (reply[2] & 0xff) != 0x61 || (reply[3] & 0xff) != group) return out;
        for (Spec s : SPECS) {
            if (!s.module.equals(module) || s.group != group) continue;
            int at = 4 + s.slot * 3;
            if (at + 2 >= reply.length) continue;
            if ((reply[at] & 0xff) != s.kind) continue;           // a different unit than the capture showed: leave it out
            double v = s.conv.apply(reply[at + 1] & 0xff, reply[at + 2] & 0xff);
            if (!Double.isNaN(v)) out.put(s.id, v);
        }
        return out;
    }
}
