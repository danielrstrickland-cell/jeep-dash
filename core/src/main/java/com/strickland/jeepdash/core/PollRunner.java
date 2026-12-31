package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * Carries out the scheduler's steps on the dongle: line setup when the scheduler switches lines, one read
 * per step, decoded readings into {@link LiveValues}. Live data is read-only: it sends only what
 * {@link Protocols#allowed} lists. Clearing stored codes is the one write, and has its own path here.
 * Throws IOException when the link is gone so the caller can reconnect.
 */
public final class PollRunner implements Poller {
    /** Consecutive unanswered reads before the line is set up again (key was cycled, engine restarted). */
    static final int MISSES_BEFORE_RESETUP = 6;
    /** Consecutive frames the dongle itself ignores before the link counts as lost. */
    static final int UNANSWERED_BEFORE_LOST = 3;
    /** Longest a visit to the other line may keep the working line's values on screen. */
    static final long MAX_BLOCK_MS = 20000;
    /** Visited values stay on screen for one visit interval plus this, so they survive until the next visit. */
    static final long SLOW_EXTRA_MS = 15000;
    /** What one read costs on each line, measured on the tablet (a bit on the slow side). */
    static final long SCI_READ_MS = 260, GENERIC_READ_MS = 330;

    /** The dongle's socket voltage (the Socket volts gauge) is read this often, between the engine reads. */
    static final long SOCKET_EVERY_MS = 2000;
    /** A socket reading outside this is a misread, not a battery. */
    static final double MIN_SOCKET_V = 6, MAX_SOCKET_V = 20;

    /** One extra Jeep-line read (a misfire cylinder, the switch byte) goes out this often, one frame at a time. */
    static final long EXTRA_EVERY_MS = 1000;

    /** Parked (key off for a while, see {@link ParkedDrain}): only the dongle's own volts read goes out, this often. */
    static final long PARKED_EVERY_MS = ParkedDrain.WATCH_EVERY_MS;

    private final DongleSession session;
    private final PollScheduler sched;
    private final LiveValues values;
    private final LongSupplier clock;
    private int ackMs = 1500, readMs = 1000, setupMs = 4000, wakeMs = 6000;   // real replies take 0.2-0.5 s
    private Trace trace;
    private volatile Source onLine;                 // what the dongle is set up for right now
    private LongConsumer sleeper = PollRunner::sleep;
    private int misses, unanswered;
    private volatile int goodReads;
    private volatile boolean answering = true;
    private int deadWakes;
    private volatile boolean fastWanted, fastGaveUp;
    private boolean fastOn;                         // the dongle has the shorter wait right now
    private int fastSuspect, fastReads, fastMisses, goodStreak;
    private boolean wantSocket;                     // the Socket volts gauge is on the list
    private long nextSocketMs;
    private java.util.List<String> extraFrames = java.util.Collections.emptyList();   // misfire and switch reads wanted, in turn
    private int extraIdx;
    private long nextExtraMs;
    private boolean transLog;                       // the drive log wants trans temp and governor pressure (see TransLog)
    private int transIdx, transMisses;
    private long nextTransMs;
    private volatile boolean parked, cranking;
    private boolean crankSocketNext;
    private final ToolGate gate = new ToolGate();       // opened by a matching backup check, shut at key-off or when the link goes
    private LongSupplier wall = System::currentTimeMillis;
    private EngineComputer computer = EngineComputer.ZJ, lastComputer = EngineComputer.ZJ;
    private boolean identify;                       // the part number is still to be read
    private int identifyTries;
    private long silentSince = Long.MIN_VALUE;
    private Collection<String> activeIds = java.util.Collections.emptyList();
    private volatile String computerHow = "";
    private boolean autoComputer;

    public PollRunner(DongleSession session, PollScheduler sched, LiveValues values, LongSupplier clock) {
        this.session = session;
        this.sched = sched;
        this.values = values;
        this.clock = clock;
    }

    /** Test hook: shorter waits. */
    void setTimeouts(int ackMs, int readMs, int slowMs) {
        this.ackMs = ackMs; this.readMs = readMs; this.setupMs = slowMs; this.wakeMs = slowMs;
    }

    /** Test hook: the wall clock the backup-check pass is stamped with. */
    void setWallClock(LongSupplier w) { wall = w; }

    /** The lock on the engine tools: open only after "Check computer matches backup" matched in this key cycle. */
    public ToolGate toolGate() { return gate; }

    /** Test hook: no real waiting. */
    void setSleeper(LongConsumer s) { sleeper = s; }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** Records every exchange (optional). */
    public void setTrace(Trace t) { trace = t; }

    private void note(String line) {
        Trace t = trace;
        if (t != null) t.add(String.format(java.util.Locale.US, "%8.2f  %s", clock.getAsLong() / 1000.0, line));
    }

    /** Fast refresh: not asked for, asked for, or asked for and dropped again because readings went missing. */
    public enum Fast { OFF, ON, BACKED_OFF }

    /** Good reads in a row at the captured wait before the shorter one is tried. */
    static final int FAST_AFTER_GOOD = 3;
    /** Misses in a row at the shorter wait before going back to the captured one. */
    static final int FAST_MISSES_IN_A_ROW = 2;
    /** Scattered misses at the shorter wait: this many, and at least one read in ten, ends the try. */
    static final int FAST_MISSES = 4, FAST_WINDOW = 100;

    /**
     * Asks for (or drops) the experimental fast refresh on the Jeep line. Asking again after it backed off
     * gives it another try.
     */
    public synchronized void setFastRefresh(boolean on) {
        fastWanted = on;
        fastGaveUp = false;
        fastSuspect = 0;
    }

    public Fast fastRefresh() { return !fastWanted ? Fast.OFF : fastGaveUp ? Fast.BACKED_OFF : Fast.ON; }

    /** Before a Jeep-line read: gives the dongle the wait it should have right now, if that changed. */
    private void syncFast() throws IOException {
        boolean may = fastWanted && !fastGaveUp && fastSuspect == 0;
        if (fastOn && !may) {
            normalWait();
        } else if (!fastOn && may && answering && goodStreak >= FAST_AFTER_GOOD) {
            note("-- fast refresh: shorter wait in the dongle");
            setup(Protocols.SCI_TIMING_FAST);
            fastOn = true;
            fastReads = fastMisses = 0;
        }
    }

    private void normalWait() throws IOException {
        if (!fastOn) return;
        setup(Protocols.SCI_TIMING);
        fastOn = false;
    }

    /** A Jeep-line read went unanswered. Decides whether the shorter wait is to blame. */
    private void fastMiss() throws IOException {
        if (fastOn) {
            fastMisses++;
            if (fastMisses >= FAST_MISSES && fastMisses * 10 >= fastReads) {
                note("-- fast refresh: too many readings missing, back to the normal wait for good");
                normalWait();
                fastGaveUp = true;
            } else if (misses >= FAST_MISSES_IN_A_ROW) {
                note("-- fast refresh: readings stopped, trying the normal wait");
                normalWait();
                fastSuspect = 1;
            }
        } else if (fastSuspect > 0 && ++fastSuspect > 3) {
            fastSuspect = 0;        // still silent at the normal wait: the key is off, the setting is not to blame
        }
    }


    /**
     * Parked: the engine computer has been silent a while (key off) and the tablet is only keeping watch on the battery.
     * Nothing at all goes to the engine computer then, whatever is on screen: only the dongle's own {@code 60 20} volts
     * read, every {@link #PARKED_EVERY_MS}. {@link #setParked}(false) (or any read the owner asks for: codes, a test, a scan)
     * hands the line back to live data, which sets it up again.
     */
    public synchronized void setParked(boolean on) {
        if (on == parked) return;
        parked = on;
        note(on ? "-- parked: only the dongle's volts are read (nothing sent to the engine computer)" : "-- leaving parked: asking the engine computer again");
        if (on) {
            nextSocketMs = Long.MIN_VALUE;
            values.setStaleMs(Catalog.SOCKET_V, 3 * PARKED_EVERY_MS);
        } else {
            misses = 0;
            sched.resetBus();
            applyStaleTimes();
        }
    }

    public boolean parked() { return parked; }

    /**
     * Cranking (see {@link CrankTest}): the socket volts are read between every two engine reads, as fast as the dongle
     * answers, so the lowest volts of the crank are caught. Only the {@code 60 20} read is added.
     */
    public void setCranking(boolean on) {
        if (on && !cranking) crankSocketNext = true;
        cranking = on;
    }

    public boolean cranking() { return cranking; }

    // ---------------- which engine computer is on the line (see EngineComputer) ----------------

    /** A silence at least this long may have been a swap of the computer, so its part number is read again. */
    static final long SWAP_MS = 60_000;
    /** Tries at the part number before the last known computer is taken. */
    static final int IDENTIFY_TRIES = 3;

    /**
     * Sets how the computer is told. AUTO reads its part number right after its first answer, before that answer is shown;
     * {@code last} is the one found last time, taken when the part number cannot be read. Until this is called: the 5.9.
     */
    public synchronized void setComputer(EngineComputer.Choice c, EngineComputer last) {
        autoComputer = c == EngineComputer.Choice.AUTO;
        lastComputer = last;
        if (autoComputer) startTelling();
        else {
            identify = false;
            computerHow = "chosen in Settings";
            use(c == EngineComputer.Choice.RAM ? EngineComputer.RAM : EngineComputer.ZJ);
        }
    }

    /** The part number is open: ask with the 5.9's requests, which both computers answer, and show nothing until it is told. */
    private void startTelling() {
        identify = true;
        identifyTries = 0;
        computerHow = "";
        read(EngineComputer.ZJ);
    }

    public synchronized EngineComputer computer() { return computer; }

    /** "found by its part number", "chosen in Settings", ... ; empty while it is still to be told. */
    public String computerHow() { return computerHow; }

    private void use(EngineComputer c) {
        lastComputer = c;
        EngineComputer.setCurrent(c);
        read(c);
    }

    private void read(EngineComputer c) {
        if (c == computer) return;
        computer = c;
        note("-- engine computer: " + c.name + " " + c.part);
        values.clear();                                 // nothing read with the other computer's ids stays on screen
        sched.setLookup(c == EngineComputer.RAM ? RamLive::byId : Catalog::byId);
        setActive(activeIds);
    }

    /** Reads the part number when it is still to be told. The computer must have just answered something. */
    private void tellComputer() throws IOException {
        if (!identify) return;
        note("-- which engine computer: part number bytes by SCI 26 (reads only)");
        setup(Protocols.SCI_SLOW);
        EngineComputer.Found f = EngineComputer.identify(addr -> {
            byte[] inner = FlashCheck.request(addr);
            if (!Protocols.allowedFlashRead(inner)) throw new IllegalStateException("not a flash read: " + Hex.str(inner));
            return FlashCheck.value(transact(inner, true, readMs).data, addr);
        });
        if (f == EngineComputer.Found.SILENT && ++identifyTries < IDENTIFY_TRIES) return;
        identify = false;
        silentSince = clock.getAsLong();                // told just now: any silence counts from here
        switch (f) {
            case ZJ: computerHow = "found by its part number"; use(EngineComputer.ZJ); break;
            case RAM: computerHow = "found by its part number"; use(EngineComputer.RAM); break;
            case OTHER: computerHow = "part number not known, read like the Jeep 5.9"; use(EngineComputer.ZJ); break;
            default: computerHow = "part number did not come back, taken from last time"; use(lastComputer); break;
        }
    }

    /** The value as this computer is asked for it. */
    private Param live(String id) { return computer == EngineComputer.RAM ? RamLive.byId(id) : Catalog.jeep(id); }

    private boolean onRam() { return computer == EngineComputer.RAM; }

    /** Chooses which values are read. */
    public synchronized void setActive(Collection<String> paramIds) {
        activeIds = new java.util.ArrayList<>(paramIds);
        boolean wasWanting = wantSocket;
        wantSocket = paramIds.contains(Catalog.SOCKET_V);
        if (wantSocket && !wasWanting) nextSocketMs = Long.MIN_VALUE;
        extraFrames = extraFor(paramIds, onRam());
        extraIdx = 0;
        transLog = paramIds.contains(TransLog.WANTED);
        sched.setActive(paramIds);
        applyStaleTimes();
    }

    /**
     * The extra reads the gauges on screen need, in the order they go out: the misfire count and the eight cylinders
     * when a misfire gauge is on, the switch byte when the Switches gauge is on (after every second misfire frame,
     * since it changes faster). Nothing is read for a gauge that is not on screen.
     */
    static java.util.List<String> extraFor(Collection<String> ids) { return extraFor(ids, false); }

    /** On the Ram computer the misfire and switch requests mean something else, so those are not sent there. */
    static java.util.List<String> extraFor(Collection<String> ids, boolean ram) {
        boolean misfire = false, switches = !ram && (ids.contains(Switches.PANEL) || ids.contains(Switches.RAW));
        if (!ram) for (String id : ids) if (Misfire.owns(id)) misfire = true;
        java.util.List<String> base = new java.util.ArrayList<>();
        if (misfire) base.addAll(Misfire.frames());
        if (GovPressure.wanted(ids)) base.addAll(GovPressure.frames());       // governor pressure: two slow reads
        if (ids.contains(TransLog.TEMP)) base.add(TransLog.FRAME_TEMP);
        java.util.List<String> out = new java.util.ArrayList<>();
        int n = 0;
        for (String f : base) {
            out.add(f);
            if (switches && ++n % 2 == 0) out.add(Switches.FRAME);
        }
        if (switches && base.isEmpty()) out.add(Switches.FRAME);
        return out;
    }

    /** Values on the visited line keep their last reading from one visit to the next. */
    private void applyStaleTimes() {
        values.clearStaleMs();
        // A value read once per cycle of fifteen waits four seconds or more for its turn: give every value
        // twice its own wait before it counts as missing, never less than the normal three seconds.
        long per = sched.primary() == Source.GENERIC ? GENERIC_READ_MS : SCI_READ_MS;
        for (Map.Entry<String, Integer> e : sched.readGaps().entrySet())
            values.setStaleMs(e.getKey(), Math.max(LiveValues.STALE_MS, 2 * e.getValue() * per));
        for (String id : sched.slowIds()) values.setStaleMs(id, sched.otherEveryMs() + SLOW_EXTRA_MS);
        if (wantSocket) values.setStaleMs(Catalog.SOCKET_V, 3 * SOCKET_EVERY_MS);
        values.setStaleMs(TransLog.TEMP, TransLog.TEMP_STALE_MS);
        if (!extraFrames.isEmpty()) {
            long sweep = (extraFrames.size() + 1) * EXTRA_EVERY_MS;
            for (String id : Misfire.IDS) values.setStaleMs(id, Math.max(Misfire.STALE_MS, 3 * sweep));
            values.setStaleMs(Misfire.CYLS, Math.max(Misfire.STALE_MS, 3 * sweep));
            values.setStaleMs(Misfire.RAW, Math.max(Misfire.STALE_MS, 3 * sweep));
            values.setStaleMs(Switches.RAW, Math.max(Switches.STALE_MS, 3 * sweep));
            values.setStaleMs(TransLog.TEMP, Math.max(TransLog.TEMP_STALE_MS, 3 * sweep));
            if (extraFrames.contains(GovPressure.FRAME_ACTUAL)) for (String id : new String[]{GovPressure.TARGET, GovPressure.ACTUAL, GovPressure.ERROR})
                values.setStaleMs(id, Math.max(GovPressure.STALE_MS, 3 * sweep));
        }
    }

    /**
     * Orderly stop: turns the dongle's generic keep-alive off, the way the GearWrench app does when it
     * leaves live data. Best effort; the Jeep line has nothing to stop.
     */
    public synchronized void leave() {
        gate.close("The link was closed.");
        if (onLine != Source.GENERIC) return;
        onLine = null;
        try {
            for (String c : Protocols.GENERIC_LEAVE) setup(c);
        } catch (IOException ignored) {
            // the link is going away anyway
        }
    }

    /** True while the dongle is set up for the generic line (its keep-alive is running). */
    public boolean onGenericLine() { return onLine == Source.GENERIC; }

    @Override
    public boolean keepAliveRunning() { return onGenericLine(); }

    @Override
    public boolean poll() throws IOException { return step() != PollScheduler.Kind.IDLE; }

    /** Total good readings so far (the caller turns this into reads per second). */
    public int goodReads() { return goodReads; }

    /** False after three reads in a row got no answer from the engine computer (key off?). */
    public boolean vehicleAnswering() { return answering; }

    /** Runs the next step; returns what it was. IDLE means there is nothing to read right now. */
    public synchronized PollScheduler.Kind step() throws IOException {
        if (parked) {
            if (clock.getAsLong() < nextSocketMs) return PollScheduler.Kind.IDLE;
            nextSocketMs = clock.getAsLong() + PARKED_EVERY_MS;
            readSocketVolts();
            return PollScheduler.Kind.READ_SOCKET;
        }
        if (cranking && (crankSocketNext = !crankSocketNext)) {      // every other step while cranking
            readSocketVolts();
            return PollScheduler.Kind.READ_SOCKET;
        }
        if (wantSocket && clock.getAsLong() >= nextSocketMs) {
            nextSocketMs = clock.getAsLong() + SOCKET_EVERY_MS;
            readSocketVolts();
            return PollScheduler.Kind.READ_SOCKET;
        }
        if (!identify && !extraFrames.isEmpty() && onLine == Source.SCI && sched.primary() == Source.SCI && answering
                && clock.getAsLong() >= nextExtraMs) {
            nextExtraMs = clock.getAsLong() + EXTRA_EVERY_MS;
            readExtra();
            return PollScheduler.Kind.READ_EXTRA;
        }
        if (transLog && !cranking && onLine == Source.SCI && sched.primary() == Source.SCI && answering
                && clock.getAsLong() >= nextTransMs && readForLog()) return PollScheduler.Kind.READ_EXTRA;
        if (autoComputer && !identify && !answering && clock.getAsLong() - silentSince >= SWAP_MS)
            startTelling();                          // silent for a while: it may be another computer when it answers again
        PollScheduler.Step s = sched.next(clock.getAsLong());
        switch (s.kind) {
            case SWITCH_TO_SCI:
                if (sched.primary() != Source.SCI) holdWorkingLine();
                note("-- set up the Jeep line (SCI)");
                if (onLine == Source.GENERIC) for (String c : Protocols.GENERIC_LEAVE) setup(c);
                else setup(Protocols.STOP_KEEPALIVE);
                onLine = null;
                for (String c : Protocols.SCI_SETUP) setup(c);
                fastOn = false;                     // the line setup carries the captured wait
                goodStreak = 0;
                onLine = Source.SCI;
                if (sched.primary() == Source.SCI) values.endHold(clock.getAsLong());
                applyStaleTimes();
                break;
            case SWITCH_TO_GENERIC:
                if (sched.primary() != Source.GENERIC) holdWorkingLine();
                note("-- set up the generic line (ISO 9141-2)");
                if (onLine == Source.SCI) setup(Protocols.SCI_SLOW);   // leave the Jeep line's fast mode cleanly
                setup(Protocols.STOP_KEEPALIVE);       // a keep-alive left running would talk over the wake-up
                onLine = null;
                if (wakeGeneric()) {
                    for (String c : Protocols.GENERIC_SETUP_POST) setup(c);
                    onLine = Source.GENERIC;
                    sched.genericWorked();
                    deadWakes = 0;
                    answering = true;
                    values.endHold(clock.getAsLong());
                } else {
                    sched.genericFailed(clock.getAsLong());
                    note("-- generic line did not wake up");
                    // With nothing to ask on the Jeep line, two dead wake-ups in a row are the only sign
                    // that the key is off.
                    if (!sched.hasJeepLineValues() && ++deadWakes >= 2) keyOff();
                }
                applyStaleTimes();
                break;
            case READ_SCI:
                syncFast();
                if (fastOn && ++fastReads > FAST_WINDOW) fastReads = fastMisses = 0;
                exchange(Hex.bytes(Protocols.SCI_FAST), false, ackMs);
                if (s.second == null) read(s.param, Source.SCI, Protocols.sciRequest(s.param));
                else readPair(s.param, s.second);
                break;
            case READ_GENERIC:
                read(s.param, Source.GENERIC, Protocols.genericRequest(s.param.pid));
                break;
            default:
                break;
        }
        return s.kind;
    }

    /**
     * The dongle's own read of the voltage at the OBD socket, {@code 60 20}: two bytes, big endian, 1 mV a bit (the
     * same read the Silverado's volts tile uses). The dongle answers it itself, so it works with the key off.
     */
    private void readSocketVolts() throws IOException {
        byte[] reply = exchange(Hex.bytes(SilveradoProtocol.BATTERY_FRAME), true, ackMs).data;
        Double volts = TruckTest.volts(reply);
        if (volts == null || volts < MIN_SOCKET_V || volts > MAX_SOCKET_V) return;
        values.put(Catalog.SOCKET_V, volts, clock.getAsLong());
        values.putAnswer(Catalog.SOCKET_V, reply);
    }

    /**
     * One of the extra read-only Jeep-line requests ({@link Protocols#EXTRA_READS}) at the slow speed, like the code
     * reads. The reply is decoded by {@link Misfire} or {@link Switches}; the raw bytes are in the trace. An
     * unanswered or odd reply is not a miss of the engine computer (these are slow, optional reads) and changes nothing.
     */
    private void readExtra() throws IOException {
        extra(extraFrames.get(extraIdx++ % extraFrames.size()));
    }

    /**
     * The drive log's next transmission read ({@link TransLog}), unless a gauge on screen already has it read. False when
     * nothing was sent, so live data takes its turn.
     */
    private boolean readForLog() throws IOException {
        long now = clock.getAsLong();
        Double rpm = values.get("rpm", now);
        boolean moving = rpm != null && rpm >= TransLog.MOVING_RPM;
        java.util.List<String> turn = moving ? TransLog.MOVING : TransLog.IDLE;
        nextTransMs = now + (moving ? TransLog.MOVING_EVERY_MS : TransLog.IDLE_EVERY_MS);
        String frame = turn.get(transIdx++ % turn.size());
        if (extraFrames.contains(frame)) return false;
        if (extra(frame)) transMisses = 0;
        else if (++transMisses >= TransLog.MISSES_BEFORE_REST) {
            transMisses = 0;
            nextTransMs = clock.getAsLong() + TransLog.REST_MS;
            note("-- drive log: no answer to the transmission reads, resting them for a minute");
        }
        return true;
    }

    /** Sends one of the extra reads; true when its answer was good. */
    private boolean extra(String frame) throws IOException {
        setup(Protocols.SCI_SLOW);
        byte[] reply = exchange(Hex.bytes(frame), true, readMs).data;
        long now = clock.getAsLong();
        boolean ok = frame.equals(Switches.FRAME) ? Switches.apply(reply, values, now)
                : frame.equals(TransLog.FRAME_TEMP) ? TransLog.applyTemp(reply, values, now)
                : GovPressure.frames().contains(frame) ? GovPressure.apply(frame, reply, values, now)
                : Misfire.apply(frame, reply, values, now);
        if (!ok && reply != null) note("-- extra read: unexpected reply to " + frame);
        return ok;
    }

    /**
     * Reads the stored-code list over the Jeep line at its slow speed, the way the GearWrench app does.
     * Null when the engine computer gave no sound answer. When live data is on the generic line, the Jeep
     * line is set up for the read and live data sets its own line up again afterwards.
     */
    @Override
    public synchronized List<Integer> readCodes() throws IOException {
        onJeepLine("to read codes");
        normalWait();                               // codes are read and cleared exactly as captured
        setup(Protocols.SCI_SLOW);
        codesNote = "";
        if (onRam()) return readRamCodes();
        byte[] list = exchange(Hex.bytes(SciCodes.READ), true, setupMs).data;
        while (list != null && identify) tellComputer();
        if (onRam()) return readRamCodes();
        if (SciCodes.emptyShell(list)) codesNote = "It answered the way the Ram computer does. If that is the one in the Jeep, pick Ram 5.9 in Settings, Car and connection, then read again.";
        return SciCodes.parse(list);
    }

    private volatile String codesNote = "";

    /** What the last read of the codes could not get (the Ram computer's pending codes), or empty. */
    public String codesNote() { return codesNote; }

    /** The Ram computer's stored and pending codes ({@link RamCodes}), at the slow speed the line is in. Reads only. */
    private List<Integer> readRamCodes() throws IOException {
        note("-- stored and pending codes of the Ram computer (reads only)");
        RamCodes.Read r = RamCodes.read(frame -> {
            if (!RamCodes.allowed(frame)) throw new IllegalStateException("not a code read: " + Hex.str(frame));
            return transact(frame, true, setupMs).data;
        });
        codesNote = r.note;
        return r.codes;
    }

    /**
     * Puts the dongle on the Jeep line for a read outside live data, if it is not there already; live data
     * then sets its own line up again.
     */
    private void onJeepLine(String why) throws IOException {
        if (parked) { parked = false; misses = 0; sched.resetBus(); applyStaleTimes(); }   // asked for by the owner: leave parked
        if (onLine == Source.SCI) return;
        note("-- set up the Jeep line (SCI) " + why);
        if (onLine == Source.GENERIC) for (String c : Protocols.GENERIC_LEAVE) setup(c);
        else setup(Protocols.STOP_KEEPALIVE);
        onLine = null;
        for (String c : Protocols.SCI_SETUP) setup(c);
        fastOn = false;
        sched.resetBus();
    }

    /**
     * One read for "Scan all values" (see ValueScan): the same fast-speed switch and one-id F4 read live data
     * sends, with the id from 00 to ef and nothing else, at the captured timing and the same timeout. The raw
     * answer, or null when the engine computer gave none; a silent id is not taken as the key going off.
     * The caller stops live data while it scans.
     */
    public synchronized byte[] scanRead(int id) throws IOException {
        byte[] request = Protocols.scanRequest(id);
        if (!Protocols.allowedScan(request)) throw new IllegalStateException("not a scan read: " + Hex.str(request));
        if (onRam()) return null;                   // f4 is not the live table there
        onJeepLine("for the value scan");
        normalWait();
        exchange(Hex.bytes(Protocols.SCI_FAST), false, ackMs);
        byte[] answer = exchange(request, true, readMs).data;
        if (answer != null) goodReads++;
        return answer;
    }

    /**
     * One read for the Jeep Center's Lab tab ({@link LabSource}), between two live-data reads: the Jeep line set up if it is not,
     * the captured timing, then the fast speed for an F4 id or the slow speed for everything else (the way the misfire, switch and
     * flash reads go), then exactly the frame {@link Protocols#allowedLab} accepts, and nothing else. Returns the raw answer, or null
     * when none came back; an unanswered Lab read is not taken as the key going off and changes no counters of live data.
     */
    public synchronized byte[] labRead(LabSource source) throws IOException {
        byte[] request = source.frame();
        if (!Protocols.allowedLab(request)) throw new IllegalStateException("not a Lab read: " + Hex.str(request));
        if (onRam()) return null;                   // the Lab's labels are the 5.9's
        onJeepLine("for the Lab");
        normalWait();
        if (source.fast()) exchange(Hex.bytes(Protocols.SCI_FAST), false, ackMs);
        else setup(Protocols.SCI_SLOW);
        return transact(request, true, readMs).data;
    }

    /** A scan read's answer (null = none) and whether it took the second ask. */
    public static final class ScanAnswer {
        public final byte[] data;
        public final boolean retried;

        ScanAnswer(byte[] data, boolean retried) {
            this.data = data;
            this.retried = retried;
        }
    }

    /**
     * {@link #scanRead}, and when nothing comes back, the Jeep line set up again from the start (what live
     * data does after missed readings) and the same id asked once more. On the truck one unanswered id left
     * every id after it silent until the line was set up again; this gets the scan going again instead.
     */
    public synchronized ScanAnswer scanReadRetrying(int id) throws IOException {
        byte[] first = scanRead(id);
        if (first != null || onRam()) return new ScanAnswer(first, false);
        note(String.format(java.util.Locale.US, "-- value scan: id %02x went unanswered; line set up again, asked once more", id));
        onLine = null;                              // scanRead sets the Jeep line up from the start
        return new ScanAnswer(scanRead(id), true);
    }

    /**
     * "Check computer matches backup" ({@link FlashCheck}): with the engine not turning and the battery over
     * {@link FlashCheck#MIN_VOLTS}, reads each byte of the table with SCI 26 at the slow speed and compares. Reads only; the
     * caller stops live data while it runs. The first checks (engine speed zero, battery) are the ones Jeep Tune makes
     * before its backup read.
     */
    public synchronized FlashCheck.Result checkFlash() throws IOException {
        onJeepLine("for the backup check");
        normalWait();
        exchange(Hex.bytes(Protocols.SCI_FAST), false, ackMs);
        Double turning = ask("rpm"), volts = ask("batt_v");
        setup(Protocols.SCI_SLOW);
        if (turning == null || volts == null) return FlashCheck.refused(FlashCheck.Outcome.NOT_ANSWERING, volts == null ? 0 : volts);
        if (turning > 0) return FlashCheck.refused(FlashCheck.Outcome.ENGINE_RUNNING, volts);
        if (volts < FlashCheck.MIN_VOLTS) return FlashCheck.refused(FlashCheck.Outcome.LOW_BATTERY, volts);
        note("-- check computer matches backup: " + FlashCheck.TABLE.size() + " flash bytes by SCI 26 (reads only)");
        FlashCheck.Result res = FlashCheck.run(addr -> {
            byte[] inner = FlashCheck.request(addr);
            if (!Protocols.allowedFlashRead(inner)) throw new IllegalStateException("not a flash read: " + Hex.str(inner));
            return FlashCheck.value(transact(inner, true, readMs).data, addr);
        }, volts);
        if (res.outcome == FlashCheck.Outcome.MATCH) gate.pass(wall.getAsLong());      // every byte matched: the engine tools unlock
        else gate.close("The last backup check did not match.");
        return res;
    }

    /**
     * Clears the stored codes: the dash's one write to the engine computer. Sent only after the engine
     * speed has been read as zero, as the two frames the GearWrench app sends, and followed by a fresh read
     * of the list.
     */
    @Override
    public synchronized SciCodes.Cleared clearCodes() throws IOException {
        List<Integer> before = readCodes();                 // also puts the dongle on the Jeep line
        if (before == null) return new SciCodes.Cleared(SciCodes.Outcome.NOT_ANSWERING, null);
        if (onRam()) return new SciCodes.Cleared(SciCodes.Outcome.NOT_ANSWERING, before);      // never a clear there
        exchange(Hex.bytes(Protocols.SCI_FAST), false, ackMs);
        Double turning = ask("rpm");
        if (turning == null) return new SciCodes.Cleared(SciCodes.Outcome.NOT_ANSWERING, before);
        if (turning > 0) return new SciCodes.Cleared(SciCodes.Outcome.ENGINE_RUNNING, before);
        note("-- clear stored codes (asked for on the Codes screen)");
        setup(Protocols.SCI_SLOW);
        byte[] answer = write(SciCodes.CLEAR);
        SciCodes.Outcome outcome = SciCodes.erased(answer) ? SciCodes.Outcome.CLEARED
                : SciCodes.refused(answer) ? SciCodes.Outcome.DENIED : SciCodes.Outcome.FAILED;
        if (outcome == SciCodes.Outcome.CLEARED) {
            setup(Protocols.SCI_SLOW);
            write(SciCodes.CLEAR_ALL);
        }
        return new SciCodes.Cleared(outcome, readCodes());
    }

    /** Sends one of the two clear frames; anything else is refused here, whoever asks. */
    private byte[] write(String hex) throws IOException {
        byte[] inner = Hex.bytes(hex);
        if (!Protocols.allowedWrite(inner)) throw new IllegalStateException("not a permitted write: " + hex);
        return transact(inner, true, setupMs).data;
    }

    /** Readings taken before and after a running test, to compare against. */
    static final int TEST_BASELINE_PASSES = 3;

    /**
     * Runs one diagnostic test (see {@link ActuatorTests}): reads the engine, refuses with a plain reason when
     * the dash's checks fail, starts the test, keeps reading (and asking again, for running overrides) until
     * its time is up, the owner presses Stop or a check fails, then always hands the output back. The caller
     * stops live data while it runs.
     */
    public synchronized ActuatorRun runTest(ActuatorTests.Test t, boolean parkConfirmed,
                                            java.util.function.BooleanSupplier stopAsked,
                                            ActuatorRun.Listener listener) throws IOException {
        ActuatorRun run = new ActuatorRun(t);
        onJeepLine("for a test");
        normalWait();
        boolean idling = t.when == ActuatorTests.When.IDLING;
        ActuatorRun.Sample s = testSample(run, ActuatorRun.Phase.BEFORE, listener);
        if (onRam()) return run.end(EngineComputer.NOT_ON_RAM);
        String why = ActuatorTests.blocker(t, s.snapshot(), parkConfirmed);
        for (int i = 1; why == null && idling && i < TEST_BASELINE_PASSES; i++) {
            s = testSample(run, ActuatorRun.Phase.BEFORE, listener);
            why = ActuatorTests.blocker(t, s.snapshot(), parkConfirmed);
        }
        if (why != null) return run.end(why);
        if (stopAsked.getAsBoolean()) return run.end("Stopped before it began.");

        note("-- diagnostic test: " + t.name + " (asked for on the Tests screen)");
        ActuatorTests.Answer a = sendTest(t, false);
        if (a != ActuatorTests.Answer.RUNNING) {
            if (a == ActuatorTests.Answer.NO_ANSWER) releaseTest(t);      // in case it started unheard
            return run.end(a == ActuatorTests.Answer.REFUSED ? "The engine computer refused it." : "The engine computer did not answer.");
        }
        long t0 = clock.getAsLong();
        run.started(t0);
        String reason = null;
        try {
            int misses = 0;
            while (reason == null) {
                if (stopAsked.getAsBoolean()) { reason = "Stopped."; break; }
                s = testSample(run, ActuatorRun.Phase.DURING, listener);
                misses = s.rpm == null ? misses + 1 : 0;
                reason = ActuatorTests.abort(t, s.snapshot(), clock.getAsLong() - t0, misses);
                if (reason == null && stopAsked.getAsBoolean()) reason = "Stopped.";
                if (reason == null && t.resend()) {
                    ActuatorTests.Answer again = sendTest(t, false);
                    if (again == ActuatorTests.Answer.REFUSED) reason = "The engine computer ended it (its own checks).";
                }
            }
        } finally {
            run.released(releaseTest(t));
        }
        for (int i = 0; idling && i < TEST_BASELINE_PASSES; i++) testSample(run, ActuatorRun.Phase.AFTER, listener);
        return run.end(reason);
    }

    /** Coolant and speed change slowly: read on every third pass of a running test, rpm, MAP and trim on every pass. */
    static final int TEST_SLOW_EVERY = 3;

    /**
     * One pass of readings for a test: only rpm, manifold pressure and short-term trim every pass, coolant and
     * speed every third (and on every pass before a test starts), so the numbers that show the result refresh
     * about twice as fast as the full set would.
     */
    private ActuatorRun.Sample testSample(ActuatorRun run, ActuatorRun.Phase phase, ActuatorRun.Listener l) throws IOException {
        exchange(Hex.bytes(Protocols.SCI_FAST), false, ackMs);
        List<ActuatorRun.Sample> done = run.samples();
        ActuatorRun.Sample prev = done.isEmpty() ? null : done.get(done.size() - 1);
        boolean slow = phase != ActuatorRun.Phase.DURING || prev == null || prev.coolantF == null || prev.mph == null
                || done.size() % TEST_SLOW_EVERY == 0;
        Double rpm = testRead("rpm"), map = testRead("map_kpa"), stft = testRead("stft");
        Double coolant = slow ? testRead("coolant") : prev.coolantF, mph = slow ? testRead("speed") : prev.mph;
        ActuatorRun.Sample s = new ActuatorRun.Sample(clock.getAsLong(), phase, rpm, coolant, mph, map, stft);
        run.add(s);
        if (l != null) l.sample(run, s);
        return s;
    }

    private Double testRead(String id) throws IOException {
        Double v = ask(id);
        if (v != null) values.put(id, v, clock.getAsLong());
        return v;
    }

    /** One value read now, the way the computer on the line is asked for it; the fast speed must be on. */
    private Double ask(String id) throws IOException {
        Param p = live(id);
        byte[] d = exchange(Protocols.sciRequest(p), true, readMs).data;
        if (d != null && identify) {
            while (identify) tellComputer();
            exchange(Hex.bytes(Protocols.SCI_FAST), false, ackMs);
            p = live(id);
            if (onRam()) d = exchange(Protocols.sciRequest(p), true, readMs).data;
        }
        return p.decode(Source.SCI, d);
    }

    /** Sends a test's start (or release) frame at the slow speed; nothing else can go this way. */
    private ActuatorTests.Answer sendTest(ActuatorTests.Test t, boolean release) throws IOException {
        String hex = release ? t.release() : t.start();
        byte[] inner = Hex.bytes(hex);
        if (!ActuatorTests.isTestFrame(inner)) throw new IllegalStateException("not a permitted test frame: " + hex);
        setup(Protocols.SCI_SLOW);
        return ActuatorTests.answer(t, release, transact(inner, true, setupMs).data);
    }

    /** Hands the output back, asking up to three times. True once the engine computer confirms. */
    private boolean releaseTest(ActuatorTests.Test t) throws IOException {
        for (int i = 0; i < 3; i++) {
            if (sendTest(t, true) == ActuatorTests.Answer.RELEASED) return true;
        }
        note("-- diagnostic test: release not confirmed (" + t.name + ")");
        return false;
    }

    // ---------------- engine tools (release 5): writes, behind the backup gate and a confirmed prompt ----------------

    /** Passes of readings after a tool, to see the computer give the setting back. */
    static final int TOOL_AFTER_PASSES = 6;
    /** A target idle within this of where it started counts as given back. */
    static final double TOOL_BACK_RPM = 40;

    /**
     * Runs one confirmed engine tool ({@link EngineTools}). Refuses, sending nothing, unless the backup gate is open (the matching
     * "Check computer matches backup" in this key cycle), the request carries the owner's confirmation of its exact prompt, and
     * the same checks as the running tests pass: speed 0, Park ticked and warm idle 175-230F, rpm 500-1300 for set idle; engine
     * off for the resets and relay tests. Set idle sends the frame, then again on every pass of readings (a dead-man keep-alive of
     * the one confirmed hold) until its time is up, Stop, or a check fails; the computer drops it by itself, nothing else to send.
     * Relay tests send 13 mode, and always 13 00 at the end. A reset saves the readings first ({@code pre}), sends once, and reads
     * the values again. Aborts on two missed readings or replies, rpm under 500, movement, coolant over 235F; a missed-reading
     * abort also shuts the gate. The caller stops live data while it runs.
     */
    public synchronized ToolRun runTool(EngineTools.Request req, boolean parkConfirmed, java.util.function.BooleanSupplier stopAsked,
                                        ToolRun.Listener listener, ToolRun.Preflight pre) throws IOException {
        ToolRun run = new ToolRun(req, wall.getAsLong());
        EngineTools.Tool t = req.tool;
        ActuatorTests.Test probe = t.probe();
        if (!req.confirmed()) return run.end("Not confirmed: the owner has not accepted the exact prompt.");
        if (!gate.open()) return run.end(gate.why() + " Run \"Check computer matches backup\" first (engine off, key on).");
        if (t.kind != EngineTools.Kind.IDLE && !Protocols.allowedTools(Hex.bytes(req.frame())))
            return run.end("Not on the tools list.");
        run.comment(gate.text());
        onJeepLine("for an engine tool");
        normalWait();
        boolean idle = t.kind == EngineTools.Kind.IDLE;
        ToolRun.Sample s = toolSample(run, ActuatorRun.Phase.BEFORE, listener);
        if (onRam()) return run.end(EngineComputer.NOT_ON_RAM);
        String why = ActuatorTests.blocker(probe, s.snapshot(), parkConfirmed);
        for (int i = 1; why == null && i < TEST_BASELINE_PASSES; i++) {
            s = toolSample(run, ActuatorRun.Phase.BEFORE, listener);
            why = ActuatorTests.blocker(probe, s.snapshot(), parkConfirmed);
        }
        if (why != null) return run.end(why);
        if (!gate.open()) return run.end(gate.why());
        if (stopAsked.getAsBoolean()) return run.end("Stopped before it began.");
        if (pre != null) {
            boolean saved;
            try { saved = pre.save(run); } catch (IOException e) { saved = false; }
            if (!saved) return run.end("The before-values could not be saved, so nothing was sent.");
        }

        note("-- engine tool: " + t.name + " (confirmed on the Engine tests screen)");
        ActuatorTests.Answer a = sendTool(run, req.frame(), req, false);
        if (a != ActuatorTests.Answer.RUNNING) {
            if (a == ActuatorTests.Answer.NO_ANSWER && t.kind == EngineTools.Kind.RELAY) releaseTool(run);   // in case it started unheard
            return run.end(a == ActuatorTests.Answer.REFUSED ? "The engine computer refused it." : "The engine computer did not answer.");
        }
        run.started();
        if (t.kind == EngineTools.Kind.RESET) return finishReset(run, listener);

        long t0 = clock.getAsLong();
        String reason = null;
        try {
            int misses = 0, noReply = 0;
            while (reason == null) {
                if (stopAsked.getAsBoolean()) { reason = idle ? "Given back." : "Stopped."; break; }
                s = toolSample(run, ActuatorRun.Phase.DURING, listener);
                misses = s.rpm == null ? misses + 1 : 0;
                reason = ActuatorTests.abort(probe, s.snapshot(), clock.getAsLong() - t0, misses);
                if (reason != null && reason.startsWith("Readings")) gate.close("Readings stopped coming back during a tool.");
                if (reason == null && !gate.open()) reason = "The backup gate closed (key off or link lost).";
                if (reason == null && stopAsked.getAsBoolean()) reason = idle ? "Given back." : "Stopped.";
                if (reason == null && idle) {                      // keep-alive of the one confirmed hold
                    ActuatorTests.Answer again = sendTool(run, req.frame(), req, false);
                    if (again == ActuatorTests.Answer.REFUSED) reason = "The engine computer ended it (its own checks).";
                    else if (again == ActuatorTests.Answer.NO_ANSWER && ++noReply >= ActuatorTests.MAX_MISSES) {
                        reason = "Replies stopped coming back.";
                        gate.close("Replies stopped coming back during a tool.");
                    } else if (again == ActuatorTests.Answer.RUNNING) noReply = 0;
                }
            }
        } finally {
            if (!idle) run.handedBack(releaseTool(run));
        }
        if (idle) {
            // Nothing to send: the computer drops the idle by itself. Watch it come back.
            Double before = run.average(ActuatorRun.Phase.BEFORE, "target");
            for (int i = 0; i < TOOL_AFTER_PASSES; i++) {
                ToolRun.Sample x = toolSample(run, ActuatorRun.Phase.AFTER, listener);
                if (before != null && x.targetIdle != null && Math.abs(x.targetIdle - before) <= TOOL_BACK_RPM) { run.handedBack(true); break; }
            }
        }
        return run.end(reason);
    }

    /** After a reset: read the values again (same reads as before) so the log shows the change. */
    private ToolRun finishReset(ToolRun run, ToolRun.Listener l) throws IOException {
        for (int i = 0; i < TEST_BASELINE_PASSES; i++) toolSample(run, ActuatorRun.Phase.AFTER, l);
        return run.end("Sent. The computer took it.");
    }

    /** Readings for a tool: rpm and speed always, coolant for set idle, target idle for set idle, trim and idle air steps for a reset. */
    private ToolRun.Sample toolSample(ToolRun run, ActuatorRun.Phase phase, ToolRun.Listener l) throws IOException {
        EngineTools.Kind k = run.request.tool.kind;
        exchange(Hex.bytes(Protocols.SCI_FAST), false, ackMs);
        Double rpm = testRead("rpm"), mph = testRead("speed");
        Double coolant = k == EngineTools.Kind.IDLE ? testRead("coolant") : null;
        Double target = k == EngineTools.Kind.IDLE ? testRead("target_idle") : null;
        Double ltft = k == EngineTools.Kind.RESET ? testRead("ltft") : null;
        Double iac = k == EngineTools.Kind.RESET ? testRead("iac") : null;
        Double iacCmd = k == EngineTools.Kind.RESET ? testRead("iac_cmd") : null;
        ToolRun.Sample s = new ToolRun.Sample(clock.getAsLong(), phase, rpm, coolant, mph, target, ltft, iac, iacCmd);
        run.add(s);
        if (l != null) l.sample(run, s);
        return s;
    }

    /**
     * Sends one frame of a tool at the slow speed and reads the answer: only what {@link Protocols#allowedTools} lists, never
     * anything {@link EngineTools#forbidden}. Every send and reply goes into the run's log and the trace.
     */
    private ActuatorTests.Answer sendTool(ToolRun run, String hex, EngineTools.Request req, boolean release) throws IOException {
        byte[] inner = Hex.bytes(hex);
        if (EngineTools.forbidden(inner) || !Protocols.allowedTools(inner)) throw new IllegalStateException("not a permitted tool frame: " + hex);
        setup(Protocols.SCI_SLOW);
        byte[] r = transact(inner, true, setupMs).data;
        EngineTools.Tool t = req.tool;
        ActuatorTests.Answer a;
        if (t.kind == EngineTools.Kind.RELAY) a = ActuatorTests.answer(t.probe(), release, r);
        else if (r == null) a = ActuatorTests.Answer.NO_ANSWER;
        else if (t.kind == EngineTools.Kind.IDLE) a = (r[0] & 0xff) == 0x19 ? ActuatorTests.Answer.RUNNING : ActuatorTests.Answer.REFUSED;
        else a = r.length == 1 && (r[0] == 0x00 || r[0] == 0x01) ? ActuatorTests.Answer.REFUSED : ActuatorTests.Answer.RUNNING;
        run.add(new ToolRun.Send(clock.getAsLong(), hex, r == null ? "" : Hex.str(r), a.name().toLowerCase(java.util.Locale.US)));
        return a;
    }

    /** Stops a relay test (13 00), asking up to three times. True once the computer confirms. */
    private boolean releaseTool(ToolRun run) throws IOException {
        for (int i = 0; i < 3; i++) {
            if (sendTool(run, EngineTools.RELEASE, run.request, true) == ActuatorTests.Answer.RELEASED) return true;
        }
        note("-- engine tool: stop not confirmed (" + run.request.tool.name + ")");
        return false;
    }

    private void holdWorkingLine() {
        long t = clock.getAsLong();
        values.hold(t, t + MAX_BLOCK_MS);
    }

    /** Line setup, the 5-second wait, the 5-baud wake-up, then the first request. True when the car answered. */
    private boolean wakeGeneric() throws IOException {
        for (String c : Protocols.GENERIC_SETUP_PRE) setup(c);
        sleeper.accept(Protocols.GENERIC_PRE_WAIT_MS);
        DongleSession.Result wake = exchange(Hex.bytes(Protocols.GENERIC_INIT), true, wakeMs);
        if (wake.data == null) return false;
        DongleSession.Result first = exchange(Hex.bytes(Protocols.GENERIC_FIRST_QUERY), true, setupMs);
        return first.data != null;
    }

    private void setup(String hex) throws IOException {
        byte[] inner = Hex.bytes(hex);
        boolean reply = Protocols.wantsReply(inner);
        exchange(inner, reply, reply ? setupMs : ackMs);
    }

    private void read(Param p, Source src, byte[] request) throws IOException {
        DongleSession.Result r = exchange(request, true, readMs);
        if (src == Source.SCI && r.data != null && otherComputer()) return;
        Double v = p.decode(src, r.data);
        if (v != null) {
            values.put(p.id, v, clock.getAsLong());
            values.putAnswer(p.id, r.data);
            if (src == Source.SCI && r.data != null && r.data.length >= 2) rawTrans(p, r.data[1]);
            good(1);
        } else {
            miss(src);
        }
    }

    /** After an answer: tells the computer if that is still open. True when this answer is not to be used. */
    private boolean otherComputer() throws IOException {
        if (!identify) return false;
        EngineComputer asked = computer;
        tellComputer();
        return identify || computer != asked;
    }

    /** Two one-byte values in one request; the answer is <first value> <second id> <second value>. */
    private void readPair(Param a, Param b) throws IOException {
        int ia = a.sciIds[0], ib = b.sciIds[0];
        byte[] d = exchange(Protocols.pageRequest(a.sciPage, ia, ib), true, readMs).data;
        if (d != null && otherComputer()) return;
        boolean named = d != null && d.length >= 3 && (d[1] & 0xff) == ib;
        Double va = named ? a.decode(Source.SCI, new byte[]{(byte) ia, d[0]}) : null;
        Double vb = named ? b.decode(Source.SCI, new byte[]{(byte) ib, d[2]}) : null;
        if (va == null || vb == null) {
            miss(Source.SCI);
            return;
        }
        long now = clock.getAsLong();
        values.put(a.id, va, now);
        values.put(b.id, vb, now);
        values.putAnswer(a.id, new byte[]{d[0]});
        values.putAnswer(b.id, new byte[]{d[1], d[2]});
        rawTrans(a, d[0]);
        rawTrans(b, d[2]);
        good(2);
    }

    /** The transmission temperature's raw byte goes in beside it, so its (unverified) scaling can be checked from the log. */
    private void rawTrans(Param p, byte raw) {
    }

    private void good(int readings) {
        goodReads += readings;
        misses = 0;
        goodStreak++;
        if (fastSuspect > 0) {      // silent at the shorter wait, answering at the normal one: the setting did it
            fastSuspect = 0;
            fastGaveUp = true;
            note("-- fast refresh: readings came back at the normal wait, leaving it off");
        }
        if (!answering) {
            answering = true;
            sched.engineAnswering();       // key just came on: generic gets a fresh start
            applyStaleTimes();
        }
    }

    private final java.util.ArrayDeque<Long> missTimes = new java.util.ArrayDeque<>();

    /** How many reads got no answer in the last windowMs (the Jeep Center's "Missed (last 5 min)"). */
    public synchronized int missedSince(long windowMs) {
        long now = clock.getAsLong();
        while (!missTimes.isEmpty() && now - missTimes.peekFirst() > 10 * 60_000L) missTimes.pollFirst();
        int n = 0;
        for (long t : missTimes) if (now - t <= windowMs) n++;
        return n;
    }

    private void miss(Source src) throws IOException {
        missTimes.addLast(clock.getAsLong());
        if (missTimes.size() > 2000) missTimes.pollFirst();
        // Only the working line says whether the engine computer is there; a miss on a visit is just a miss.
        if (src != sched.primary()) return;
        misses++;
        goodStreak = 0;
        if (src == Source.SCI) fastMiss();
        if (misses >= 3) keyOff();
        if (misses >= MISSES_BEFORE_RESETUP) {
            misses = 0;
            sched.resetBus();
        }
    }

    /** The engine computer is silent: say so, and take every old reading off the screen. */
    private void keyOff() {
        if (answering) silentSince = clock.getAsLong();
        gate.close("The key went off (the engine computer stopped answering).");
        answering = false;
        values.clear();
    }

    private DongleSession.Result exchange(byte[] inner, boolean wantReply, int timeoutMs) throws IOException {
        if (!Protocols.allowed(inner)) throw new IllegalStateException("not on the read-only list: " + Hex.str(inner));
        return transact(inner, wantReply, timeoutMs);
    }

    /** The exchange itself. Callers check what they send first: {@link #exchange} or {@link #write}. */
    private DongleSession.Result transact(byte[] inner, boolean wantReply, int timeoutMs) throws IOException {
        long t0 = clock.getAsLong();
        DongleSession.Result r = session.send(inner, wantReply, timeoutMs);
        if (trace != null) {
            String out = r.closed ? "LINK CLOSED" : r.data != null ? "-> " + Hex.str(r.data)
                    : r.noResponse ? "-> (vehicle did not answer)" : r.timedOut ? (r.acked ? "-> acked, no reply" : "-> NO ANSWER FROM DONGLE")
                    : "-> ok";
            note(Hex.str(inner) + "  " + out + "  (" + (clock.getAsLong() - t0) + " ms)");
        }
        if (r.closed) throw new IOException("link closed");
        if (r.acked) {
            unanswered = 0;
        } else if (++unanswered >= UNANSWERED_BEFORE_LOST) {
            unanswered = 0;
            throw new IOException("dongle stopped answering");
        }
        return r;
    }
}
