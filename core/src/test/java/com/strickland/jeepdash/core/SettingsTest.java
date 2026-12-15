package com.strickland.jeepdash.core;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The Settings screen's section and row model, and its search. */
public class SettingsTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void tenSectionsInOrder() {
        List<SettingsModel.Section> s = SettingsModel.build(Vehicle.JEEP, "xp");
        String[] want = {"car", "looks", "truck", "sound", "map", "watch", "log", "downloads", "maint", "about"};
        check(s.size() == want.length, "ten sections, got " + s.size());
        for (int i = 0; i < want.length; i++) check(s.get(i).id.equals(want[i]), "section " + i + " is " + s.get(i).id);
        for (SettingsModel.Section sec : s) check(!sec.glyph.isEmpty() && !sec.groups.isEmpty() && !sec.rows().isEmpty(), sec.id + " has content");
    }

    public static void rowIdsAreUniqueAndComplete() {
        for (Vehicle v : Vehicle.values()) {
            for (String look : new String[]{"xp", "jeep", "holo"}) {
                Set<String> ids = new HashSet<>();
                for (SettingsModel.Row r : SettingsModel.rows(SettingsModel.build(v, look))) {
                    check(ids.add(r.id), "duplicate id " + r.id + " for " + v);
                    check(!r.title.isEmpty(), "title of " + r.id);
                    check(r.kind != SettingsModel.Kind.CHOICE || r.options.size() >= 2, "choice " + r.id + " has options");
                    check(r.section() != null && r.group() != null, "row " + r.id + " knows its place");
                }
            }
        }
    }

    public static void rowsFollowTheVehicle() {
        List<SettingsModel.Section> jeep = SettingsModel.build(Vehicle.JEEP, "xp");
        List<SettingsModel.Section> silv = SettingsModel.build(Vehicle.SILVERADO, "s_grid");
        List<SettingsModel.Section> porsche = SettingsModel.build(Vehicle.PORSCHE, "p_gt");
        check(SettingsModel.find(jeep, DashMenu.FAST) != null, "Jeep has fast refresh");
        check(SettingsModel.find(silv, DashMenu.FAST) == null, "Silverado has no fast refresh");
        check(SettingsModel.find(silv, DashMenu.SOUND) == null && SettingsModel.find(silv, DashMenu.LISTEN) == null, "Silverado has no Kenwood or Sound hub");
        check(SettingsModel.find(porsche, DashMenu.SERVICE) != null, "Cayenne has its oil service");
        check(SettingsModel.find(porsche, DashMenu.XP_SCHEME) == null, "XP colour is for the Jeep's look list");
        check(SettingsModel.find(jeep, SettingsModel.MAINT_DUE) != null && SettingsModel.find(silv, SettingsModel.MAINT_DUE) == null, "maintenance is Jeep only");
        check(SettingsModel.find(silv, SettingsModel.MAINT_JEEP_ONLY) != null, "others say so");
    }

    public static void holoOnlyRowAppearsInHolo() {
        check(SettingsModel.find(SettingsModel.build(Vehicle.JEEP, "holo"), DashMenu.ADD_TRUCK) != null, "truck restore in Holo");
        check(SettingsModel.find(SettingsModel.build(Vehicle.JEEP, "xp"), DashMenu.ADD_TRUCK) == null, "not in XP");
    }

    public static void everyDashMenuSettingHasARow() {
        // the dash menu's own switches must be reachable from Settings too
        List<SettingsModel.Section> all = SettingsModel.build(Vehicle.JEEP, "holo");
        String[] ids = {DashMenu.VEHICLE, DashMenu.SPEED_CORRECTION, DashMenu.FUEL, DashMenu.AUTO_START, DashMenu.RECORD_ALL, DashMenu.SWITCH_LOOK,
                DashMenu.EDIT, DashMenu.ADD, DashMenu.SNAP, DashMenu.RESET, DashMenu.TRUCK, DashMenu.QUALITY, DashMenu.FPS, DashMenu.RES,
                DashMenu.MODEL_DETAIL, DashMenu.EFFECTS, DashMenu.CALM, DashMenu.HEAT, DashMenu.MUSIC_BUTTON, DashMenu.VOLUME, DashMenu.VISUALIZER,
                DashMenu.STALL_WATCH, DashMenu.NORMAL, DashMenu.LOGS, DashMenu.UPDATE, DashMenu.CRASH, DashMenu.LISTEN, DashMenu.PROBE, DashMenu.TRAIL};
        for (String id : ids) check(SettingsModel.find(all, id) != null, "row for " + id);
    }

    public static void searchFindsByTitleSubtitleAndKeyword() {
        List<SettingsModel.Section> all = SettingsModel.build(Vehicle.JEEP, "xp");
        List<SettingsModel.Row> r = SettingsSearch.filter(all, "speed");
        check(!r.isEmpty() && r.get(0).id.equals(DashMenu.SPEED_CORRECTION), "speed finds speed correction first");
        check(SettingsSearch.filter(all, "sunset").get(0).id.equals(DashMenu.XP_MODE), "subtitle word");
        check(SettingsSearch.filter(all, "gpx").get(0).id.equals(DashMenu.TRAIL), "keyword");
        check(SettingsSearch.filter(all, "OFL").get(0).id.equals(SettingsModel.LIC_FONTS), "case does not matter");
    }

    public static void searchNeedsEveryWord() {
        List<SettingsModel.Section> all = SettingsModel.build(Vehicle.JEEP, "xp");
        List<SettingsModel.Row> r = SettingsSearch.filter(all, "drive log");
        check(!r.isEmpty(), "drive log finds rows");
        for (SettingsModel.Row row : r) check(SettingsSearch.score(row, new String[]{"drive", "log"}) >= 0, "all words match " + row.id);
        check(SettingsSearch.filter(all, "drive zzzz").isEmpty(), "an unmatched word removes the row");
    }

    public static void blankSearchMatchesNothingAndTitlesRankFirst() {
        List<SettingsModel.Section> all = SettingsModel.build(Vehicle.JEEP, "xp");
        check(SettingsSearch.filter(all, "").isEmpty() && SettingsSearch.filter(all, "   ").isEmpty() && SettingsSearch.filter(all, null).isEmpty(), "blank");
        List<SettingsModel.Row> r = SettingsSearch.filter(all, "update");
        check(r.get(0).id.equals(DashMenu.UPDATE), "title hit first");
        List<SettingsModel.Row> hits = SettingsSearch.filter(all, "map");
        check(hits.size() > 3, "map finds the map rows");
        check(SettingsSearch.filter(SettingsModel.build(Vehicle.SILVERADO, "s_grid"), "kenwood").isEmpty(), "rows the vehicle lacks are not found");
    }
}
