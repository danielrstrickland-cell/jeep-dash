package com.strickland.jeepdash.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Stored fault codes as the modules send them: a count and records of two bytes (the code number, as a decimal) and a status byte.
 * Durametric's wording is used only for the codes seen on Dan's photos of its screen; any other code shows just its number.
 * Status bit 0x80 was set exactly on the two Tiptronic codes whose photo says "causing a DTC light" and clear on the others; the other
 * bits are not understood, so they are shown raw.
 */
public final class DurametricCodes {
    private DurametricCodes() { }

    public static final String ELECTRICAL = "Vehicle Electrical System";
    private static final Map<String, String> TEXT = new HashMap<>();

    static {
        // Vehicle Electrical System (955-ElecSys), photo of Dec 24 02:04
        t(ELECTRICAL, 967, "Left direction indicator light - Upper limit value exceeded");
        t(ELECTRICAL, 1494, "Parking light left - Open circuit/short circuit to B+");
        t(ELECTRICAL, 1498, "Parking light right - Open circuit/short circuit to B+");
        t(ELECTRICAL, 60, "Fog light - Open circuit/short circuit to B+");
        t(ELECTRICAL, 70, "Starter battery voltage (second battery) - Implausible signal");
        t(ELECTRICAL, 668, "Vehicle voltage terminal 30 - Implausible signal");
        t(ELECTRICAL, 1517, "Trailer hitch control module (AHK) - Upper limit value exceeded");
        t(ELECTRICAL, 907, "Load management operation, vehicle electrical system / DME control module");
        // Tiptronic, photo of Dec 24 02:06
        t(DurametricMap.TIPTRONIC, 1045, "Selector lever switch - Implausible signal");
        t(DurametricMap.TIPTRONIC, 1314, "DME control module - Please read out fault memory");
    }

    private static void t(String module, int code, String text) { TEXT.put(module + "|" + code, text); }

    /** A stored code: its number, status byte and Durametric's wording when it was seen on a photo. */
    public static final class Code {
        public final int number, status;
        public final String text;
        Code(int number, int status, String text) { this.number = number; this.status = status; this.text = text; }
        public boolean lightOn() { return (status & 0x80) != 0; }
        @Override public String toString() {
            return number + (text == null ? " (no wording yet)" : " - " + text) + "  [status " + String.format(java.util.Locale.US, "%02x", status)
                    + (lightOn() ? ", causing a warning light" : ", not causing a warning light") + "]";
        }
    }

    /** The key Durametric's wording is filed under, from a module's name in CableTest.MODULES. */
    public static String wordingKey(String moduleName) {
        if (moduleName.startsWith(ELECTRICAL)) return ELECTRICAL;
        if (moduleName.startsWith("Tiptronic")) return DurametricMap.TIPTRONIC;
        if (moduleName.startsWith("Instrument cluster")) return DurametricMap.CLUSTER;
        return moduleName;
    }

    public static Code make(String module, int hi, int lo, int status) {
        int n = (hi & 0xff) * 256 + (lo & 0xff);
        return new Code(n, status & 0xff, TEXT.get(module + "|" + n));
    }
}
