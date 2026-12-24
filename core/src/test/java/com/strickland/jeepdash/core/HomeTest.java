package com.strickland.jeepdash.core;

import java.util.Arrays;
import java.util.List;

/** Home screen logic: tile list per car, saved order, resume rule, strip words, palettes. */
public class HomeTest {

    private static List<String> ids(List<HomeTiles.Tile> l) { return HomeTiles.ids(l); }

    public static void jeepGetsEveryMenuSectionOneToOne() {
        List<String> j = ids(HomeTiles.forVehicle(Vehicle.JEEP, false));
        for (String id : new String[]{"dash", "visualizer", "sound", "center", "codes", "tests", "reports", "maint", "manual", "lab", "logs", "tune", "settings"})
            T.ok(j.contains(id), "jeep has " + id);
        T.ok(j.contains("map"), "the Jeep has the Map tile (its own screen)");
        T.ok(!ids(HomeTiles.forVehicle(Vehicle.SILVERADO, false)).contains("map"), "no map tile where there is no map");
        T.ok(ids(HomeTiles.forVehicle(Vehicle.SILVERADO, true)).contains("map"), "a separate map screen adds the tile");
        T.eq(null, HomeTiles.centerTab("map"), "map tile has its own screen");
        T.ok(!ids(HomeTiles.forVehicle(Vehicle.PORSCHE, false)).contains("map"), "no map tile for the Cayenne");
        T.ok(!CenterTabs.forVehicle(Vehicle.JEEP).contains(CenterTabs.Tab.MAP), "the Center has no Map tab");
        T.eq("Jeep Center", HomeTiles.forVehicle(Vehicle.JEEP, false).get(j.indexOf("center")).title, "center title");
    }

    public static void silveradoHidesJeepOnlyTiles() {
        List<String> s = ids(HomeTiles.forVehicle(Vehicle.SILVERADO, false));
        T.ok(s.contains("dash") && s.contains("center") && s.contains("codes") && s.contains("logs") && s.contains("settings"), "truck basics");
        for (String id : new String[]{"sound", "tests", "reports", "maint", "manual", "lab", "tune"}) T.ok(!s.contains(id), "truck has no " + id);
        List<String> p = ids(HomeTiles.forVehicle(Vehicle.PORSCHE, false));
        T.ok(p.contains("sound") && p.contains("reports") && !p.contains("tests") && p.contains("maint") && p.contains("lab") && !p.contains("tune"), "cayenne set");
    }

    public static void savedOrderIsKeptAndNewTilesGoLast() {
        List<HomeTiles.Tile> d = HomeTiles.forVehicle(Vehicle.JEEP, false);
        List<HomeTiles.Tile> o = HomeTiles.ordered(d, "logs,bogus,dash,logs,maint");
        T.eq("logs", o.get(0).id, "first saved");
        T.eq("dash", o.get(1).id, "second saved");
        T.eq("maint", o.get(2).id, "third saved");
        T.eq(d.size(), o.size(), "nothing lost or doubled");
        T.eq(d.size(), HomeTiles.ordered(d, null).size(), "no saved order");
        T.eq("dash", HomeTiles.ordered(d, "").get(0).id, "empty keeps default");
    }

    public static void moveAndFormatRoundTrip() {
        List<HomeTiles.Tile> d = HomeTiles.forVehicle(Vehicle.JEEP, false);
        List<HomeTiles.Tile> m = HomeTiles.move(d, 0, 3);
        T.eq("dash", m.get(3).id, "moved");
        T.eq(d.size(), m.size(), "same count");
        List<HomeTiles.Tile> back = HomeTiles.ordered(d, HomeTiles.formatOrder(m));
        T.eq(ids(m), ids(back), "round trip");
        T.eq(ids(d), ids(HomeTiles.move(d, 99, 0)), "bad index changes nothing");
    }

    public static void hideAddBackAndDragApps() {
        List<HomeTiles.Tile> d = HomeTiles.forVehicle(Vehicle.JEEP, false);
        String h = HomeTiles.setHidden("", "lab", true);
        h = HomeTiles.setHidden(h, "logs", true);
        T.eq("lab,logs", h, "two hidden");
        T.eq(d.size() - 2, HomeTiles.visible(d, h).size(), "hidden apps left out");
        T.eq(Arrays.asList("lab", "logs"), ids(HomeTiles.hiddenOf(d, h)), "hidden list in order");
        T.eq("logs", HomeTiles.setHidden(h, "lab", false), "added back");
        T.eq(2, HomeTiles.parseOrder(HomeTiles.setHidden(h, "lab", true)).size(), "hiding twice keeps one");
        String order = HomeTiles.moveVisible(d, h, 0, 2);
        List<HomeTiles.Tile> o = HomeTiles.ordered(d, order);
        List<HomeTiles.Tile> v = HomeTiles.visible(o, h);
        T.eq("dash", v.get(2).id, "dragged among visible apps");
        T.eq(d.size(), o.size(), "nothing lost");
        T.eq("logs", o.get(o.size() - 1).id, "hidden go last, so an app added back lands at the end");
    }

