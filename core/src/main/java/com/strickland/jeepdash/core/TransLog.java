package com.strickland.jeepdash.core;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Transmission temperature and governor pressure in every Jeep drive log, whichever screen is in front. Reads only:
 * {@code 14 25} (temperature), {@code 14 53} (governor pressure asked for) and {@code 14 54} (measured), see
 * {@link GovPressure}. Command 14 is used, not F4, because its ids mean the same in the 5.9's program (56041519AE) and
 * the 2001 Ram's (56040273AG); an F4 id does not (docs/trans-log.md).
 * <p>
 * Kept light: one read every {@link #MOVING_EVERY_MS} with the engine above {@link #MOVING_RPM}, and near idle, where
 * stalls are watched for, only the temperature every {@link #IDLE_EVERY_MS}. No answer leaves the column empty, and
 * after {@link #MISSES_BEFORE_REST} in a row the reads rest for {@link #REST_MS}.
 */
public final class TransLog {
    private TransLog() { }

    /** Put on the read list to ask for the log's reads; it is not a value and no gauge has it. */
    public static final String WANTED = "trans_log";
    public static final String TEMP = "trans_temp";
    public static final String FRAME_TEMP = "61 04 00 02 14 25 01";

    static final long MOVING_EVERY_MS = 3000, IDLE_EVERY_MS = 10_000, REST_MS = 60_000;
    static final double MOVING_RPM = 900;
    static final int MISSES_BEFORE_REST = 3;
    /** The temperature moves slowly, so a reading stands until the next one or two; the pressures do not (3 s, the normal time). */
    static final long TEMP_STALE_MS = 30_000;

    /** The order while driving: the measured pressure twice for each of the others. */
    static final List<String> MOVING = List.of(GovPressure.FRAME_ACTUAL, GovPressure.FRAME_TARGET, GovPressure.FRAME_ACTUAL, FRAME_TEMP);
    static final List<String> IDLE = Collections.singletonList(FRAME_TEMP);

    /** Adds the log's reads while the engine runs. */
    public static Set<String> withInputs(Set<String> ids, boolean engineRunning) {
        if (!engineRunning) return ids;
        Set<String> out = new LinkedHashSet<>(ids);
        out.add("rpm");
        out.add(WANTED);
        return out;
    }

    /** Takes the reply to {@link #FRAME_TEMP}: {@code 14 25 <C + 64>}; false (and nothing stored) for anything else. */
    static boolean applyTemp(byte[] reply, LiveValues v, long now) {
        if (reply == null || reply.length != 3 || (reply[0] & 0xff) != 0x14 || (reply[1] & 0xff) != 0x25) return false;
        v.put(TEMP, ((reply[2] & 0xff) - 64) * 9 / 5.0 + 32, now);
        v.putAnswer(TEMP, reply);
        return true;
    }
}
