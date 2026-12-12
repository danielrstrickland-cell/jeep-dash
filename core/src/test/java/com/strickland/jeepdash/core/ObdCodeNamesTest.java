package com.strickland.jeepdash.core;

import java.util.Arrays;

/** Trouble-code names: lookups, unknown codes, P/C/B/U lettering, and where each table applies. */
public class ObdCodeNamesTest {
    public static void theRequiredNames() {
        T.eq("Thermostat: engine slow to warm up", ObdCodeNames.generic(0x0128), "P0128");
        T.eq("Cam position sensor range/performance", ObdCodeNames.generic(0x0341), "P0341");
        T.eq("Catalyst efficiency below threshold, bank 2", ObdCodeNames.generic(0x0430), "P0430");
        T.eq("P0128 Thermostat: engine slow to warm up", ObdCodeNames.line(0x0128), "label and name together");
    }

    public static void commonFamiliesAreThere() {
        T.eq("Random/multiple cylinder misfire", ObdCodeNames.text(0x0300), "P0300");
        T.eq("Cylinder 1 misfire", ObdCodeNames.text(0x0301), "P0301");
        T.eq("Cylinder 8 misfire", ObdCodeNames.text(0x0308), "P0308");
        T.eq("Fuel system too lean, bank 1", ObdCodeNames.text(0x0171), "P0171");
        T.eq("Fuel system too rich, bank 2", ObdCodeNames.text(0x0175), "P0175");
        T.eq("O2 sensor circuit, bank 1 sensor 1", ObdCodeNames.text(0x0130), "P0130");
        T.eq("O2 sensor slow response, bank 1 sensor 2", ObdCodeNames.text(0x0139), "P0139");
        T.eq("O2 sensor heater circuit, bank 2 sensor 2", ObdCodeNames.text(0x0161), "P0161");
        T.eq("O2 heater circuit, bank 1 sensor 1", ObdCodeNames.text(0x0030), "P0030");
        T.eq("Injector circuit, cylinder 3", ObdCodeNames.text(0x0203), "P0203");
        T.eq("Ignition coil C circuit", ObdCodeNames.text(0x0353), "P0353");
        T.eq("EVAP small leak", ObdCodeNames.text(0x0442), "P0442");
        T.eq("EVAP large leak (check the gas cap)", ObdCodeNames.text(0x0455), "P0455");
        T.eq("Vehicle speed sensor circuit", ObdCodeNames.text(0x0500), "P0500");
        T.eq("Output speed sensor circuit", ObdCodeNames.text(0x0720), "P0720");
        T.eq("Torque converter clutch stuck off / not locking", ObdCodeNames.text(0x0741), "P0741 (4L60E)");
        T.eq("Shift solenoid A", ObdCodeNames.text(0x0750), "P0750 (4L60E)");
        T.eq("Post-catalyst fuel trim too lean, bank 1", ObdCodeNames.text(0x2096), "P2096");
    }

    public static void unknownCodesSayTapToLookItUp() {
        T.eq(null, ObdCodeNames.describe(0x0999), "no name");
        T.eq("Tap to look it up", ObdCodeNames.text(0x0999), "text");
        T.eq("P0999 Tap to look it up", ObdCodeNames.line(0x0999), "line");
        T.eq("Tap to look it up", ObdCodeNames.text(0x2fff), "unknown P2");
    }

    public static void lettersFollowTheTopTwoBits() {
        T.eq("P0128", ObdCodeNames.label(0x0128), "powertrain");
        T.eq("P2096", ObdCodeNames.label(0x2096), "powertrain, SAE P2");
        T.eq("C0123", ObdCodeNames.label(0x4123), "chassis");
        T.eq("B1A00", ObdCodeNames.label(0x9a00), "body");
        T.eq("U0100", ObdCodeNames.label(0xc100), "network");
        T.eq("U0100", ObdCodeNames.label(0xc100 | 0x10000), "extra high bits ignored");
        T.eq(null, ObdCodeNames.describe(0x8128), "B0128 is not P0128");
        T.eq(null, ObdCodeNames.describe(0x4341), "C0341 is not P0341");
        T.eq(null, ObdCodeNames.describe(0xc100), "U0100 has no name here");
    }

    public static void gmTableIsKeptApart() {
        T.eq(null, ObdCodeNames.generic(0x1345), "P1345 is not generic");
        T.ok(ObdCodeNames.gm(0x1345) != null, "P1345 is a GM name");
        T.eq(null, ObdCodeNames.gm(0x0128), "generic codes are not in the GM table");
        T.eq(ObdCodeNames.gm(0x1870), ObdCodeNames.describe(0x1870), "describe falls back to GM");
        T.eq("Transmission component slipping", ObdCodeNames.gm(0x1870), "P1870");
    }

    public static void everyNameIsShortAndTheTableIsBig() {
        int n = 0;
        for (int c = 0; c <= 0x2fff; c++) {
            String t = ObdCodeNames.describe(c);
            if (t == null) continue;
            n++;
            T.ok(t.length() <= 70 && t.length() >= 8, "short name for " + ObdCodeNames.label(c) + ": " + t);
            if (c >= 0x1000 && c < 0x2000) T.ok(ObdCodeNames.generic(c) == null && ObdCodeNames.gm(c) != null, "P1xxx only in the GM table");
        }
        T.ok(n >= 400, "at least 400 names, have " + n);
    }

    public static void silveradoScreenUsesThem() {
        T.eq("P0128  Thermostat: engine slow to warm up", SilveradoCodes.listing(Arrays.asList(0x0128)), "listing line");
        T.eq("P0128  Thermostat: engine slow to warm up\nP0341  Cam position sensor range/performance\nP0430  Catalyst efficiency below threshold, bank 2",
                SilveradoCodes.listing(Arrays.asList(0x0128, 0x0341, 0x0430)), "the owner's three codes");
        T.eq("P0999  Tap to look it up", SilveradoCodes.listing(Arrays.asList(0x0999)), "unknown");
        T.ok(SilveradoCodes.searchQuery(0x0128).contains("Thermostat"), "the search words carry the name");
    }

    public static void jeepAndCayenneScreens() {
        T.ok(SciCodes.listing(Arrays.asList(0x05)).contains("Charging system voltage low"), "the Jeep's own names are shown");
        T.eq("P0301  Cylinder 1 misfire", KwpCodes.listing(Arrays.asList(0x0301)), "Cayenne: generic name");
        T.eq("P1525  Cylinder bank 1, camshaft adjustment, electrical circuit fault", KwpCodes.listing(Arrays.asList(0x1525)), "Cayenne: vendor name kept");
        T.eq("P1345  Tap to look it up", KwpCodes.listing(Arrays.asList(0x1345)), "Cayenne never takes a GM P1xxx name");
    }
}