    public static void tabsOpenedByTiles() {
        T.eq(CenterTabs.Tab.LIVE, HomeTiles.centerTab("center"), "center tile opens Live data");
        T.eq(null, HomeTiles.centerTab("codes"), "codes has its own screen");
        T.eq(null, HomeTiles.centerTab("logs"), "logs has its own screen");
        T.eq(null, HomeTiles.centerTab("lab"), "lab has its own screen");
        T.eq(null, HomeTiles.centerTab("dash"), "dash has its own screen");
    }

    public static void resumeWithinTenMinutes() {
        long now = 10_000_000L;
        T.eq("visualizer", HomeResume.target("visualizer", now - 9 * 60_000, now), "9 min ago resumes");
        T.eq(null, HomeResume.target("visualizer", now - 10 * 60_000, now), "10 min ago is Home");
        T.eq(null, HomeResume.target("visualizer", now - 60 * 60_000, now), "an hour ago is Home");
        T.eq(null, HomeResume.target("home", now - 1000, now), "left on Home is Home");
        T.eq(null, HomeResume.target(null, now - 1000, now), "nothing saved");
        T.eq(null, HomeResume.target("settings", now - 1000, now), "settings never resumes");
        T.eq(null, HomeResume.target("nonsense", now - 1000, now), "unknown id");
        T.eq(null, HomeResume.target("dash", now + 5000, now), "clock went backwards");
        T.eq(null, HomeResume.target("dash", 0, now), "never left");
    }

    public static void stripShowsOnlyWhatTheCarGives() {
        List<HomeStrip.Item> a = HomeStrip.values(0.0, 702.0, 196.0, 14.12, -9.0);
        T.eq(5, a.size(), "five values");
        T.eq("0", a.get(0).value, "speed");
        T.eq("196°", a.get(2).value, "coolant");
        T.eq("14.1", a.get(3).value, "volts");
        T.eq("-9%", a.get(4).value, "trim");
        T.eq(1, HomeStrip.values(null, null, null, null, null).size(), "speed placeholder only");
        T.ok(HomeStrip.values(0.0, 700.0, 230.0, 14.0, 0.0).get(2).bad, "overheat flagged");
    }

    public static void alertsAndHints() {
        T.eq("[2 codes, oil due in 410 mi]", HomeStrip.alerts(2, 410.0, 196.0).toString(), "codes and oil");
        T.eq("[]", HomeStrip.alerts(0, 2610.0, 190.0).toString(), "quiet when fine");
        T.eq("overheat 230°", HomeStrip.alerts(null, null, 230.0).get(0), "overheat first");
        T.eq("[1 code, oil 40 mi over]", HomeStrip.alerts(1, -40.0, null).toString(), "oil over");
        T.eq("2 stored", HomeStrip.codesHint(2), "codes hint");
        T.eq("none stored", HomeStrip.codesHint(0), "none");
        T.eq("trouble codes", HomeStrip.codesHint(null), "never read");
        T.eq("oil due in 2,610 mi", HomeStrip.oilHint(2610.0), "oil hint");
        T.eq("search 6,193 pages", HomeStrip.manualHint(6193, false), "manual hint");
        T.eq("not downloaded yet", HomeStrip.manualHint(0, false), "no manual");
        T.eq("LIVE", HomeStrip.link("LIVE")[0], "link live");
        T.eq("CONNECTING", HomeStrip.link("SETTING_UP")[0], "setting up");
    }

    public static void everyLookHasAPalette() {
        for (String l : new String[]{"xp", "jeep", "retro", "holo", "p_retro", "p_gt", "p_watch", "s_tgrid", "s_tlist", "s_grid", "s_list", null, "zzz"}) {
            HomePalette p = HomePalette.forLook(l);
            T.ok(p != null && p.tint.length >= 9, "palette for " + l);
            T.ok(p.tintOf(8) != 0 && p.tintOf(-1) != 0, "tint wraps for " + l);
        }
        T.ok(HomePalette.forLook("s_tgrid").mono, "terminal is monospace");
        T.ok(!HomePalette.forLook("jeep").mono, "jeep is not");
    }
}
