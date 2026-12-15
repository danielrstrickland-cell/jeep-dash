package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** What one engine tool did: every frame sent and its reply, the readings around it, and how it ended. */
public final class ToolRun {
    /** One pass of readings; null where one did not come back. */
    public static final class Sample {
        public final long ms;
        public final ActuatorRun.Phase phase;
        public final Double rpm, coolantF, mph, targetIdle, ltft, iac, iacCmd;

        Sample(long ms, ActuatorRun.Phase phase, Double rpm, Double coolantF, Double mph, Double targetIdle, Double ltft, Double iac, Double iacCmd) {
            this.ms = ms; this.phase = phase; this.rpm = rpm; this.coolantF = coolantF; this.mph = mph;
            this.targetIdle = targetIdle; this.ltft = ltft; this.iac = iac; this.iacCmd = iacCmd;
        }

        public ActuatorTests.Snapshot snapshot() { return new ActuatorTests.Snapshot(rpm, coolantF, mph); }
    }

    /** One frame sent: when, the exact frame, the engine computer's reply (empty = none) and how it was read. */
    public static final class Send {
        public final long ms;
        public final String frame, reply, answer;
        Send(long ms, String frame, String reply, String answer) { this.ms = ms; this.frame = frame; this.reply = reply; this.answer = answer; }
    }

    public interface Listener { void sample(ToolRun run, Sample s); }

    /** Called after the readings before a reset and before anything is sent: save them. False stops the run with nothing sent. */
    public interface Preflight { boolean save(ToolRun before) throws java.io.IOException; }

    public final EngineTools.Request request;
    private final List<Sample> samples = new ArrayList<>();
    private final List<Send> sends = new ArrayList<>();
    private final List<String> comments = new ArrayList<>();
    private boolean started, finished, handedBack;
    private String reason = "";
    private long startedWall;

    ToolRun(EngineTools.Request request, long wallMs) { this.request = request; this.startedWall = wallMs; }

    void add(Sample s) { samples.add(s); }
    void add(Send s) { sends.add(s); }
    void started() { started = true; }
    void handedBack(boolean ok) { handedBack = ok; }
    public ToolRun end(String why) { reason = why; finished = true; return this; }
    /** A line kept in the file's header (the trim-cell map, the gate's pass time). */
    public void comment(String line) { comments.add(line); }

    public List<Sample> samples() { return Collections.unmodifiableList(samples); }
    public List<Send> sends() { return Collections.unmodifiableList(sends); }
    public boolean wasStarted() { return started; }
    public boolean finished() { return finished; }
    public String reason() { return reason; }
    public boolean handedBack() { return handedBack; }
    public long startedWall() { return startedWall; }
    public int sendCount() { return sends.size(); }

    public Sample last() { return samples.isEmpty() ? null : samples.get(samples.size() - 1); }

    /** Average of a reading ("rpm", "target", "ltft", "iac") over a phase. */
    public Double average(ActuatorRun.Phase phase, String what) {
        double sum = 0;
        int n = 0;
        for (Sample s : samples) {
            if (s.phase != phase) continue;
            Double v = "rpm".equals(what) ? s.rpm : "target".equals(what) ? s.targetIdle : "ltft".equals(what) ? s.ltft
                    : "iac".equals(what) ? s.iac : null;
            if (v == null) continue;
            sum += v;
            n++;
        }
        return n == 0 ? null : sum / n;
    }

    /** One plain line for the screen. */
    public String summary() {
        EngineTools.Tool t = request.tool;
        if (!started) return t.name + ": nothing sent. " + reason;
        StringBuilder sb = new StringBuilder(t.name).append(": ").append(reason);
        if (t.kind == EngineTools.Kind.IDLE) {
            Double a = average(ActuatorRun.Phase.BEFORE, "target"), d = average(ActuatorRun.Phase.DURING, "target");
            Double after = average(ActuatorRun.Phase.AFTER, "target");
            if (a != null && d != null) sb.append(String.format(Locale.US, " Target idle %.0f to %.0f rpm.", a, d));
            if (after != null) sb.append(String.format(Locale.US, " %.0f after.", after));
            sb.append(handedBack ? " Back to its own idle." : " The computer returns it by itself within its timeout or at key-off.");
        } else if (t.kind == EngineTools.Kind.RESET) {
            Double l0 = average(ActuatorRun.Phase.BEFORE, "ltft"), l1 = average(ActuatorRun.Phase.AFTER, "ltft");
            Double i0 = average(ActuatorRun.Phase.BEFORE, "iac"), i1 = average(ActuatorRun.Phase.AFTER, "iac");
            if (l0 != null && l1 != null) sb.append(String.format(Locale.US, " Long trim %.1f%% to %.1f%%.", l0, l1));
            if (i0 != null && i1 != null) sb.append(String.format(Locale.US, " Idle air steps %.0f to %.0f.", i0, i1));
        } else if (!handedBack) {
            sb.append(" Stop (13 00) not confirmed; the computer stops it on its own.");
        }
        return sb.toString();
    }

    /** The whole log as a CSV: header comments, one row per frame sent and one per reading. */
    public String csv(Vehicle v) {
        String tag = (v == null ? Vehicle.JEEP : v).logTag();
        StringBuilder sb = new StringBuilder();
        sb.append("# vehicle=").append(tag).append('\n');
        sb.append("# ").append(summary().replace('\n', ' ')).append('\n');
        sb.append("# confirmed: ").append(request.prompt().replace('\n', ' ')).append('\n');
        for (String c : comments) sb.append("# ").append(c.replace('\n', ' ')).append('\n');
        sb.append("vehicle,tool,ms,kind,phase,frame,reply,answer,rpm,coolant_f,mph,target_idle,ltft,iac,iac_cmd\n");
        // sends and samples in time order
        int si = 0;
        for (Send s : sends) {
            while (si < samples.size() && samples.get(si).ms <= s.ms) appendSample(sb, tag, samples.get(si++));
            sb.append(tag).append(',').append(request.tool.id).append(',').append(s.ms).append(",send,,")
                    .append(s.frame).append(',').append(s.reply).append(',').append(s.answer).append(",,,,,,,\n");
        }
        while (si < samples.size()) appendSample(sb, tag, samples.get(si++));
        return sb.toString();
    }

    private void appendSample(StringBuilder sb, String tag, Sample x) {
        sb.append(tag).append(',').append(request.tool.id).append(',').append(x.ms).append(",reading,").append(x.phase).append(",,,,")
                .append(n(x.rpm)).append(',').append(n(x.coolantF)).append(',').append(n(x.mph)).append(',').append(n(x.targetIdle))
                .append(',').append(n(x.ltft)).append(',').append(n(x.iac)).append(',').append(n(x.iacCmd)).append('\n');
    }

    private static String n(Double v) { return v == null ? "" : String.format(Locale.US, "%.2f", v); }
}
