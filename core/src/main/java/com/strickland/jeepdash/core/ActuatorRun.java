package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** What one diagnostic test did: the readings before, during and after, and how it ended. */
public final class ActuatorRun {
    public enum Phase { BEFORE, DURING, AFTER }

    /** One pass of readings; null where a reading did not come back. */
    public static final class Sample {
        public final long ms;
        public final Phase phase;
        public final Double rpm, coolantF, mph, mapKpa, stft;

        Sample(long ms, Phase phase, Double rpm, Double coolantF, Double mph, Double mapKpa, Double stft) {
            this.ms = ms; this.phase = phase; this.rpm = rpm; this.coolantF = coolantF;
            this.mph = mph; this.mapKpa = mapKpa; this.stft = stft;
        }

        public ActuatorTests.Snapshot snapshot() { return new ActuatorTests.Snapshot(rpm, coolantF, mph); }
    }

    /** Called on every pass, on the runner's thread. */
    public interface Listener { void sample(ActuatorRun run, Sample s); }

    /** Readings in the first part of a test are left out of its averages while the engine settles. */
    static final long SETTLE_MS = 2000;

    public final ActuatorTests.Test test;
    private final List<Sample> samples = new ArrayList<>();
    private long startedMs = -1;
    private boolean started, released, finished;
    private String reason;

    ActuatorRun(ActuatorTests.Test test) { this.test = test; }

    void add(Sample s) { samples.add(s); }
    void started(long ms) { started = true; startedMs = ms; }
    void released(boolean ok) { released = ok; }
    ActuatorRun end(String why) { reason = why; finished = true; return this; }

    public List<Sample> samples() { return Collections.unmodifiableList(samples); }
    public boolean wasStarted() { return started; }
    /** True when the engine computer confirmed it took the output back. */
    public boolean wasReleased() { return released; }
    public boolean finished() { return finished; }
    public String reason() { return reason; }

    /** Average of one reading over a phase; null when none came back. */
    public Double average(Phase phase, String what) {
        double sum = 0;
        int n = 0;
        for (Sample s : samples) {
            if (s.phase != phase) continue;
            if (phase == Phase.DURING && startedMs >= 0 && s.ms - startedMs < SETTLE_MS) continue;
            Double v = "rpm".equals(what) ? s.rpm : "map".equals(what) ? s.mapKpa : "stft".equals(what) ? s.stft : null;
            if (v == null) continue;
            sum += v;
            n++;
        }
        return n == 0 ? null : sum / n;
    }

    /** Before minus during, for a running test; null when either side is missing. */
    public Double rpmDrop() {
        Double a = average(Phase.BEFORE, "rpm"), b = average(Phase.DURING, "rpm");
        return a == null || b == null ? null : a - b;
    }

    /** One plain line for the results list. */
    public String summary() {
        if (!started) return test.name + ": not run. " + reason;
        StringBuilder sb = new StringBuilder(test.name).append(": ").append(reason);
        if (test.when == ActuatorTests.When.IDLING) {
            Double drop = rpmDrop();
            Double t0 = average(Phase.BEFORE, "stft"), t1 = average(Phase.DURING, "stft");
            Double m0 = average(Phase.BEFORE, "map"), m1 = average(Phase.DURING, "map");
            if (drop != null) sb.append(String.format(Locale.US, " Rpm %+.0f.", -drop));
            if (t0 != null && t1 != null) sb.append(String.format(Locale.US, " Short trim %.1f%% to %.1f%%.", t0, t1));
            if (m0 != null && m1 != null) sb.append(String.format(Locale.US, " Manifold %.0f to %.0f kPa.", m0, m1));
        }
        if (!released) sb.append(" Release not confirmed; the engine computer takes it back on its own.");
        return sb.toString();
    }
}
