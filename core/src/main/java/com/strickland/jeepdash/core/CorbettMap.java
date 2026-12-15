package com.strickland.jeepdash.core;

import java.util.function.Function;

/**
 * The "Corbett (FWC map)" overlay, with no Android: the roads, trails, campsites, check stations, entrances and hunting zones of J.W. Corbett WMA that
 * FWC's printed map shows and the base map does not. FWC publishes no GIS data for them (its Open_Data and WMA_Amenities services carry only area
 * boundaries and entrances), so tools/corbett_trace.py traced them from the map image into assets/map/corbett_fwc.geojson. That is approximate, about
 * 150 to 300 metres, so every tap text says so. Feature properties: t = route / road / paved / rail / power / ft / canal / camp / check / entrance / site / zone,
 * n = route number or campsite letter, k = trail / unimproved / improved, z = zone kind (rifles, centerfire, burnsed, bowman, closed, private, dupuis), name.
 */
public final class CorbettMap {
    private CorbettMap() { }

    public static final String ASSET = "map/corbett_fwc.geojson";
    public static final String TITLE = "Corbett (FWC map)";
    public static final String NOTE = "Traced from the FWC J.W. Corbett WMA map, approximate (about 150 to 300 m). Check FWC's current map and regulations before you go.";
    public static final String ATTRIBUTION = "Corbett map: traced from the FWC map, approximate";
    /** The layers a tap looks at, most specific first. */
    public static final String[] TAP_LAYERS = {"cb-camp", "cb-pt", "cb-trail", "cb-road-unimp", "cb-road-imp", "cb-ft", "cb-paved", "cb-rail", "cb-power", "cb-canal"};
    public static final String[] TAP_KEYS = {"t", "n", "k", "z", "name"};

    /** The tap text of one feature from its properties (get returns null for a missing one). */
    public static String describe(Function<String, String> get) {
        String t = nz(get.apply("t")), n = nz(get.apply("n")), k = nz(get.apply("k")), name = nz(get.apply("name"));
        String body;
        switch (t) {
            case "camp": body = "Campsite " + n; break;
            case "check": body = name.isEmpty() ? "Check station" : name; break;
            case "entrance": body = name.isEmpty() ? "Designated entrance" : name; break;
            case "site": body = name.isEmpty() ? "Site" : name; break;
            case "zone": body = name.isEmpty() ? "Hunting zone" : name; break;
            case "ft": body = "Florida Trail"; break;
            case "canal": body = name.isEmpty() ? "Canal" : name; break;
            case "paved": body = (name.isEmpty() ? "Paved road" : name) + " (paved road)"; break;
            case "rail": body = name.isEmpty() ? "Railroad" : name; break;
            case "power": body = name.isEmpty() ? "Powerline" : name; break;
            case "road": body = (name.isEmpty() ? "Road" : name) + " (" + kindWord(k) + ")"; break;
            case "route": body = "Route " + n + " (" + kindWord(k) + ")" + (name.isEmpty() ? "" : ", " + name); break;
            default: body = name.isEmpty() ? "Corbett map feature" : name;
        }
        return body + "\n\n" + NOTE;
    }

    static String kindWord(String k) {
        switch (k) {
            case "improved": return "improved road";
            case "unimproved": return "unimproved road";
            default: return "trail";
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
