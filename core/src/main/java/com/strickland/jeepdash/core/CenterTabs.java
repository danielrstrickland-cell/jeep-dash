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
     * Center keeps Live data and System. The Map is its own screen (MapActivity, the Jeep's); the enum keeps every
     * name, MAP included (old deep links, which the Center forwards to the map screen); which tiles a car gets is decided by {@link HomeTiles}, not by this list.
     */
    public static List<Tab> forVehicle(Vehicle v) {
        List<Tab> t = new ArrayList<>();
        t.add(Tab.LIVE); t.add(Tab.SYSTEM);
        return t;
    }
}
