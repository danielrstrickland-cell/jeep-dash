package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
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

    /** The Jeep has all ten (Lab is for decoding, reads only; Map is the offline map, Jeep only); the Cayenne and the Silverado have the ones that read their own values and logs. */
    public static List<Tab> forVehicle(Vehicle v) {
        List<Tab> t = new ArrayList<>();
        if (v == Vehicle.JEEP) {
            Collections.addAll(t, Tab.values());
        } else {
            t.add(Tab.LIVE); t.add(Tab.SYSTEM); t.add(Tab.CODES); t.add(Tab.LOGS);
        }
        return t;
    }
}
