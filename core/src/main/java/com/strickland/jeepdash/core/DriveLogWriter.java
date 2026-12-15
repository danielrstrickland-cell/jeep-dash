package com.strickland.jeepdash.core;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * One CSV per drive: time_ms, vehicle (Jeep, Cayenne or Silverado, the same on every row so a log still says what it
 * came from when it is cut up or pasted into another sheet), then one column per logged value (empty when there's no
 * fresh reading).
 */
public final class DriveLogWriter {
    private final Writer out;
    private final List<String> ids;
    private final String vehicle;

    /** For the vehicle the app is set up for. */
    public DriveLogWriter(Writer out, List<String> paramIds) throws IOException { this(out, paramIds, Catalog.vehicle()); }

    public DriveLogWriter(Writer out, List<String> paramIds, Vehicle vehicle) throws IOException {
        this.out = out;
        this.ids = new ArrayList<>(paramIds);
        this.vehicle = vehicle.logTag();
        StringBuilder sb = new StringBuilder("time_ms,vehicle");
        for (String id : ids) sb.append(',').append(id);
        out.write(sb.append('\n').toString());
    }

    public void row(long timeMs, LiveValues v) throws IOException { row(timeMs, timeMs, v); }

    /** timeMs goes in the first column; nowMs is the clock the readings were stamped with. */
    public void row(long timeMs, long nowMs, LiveValues v) throws IOException {
        StringBuilder sb = new StringBuilder().append(timeMs).append(',').append(vehicle);
        for (String id : ids) {
            Double d = v.get(id, nowMs);
            sb.append(',');
            if (d != null) sb.append(d);
        }
        out.write(sb.append('\n').toString());
    }

    public void flush() throws IOException { out.flush(); }

    public void close() throws IOException { out.close(); }
}
