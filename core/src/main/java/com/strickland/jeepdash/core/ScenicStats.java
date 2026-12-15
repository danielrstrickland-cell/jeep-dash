package com.strickland.jeepdash.core;

import java.util.Map;
import java.util.TreeMap;

/**
 * What a routed drive is made of, counted from the tags BRouter reports for each stretch of road ("highway=residential
 * estimated_river_class=5 ...") and for each tagged junction node ("highway=traffic_signals"). Only what the route data really says:
 * a thing the tags do not carry (road names, for one) is not in here. Pure Java: the routing module fills it, {@link ScenicScore} reads it.
 */
public final class ScenicStats {
    public double totalM, riverM, forestM, townM, scenicM, noexitM, privateM, destinationM, unpavedM, movableM;
    /** Traffic signal nodes passed (highway=traffic_signals or crossing=traffic_signals), gates/barriers that close a road, dead-end nodes. */
    public int lights, gateNodes, noexitNodes, movableBridges;
    /** Metres by highway tag. */
    public final Map<String, Double> highwayM = new TreeMap<>();
    private boolean inMovable;

    /** One value out of "key=value key=value" tag text, or null. */
    public static String tag(String tags, String key) {
        if (tags == null) return null;
        int from = 0;
        while (from < tags.length()) {
            int sp = tags.indexOf(' ', from);
            if (sp < 0) sp = tags.length();
            int eq = tags.indexOf('=', from);
            if (eq > from && eq < sp && tags.regionMatches(from, key, 0, key.length()) && eq - from == key.length()) return tags.substring(eq + 1, sp);
            from = sp + 1;
        }
        return null;
    }

    private static boolean cls(String v) { return v != null && (v.equals("4") || v.equals("5") || v.equals("6")); }

    /** Adds one stretch of road of d metres with these way tags. unpaved is the caller's judgement of the surface (the routing module has it). */
    public void addSegment(String tags, double d, boolean unpaved) {
        totalM += d;
        String hw = tag(tags, "highway");
        if (hw != null) highwayM.merge(hw, d, Double::sum);
        boolean water = cls(tag(tags, "estimated_river_class")), trees = cls(tag(tags, "estimated_forest_class"));
        String town = tag(tags, "estimated_town_class");
        if (water) riverM += d;
        if (trees) forestM += d;
        if (water || trees) scenicM += d;
        if ("5".equals(town) || "6".equals(town)) townM += d;
        if ("yes".equals(tag(tags, "noexit"))) noexitM += d;
        String access = tag(tags, "access");
        if ("private".equals(access) || "no".equals(access) || "private".equals(tag(tags, "motor_vehicle")) || "no".equals(tag(tags, "motor_vehicle"))) privateM += d;
        if ("destination".equals(access) || "destination".equals(tag(tags, "motor_vehicle")) || "destination".equals(tag(tags, "motorcar"))
                || "destination".equals(tag(tags, "vehicle"))) destinationM += d;
        if (unpaved) unpavedM += d;
        boolean mov = "movable".equals(tag(tags, "bridge"));
        if (mov) {
            movableM += d;
            if (!inMovable) movableBridges++;
        }
        inMovable = mov;
    }

    /** Adds one tagged node the route passed. */
    public void addNode(String tags) {
        if (tags == null || tags.isEmpty()) return;
        if ("traffic_signals".equals(tag(tags, "highway")) || "traffic_signals".equals(tag(tags, "crossing"))) lights++;
        if ("yes".equals(tag(tags, "noexit"))) noexitNodes++;
        String b = tag(tags, "barrier");
        if (b != null && (b.equals("gate") || b.equals("lift_gate") || b.equals("swing_gate") || b.equals("sliding_gate") || b.equals("chain")
                || b.equals("bollard") || b.equals("block") || b.equals("checkpoint") || b.equals("toll_booth"))
                && !"yes".equals(tag(tags, "access")) && !"permissive".equals(tag(tags, "access"))) gateNodes++;
    }

    /** Joins the next leg of a route to this one. */
    public void merge(ScenicStats o) {
        totalM += o.totalM; riverM += o.riverM; forestM += o.forestM; townM += o.townM; scenicM += o.scenicM; noexitM += o.noexitM;
        privateM += o.privateM; destinationM += o.destinationM; unpavedM += o.unpavedM; movableM += o.movableM;
        lights += o.lights; gateNodes += o.gateNodes; noexitNodes += o.noexitNodes; movableBridges += o.movableBridges;
        for (Map.Entry<String, Double> e : o.highwayM.entrySet()) highwayM.merge(e.getKey(), e.getValue(), Double::sum);
        inMovable = false;
    }

    public double share(double m) { return totalM <= 0 ? 0 : Math.min(1, m / totalM); }
    public double waterShare() { return share(riverM); }
    public double forestShare() { return share(forestM); }
    public double scenicShare() { return share(scenicM); }
    public double townShare() { return share(townM); }

    /** Share of the road that is motorway or trunk. */
    public double fastRoadShare() {
        double m = 0;
        for (Map.Entry<String, Double> e : highwayM.entrySet()) if (e.getKey().startsWith("motorway") || e.getKey().startsWith("trunk")) m += e.getValue();
        return share(m);
    }

    public double lightsPerMile() { return totalM < 100 ? 0 : lights / (totalM / 1609.344); }
}
