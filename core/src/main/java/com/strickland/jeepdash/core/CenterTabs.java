package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/** The Jeep Center's tabs, and which of them make sense for each vehicle. */
public final class CenterTabs {
    private CenterTabs() { }

    public enum Tab {
        LIVE("Live data"), SYSTEM("System"), CODES("Codes"), REPORTS("Reports"), TESTS("Tests & tools"), LAB("Lab"), LOGS("Logs"),
        MAINTENANCE("Maintenance"), MANUAL("Manual"), MAP("Map");
        public final String title;
        Tab(String title) { this.title = title; }
    }

    /**
     * The tabs the Jeep Center shows. Codes, Reports, Tests, Lab, Logs, Maintenance and Manual have their own screens now, so the
     * Center keeps Live data and System, and for the Jeep the Map tab until the map has a screen of its own. The enum keeps every
     * name (old deep links); which tiles a car gets is decided by {@link HomeTiles}, not by this list.
     */
    public static List<Tab> forVehicle(Vehicle v) {
        List<Tab> t = new ArrayList<>();
        t.add(Tab.LIVE); t.add(Tab.SYSTEM);
        if (v == Vehicle.JEEP) t.add(Tab.MAP);
        return t;
    }
}
