package com.strickland.jeepdash.core;

/**
 * The vehicles the dash is set up for. Chosen once in SETUP; the id is what is saved. Each vehicle keeps its own
 * saved looks, gearing, speed correction, fuel figures and normal readings under {@link #suffix()}.
 */
public enum Vehicle {
    JEEP("jeep", "", "Jeep Dash", "Jeep Grand Cherokee"),
    PORSCHE("porsche", "_p", "Cayenne Dash", "Porsche Cayenne"),
    SILVERADO("silverado", "_s", "Silverado Dash", "Chevy Silverado");

    public final String id, suffix, title, menuName;

    Vehicle(String id, String suffix, String title, String menuName) {
        this.id = id;
        this.suffix = suffix;
        this.title = title;
        this.menuName = menuName;
    }

    /** The vehicle for a saved id; the Jeep for null or anything unknown. */
    public static Vehicle of(String id) {
        for (Vehicle v : values()) if (v.id.equals(id)) return v;
        return JEEP;
    }

    /** A preference key for this vehicle: the Jeep's own key as it always was, the others with their suffix. */
    public String key(String base) { return base + suffix; }

    /**
     * The key a look's layout is saved under. The Jeep's is as it always was; the Silverado's own looks (Grid, List)
     * are already its own, and its XP and 80s looks get the suffix so they do not share the Jeep's layouts.
     */
    public String layoutKey(String look) {
        return this == SILVERADO && !look.startsWith("s_") ? "layout_" + look + suffix : "layout_" + look;
    }

    /** Plain words for the "switch vehicle" question. */
    public String switchQuestion() {
        return "Switch to the " + menuName + "?";
    }
}
