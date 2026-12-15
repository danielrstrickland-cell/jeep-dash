package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/**
 * "Offline ready": which one-time downloads are on the tablet, which are partly there, which are still needed, and the order
 * "Download everything for offline" runs them in. The Android side fills the items from what is really on disk.
 */
public final class OfflineStatus {
    private OfflineStatus() { }

    /** MANUAL: the owner chooses what to download (map areas), so "download everything" cannot do it. */
    public enum State { DONE, PARTIAL, MISSING, UNAVAILABLE, MANUAL }

    public static final String MANUAL = "manual", DIAGRAMS = "diagrams", MILKDROP = "milkdrop", MAP = "map";

    public static final class Item {
        public final String key, name, detail;
        public final State state;
        public Item(String key, String name, State state, String detail) { this.key = key; this.name = name; this.state = state; this.detail = detail; }
    }

    /** Manual text: DONE once the crawl finished (or covers its plan), PARTIAL when some pages are saved. */
    public static Item manual(int pages, boolean finished) {
        if (pages <= 0) return new Item(MANUAL, "Manual text", State.MISSING, "not downloaded");
        return new Item(MANUAL, "Manual text", finished ? State.DONE : State.PARTIAL, String.format(java.util.Locale.US, "%,d pages", pages));
    }

    /** Manual diagrams: how many of the ones the saved pages point at are on disk. */
    public static Item diagrams(int have, int total) {
        if (total <= 0 && have <= 0) return new Item(DIAGRAMS, "Manual diagrams", State.MISSING, "not downloaded");
        boolean all = total > 0 && have >= total;
        return new Item(DIAGRAMS, "Manual diagrams", all ? State.DONE : have > 0 ? State.PARTIAL : State.MISSING,
                String.format(java.util.Locale.US, "%,d of %,d", have, Math.max(have, total)));
    }

    public static Item milkdrop(boolean installed) {
        return new Item(MILKDROP, "Visualizer preset pack", installed ? State.DONE : State.MISSING, installed ? "installed" : "50 starter presets only");
    }

    /**
     * The map: areas are picked by the owner in the Jeep Center's Map tab (Download area), so without a bulk-download API
     * ({@code api}) it is MANUAL and only reminded of; with one it is DONE or MISSING like the others. Not on this car: UNAVAILABLE.
     */
    public static Item map(boolean onThisCar, boolean api, boolean downloaded) {
        if (!onThisCar) return new Item(MAP, "Offline map", State.UNAVAILABLE, "no map on this car");
        if (!api) return new Item(MAP, "Offline map", State.MANUAL, "pick areas in the Map tab (Download area)");
        return new Item(MAP, "Offline map", downloaded ? State.DONE : State.MISSING, downloaded ? "downloaded" : "not downloaded");
    }

    /** True when nothing that can be downloaded is still missing or partial. */
    public static boolean ready(List<Item> items) { return needed(items).isEmpty(); }

    /** The keys still to download, in run order (manual text, diagrams, visualizer pack, map). Unavailable items are skipped. */
    public static List<String> needed(List<Item> items) {
        List<String> out = new ArrayList<>();
        for (Item i : items) if (i.state == State.MISSING || i.state == State.PARTIAL) out.add(i.key);
        return out;
    }

    /** One status line: "Offline ready: Manual text (6,193 pages), ..." or "Not offline yet. Still needed: ...". */
    public static String line(List<Item> items) {
        StringBuilder have = new StringBuilder(), need = new StringBuilder();
        for (Item i : items) {
            if (i.state == State.UNAVAILABLE || i.state == State.MANUAL) continue;
            StringBuilder b = i.state == State.DONE ? have : need;
            if (b.length() > 0) b.append(", ");
            b.append(i.name);
            if (i.state != State.MISSING) b.append(" (").append(i.detail).append(')');
        }
        String manual = "";
        for (Item i : items) if (i.state == State.MANUAL) manual += " " + i.name + ": " + i.detail + ".";
        if (need.length() == 0) return (have.length() == 0 ? "Nothing to download." : "Offline ready: " + have + ".") + manual;
        return (have.length() == 0 ? "" : "Downloaded: " + have + ". ") + "Still needed: " + need + "." + manual;
    }

    /** The next step after {@code doneKey} (null starts from the top) among the keys still needed; null when finished. */
    public static String next(List<String> needed, String doneKey) {
        if (needed.isEmpty()) return null;
        if (doneKey == null) return needed.get(0);
        int i = needed.indexOf(doneKey);
        return i + 1 < needed.size() ? needed.get(i + 1) : null;
    }
}
