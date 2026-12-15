package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Key-on check (Jeep only, reads only). Once per key-on, with the engine not turning, it compares what the engine
 * computer reads: the manifold pressure against the barometer (both read the outside air, so within
 * {@link #MAP_BARO_KPA}), the coolant against the intake air when the engine sat long enough to be cold (both under
 * {@link #COLD_F}: within {@link #COOLANT_AIR_F}), the battery volts against {@link #BATT_V}, and whether any codes are
 * stored. Nothing is guessed: a comparison whose readings are missing is left out. The result stands as the dash's
 * notice line for {@link #SHOW_MS}, and as a text gauge until the engine is turning or the key goes off.
 */
public final class KeyOnCheck {
    public static final double MAP_BARO_KPA = 3, COOLANT_AIR_F = 8, COLD_F = 120, BATT_V = 12.4;
    /** Engine speed at or under this counts as not turning; at or over {@link #RUNNING_RPM} it is running. */
    public static final double STOPPED_RPM = 50, RUNNING_RPM = 300;
    /** The notice line stays this long. */
    public static final long SHOW_MS = 30_000;
    /** The check waits this long for the codes to be read, then goes on without them. */
    public static final long CODES_WAIT_MS = 12_000;
    /** No engine-speed reading for this long means the key went off: the next key-on gets its own check. */
    public static final long KEY_OFF_MS = 5_000;

    /** One comparison's result. */
    public static final class Item {
        public final String name, text;
        public final boolean ok;
        Item(String name, String text, boolean ok) { this.name = name; this.text = text; this.ok = ok; }
    }

    private boolean armed = true, haveResult;
    private long readyAt = -1, resultAt = -1, lastRpmAt = Long.MIN_VALUE;
    private Integer codes;
    private boolean codesAsked;
    private final List<Item> items = new ArrayList<>();

    /** What to read: the checks' inputs, only while the engine is not running (nothing more is asked while driving). */
    public static Set<String> withInputs(Set<String> ids, boolean engineRunning) {
        Set<String> out = new LinkedHashSet<>(ids);
        out.add("rpm");
        if (!engineRunning) {
            out.add("map_kpa");
            out.add("baro");
            out.add("coolant");
            out.add("iat");
            out.add("batt_v");
            out.add(SensorVolts.TPS);
        }
        return out;
    }

    /** The number of stored codes was read (null = could not read). */
    public synchronized void codesRead(Integer count) { codes = count; codesAsked = true; }

    /** True once, when the check has everything but the codes: the link service reads them then. */
    public synchronized boolean needsCodes() {
        if (!armed || codesAsked || readyAt < 0) return false;
        codesAsked = true;
        return true;
    }

    /** The comparisons of the last result (empty before one). */
    public synchronized List<Item> items() { return new ArrayList<>(items); }

    public synchronized boolean hasResult() { return haveResult; }

    /** True when the engine is turning or its speed is unknown: nothing to check. */
    public static boolean engineRunning(Double rpm) { return rpm != null && rpm >= RUNNING_RPM; }

    /** Call about once a second. Returns the one-line result the moment it is made (else null). */
    public synchronized String sample(LiveValues v, long now) {
        Double rpm = v.get("rpm", now);
        if (rpm == null) {
            if (lastRpmAt != Long.MIN_VALUE && now - lastRpmAt >= KEY_OFF_MS) reset();
            return null;
        }
        lastRpmAt = now;
        if (rpm >= RUNNING_RPM) {                 // the engine is turning: no check this time, and the result goes
            armed = false;
            readyAt = -1;
            haveResult = false;
            items.clear();
            return null;
        }
        if (!armed || rpm > STOPPED_RPM) return null;
        Double batt = v.get("batt_v", now);
        if (batt == null) batt = v.get(Catalog.SOCKET_V, now);
        Double map = v.get("map_kpa", now), baro = v.get("baro", now), coolant = v.get("coolant", now), iat = v.get("iat", now);
        if (batt == null || map == null || baro == null || coolant == null || iat == null) return null;
        if (readyAt < 0) readyAt = now;
        if (!codesAsked || (codes == null && now - readyAt < CODES_WAIT_MS)) return null;
        armed = false;
        haveResult = true;
        resultAt = now;
        items.clear();
        boolean mapOk = Math.abs(map - baro) <= MAP_BARO_KPA;
        items.add(new Item("MAP", mapOk
                ? String.format(Locale.US, "MAP %.0f kPa matches the barometer %.0f", map, baro)
                : String.format(Locale.US, "MAP %.1f kPa vs barometer %.1f kPa (%.1f apart, more than %.0f)", map, baro, Math.abs(map - baro), MAP_BARO_KPA), mapOk));
        if (coolant < COLD_F && iat < COLD_F) {
            boolean ok = Math.abs(coolant - iat) <= COOLANT_AIR_F;
            items.add(new Item("Coolant", ok
                    ? String.format(Locale.US, "coolant %.0fF matches intake air %.0fF", coolant, iat)
                    : String.format(Locale.US, "coolant %.0fF vs intake air %.0fF on a cold engine (%.0fF apart, more than %.0f)", coolant, iat, Math.abs(coolant - iat), COOLANT_AIR_F), ok));
        }
        Double tps = v.get(SensorVolts.TPS, now);
        if (tps != null) {                        // the throttle is closed with the engine off and a foot off the pedal: spec 0.35 to 1.0 V
            boolean ok = Specs.OK.equals(Specs.throttleAtRest(tps));
            items.add(new Item("Throttle", String.format(Locale.US, ok ? "throttle sensor %.2f V, closed-throttle spec %.2f to %.1f V %s"
                    : "throttle sensor %.2f V is outside the closed-throttle spec %.2f to %.1f V (foot off the pedal?) %s", tps,
                    Specs.TPS_CLOSED_LO, Specs.TPS_CLOSED_HI, ok ? Specs.OK : Specs.CHECK), ok));
        }
        boolean battOk = batt >= BATT_V;
        items.add(new Item("Battery", String.format(Locale.US, battOk ? "battery %.1f V" : "battery %.1f V is under %.1f", batt, BATT_V), battOk));
        if (codes != null) items.add(new Item("Codes", codes == 0 ? "no codes stored" : codes + (codes == 1 ? " code stored" : " codes stored"), codes == 0));
        return line(now);
    }

    private void reset() {
        armed = true;
        haveResult = false;
        readyAt = -1;
        resultAt = -1;
        lastRpmAt = Long.MIN_VALUE;
        codes = null;
        codesAsked = false;
        items.clear();
    }

    /** The notice line: for {@link #SHOW_MS} after the result, else "". */
    public synchronized String line(long now) {
        if (!haveResult || now - resultAt > SHOW_MS) return "";
        StringBuilder bad = new StringBuilder();
        for (Item i : items) if (!i.ok) bad.append(bad.length() == 0 ? "" : "; ").append(i.text);
        if (bad.length() > 0) return "Key-on check: " + bad;
        StringBuilder ok = new StringBuilder();
        for (Item i : items) ok.append(ok.length() == 0 ? "" : ", ").append(i.text);
        return "Key-on check OK: " + ok;
    }

    /** The text gauge of the last result, or null before one. */
    public synchronized PanelData panel() {
        if (!haveResult) return null;
        int bad = 0;
        for (Item i : items) if (!i.ok) bad++;
        PanelData d = new PanelData(PanelData.Kind.TEXT);
        d.head = bad == 0 ? "KEY-ON OK" : "KEY-ON: " + bad + " TO CHECK";
        d.level = bad == 0 ? PanelData.GOOD : PanelData.WARN;
        for (Item i : items) d.line((i.ok ? "ok  " : "!   ") + i.text);
        if (codes == null) d.line("codes not read");
        return d;
    }
}
