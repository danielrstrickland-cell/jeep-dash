package com.strickland.jeepdash.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The bundled "Corbett (FWC map)" GeoJSON (traced from FWC's map): its routes, campsites and zones, all inside the Corbett area; the style layers. */
public class CorbettMapTest {
    // the Corbett preset box widened to the Martin/Palm Beach county line the FWC map runs up to (26.958) and south to the tip of the L-8 Canal Road
    // triangle (the map puts it near 26.767; the preset's own south edge, 26.78, cuts it off)
    private static final double S = 26.76, N = 26.96, W = -80.53, E = -80.27;

    private static String asset() throws IOException {
        for (String base : new String[]{"app/src/main/assets/", "../app/src/main/assets/"}) {
            File f = new File(base + CorbettMap.ASSET);
            if (f.isFile()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        throw new IOException("corbett_fwc.geojson not found from " + new File(".").getAbsolutePath());
    }

    /** Each feature's raw text: the file is one line per FeatureCollection, features are {"type":"Feature",...} objects split on that marker. */
    private static List<String> features(String json) {
        List<String> out = new ArrayList<>();
        int i = json.indexOf("{\"type\":\"Feature\"");
        while (i >= 0) {
            int j = json.indexOf("{\"type\":\"Feature\"", i + 10);
            out.add(json.substring(i, j < 0 ? json.length() : j));
            i = j;
        }
        return out;
    }

    private static String prop(String feature, String key) {
        Matcher m = Pattern.compile("\"" + key + "\":\"([^\"]*)\"").matcher(feature);
        return m.find() ? m.group(1) : null;
    }

    private static boolean inside(String feature) {
        Matcher m = Pattern.compile("\\[(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)\\]").matcher(feature);
        boolean any = false;
        while (m.find()) {
            double lon = Double.parseDouble(m.group(1)), lat = Double.parseDouble(m.group(2));
            if (lon < W || lon > E || lat < S || lat > N) return false;
            any = true;
        }
        return any;
    }

    public static void routesOneToSixteenAreThere() throws IOException {
        Set<String> routes = new HashSet<>();
        for (String f : features(asset())) if ("route".equals(prop(f, "t"))) routes.add(prop(f, "n"));
        for (int n = 1; n <= 16; n++) T.ok(routes.contains(String.valueOf(n)), "route " + n);
        T.ok(routes.size() >= 16, "at least 16 distinct routes: " + routes);
    }

    public static void campsitesAreLettersAToPAndInsideCorbett() throws IOException {
        Set<String> camps = new HashSet<>();
        for (String f : features(asset())) {
            if ("camp".equals(prop(f, "t"))) {
                camps.add(prop(f, "n"));
                T.ok(inside(f), "campsite " + prop(f, "n") + " inside the Corbett box");
            }
        }
        // FWC's map shows 15 of the 16 letters: there is no campsite M on it
        for (char c = 'A'; c <= 'P'; c++) if (c != 'M') T.ok(camps.contains(String.valueOf(c)), "campsite " + c);
        T.eq(15, camps.size(), "campsites on the map");
    }

    public static void routesAndZonesAreInsideTheCorbettBox() throws IOException {
        int routes = 0, zones = 0;
        for (String f : features(asset())) {
            String t = prop(f, "t");
            if ("route".equals(t) || "road".equals(t) || "ft".equals(t)) { routes++; T.ok(inside(f), "inside the box: " + f.substring(0, Math.min(90, f.length()))); }
            if ("zone".equals(t) && !"dupuis".equals(prop(f, "z"))) zones++;
        }
        T.ok(routes >= 30, "routes traced: " + routes);
        T.ok(zones >= 6, "hunt zones traced: " + zones);
    }

    /** The legend's hatches: lines = rifles, stipple = centerfire, "/" = Roy R. Burnsed, "\\" = Bruce Bowman, yellow crosshatch = closed, grid = private. */
    public static void zoneKindsFollowTheLegendAndThePowerlineIsThere() throws IOException {
        Set<String> zones = new HashSet<>(), types = new HashSet<>();
        for (String f : features(asset())) {
            types.add(prop(f, "t"));
            if ("zone".equals(prop(f, "t"))) zones.add(prop(f, "z"));
        }
        for (String z : new String[]{"rifles", "centerfire", "burnsed", "bowman", "closed", "private", "dupuis"}) T.ok(zones.contains(z), "zone kind " + z);
        for (String t : new String[]{"power", "rail", "paved", "ft", "canal", "check", "entrance", "site"}) T.ok(types.contains(t), "type " + t);
    }

    public static void everyFeatureHasItsType() throws IOException {
        String json = asset();
        T.ok(json.contains("\"note\":\"Traced from the FWC") && json.contains("approximate"), "the file says it is approximate");
        for (String f : features(json)) {
            String t = prop(f, "t");
            T.ok(t != null, "type on " + f);
            if ("route".equals(t)) { String k = prop(f, "k"); T.ok("trail".equals(k) || "unimproved".equals(k) || "improved".equals(k), "route kind " + k); }
            if ("zone".equals(t)) T.ok(prop(f, "z") != null && prop(f, "name") != null, "zone has a kind and a name");
        }
    }

    public static void styleCarriesTheOverlayAndItsToggle() {
        String on = MapStyle.build(MapStyle.Theme.DARK, true);
        T.ok(on.contains("\"" + MapStyle.SRC_CORBETT + "\":{\"type\":\"geojson\""), "source");
        for (String id : new String[]{"cb-zone-fill", "cb-trail", "cb-road-imp", "cb-road-unimp", "cb-route-label", "cb-camp", "cb-camp-letter", "cb-power"}) T.ok(on.contains("\"id\":\"" + id + "\""), id);
        String off = MapStyle.build(MapStyle.Theme.DARK, true, true, true, true, true, true, true, true, 20, false);
        int i = off.indexOf("\"id\":\"cb-trail\""), j = off.indexOf('}', off.indexOf("\"layout\"", i));
        T.ok(off.substring(i, j).contains("\"visibility\":\"none\""), "starts hidden when switched off");
        T.ok(on.substring(on.indexOf("\"id\":\"cb-trail\""), on.indexOf("\"id\":\"cb-route-label\"")).contains("\"line-dasharray\""), "trails are dashed");
    }

    public static void tapTextNamesTheFeatureAndSaysApproximate() {
        String r = CorbettMap.describe(k -> k.equals("t") ? "route" : k.equals("n") ? "9" : k.equals("k") ? "trail" : null);
        T.ok(r.startsWith("Route 9 (trail)") && r.contains("approximate"), r);
        T.ok(CorbettMap.describe(k -> k.equals("t") ? "camp" : k.equals("n") ? "F" : null).startsWith("Campsite F"), "campsite");
        T.ok(CorbettMap.describe(k -> k.equals("t") ? "zone" : k.equals("name") ? "No hunting with rifles" : null).startsWith("No hunting with rifles"), "zone");
    }
}
