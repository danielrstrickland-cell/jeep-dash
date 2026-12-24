package com.strickland.jeepdash.core;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The Cayenne's health watches and timers, worked out from readings the engine computer already gives:
 * - boost check: on a pull, how far boost stays under its target (a leak, a diverter valve, a wastegate);
 * - cam gap: the two banks' camshaft angles at warm idle, apart by more than they should be (an adjuster or
 *   a chain wearing);
 * - bank gap: fuel trim of bank 1 minus bank 2 at warm idle (one bank leaner: a leak on that side);
 * - oil warm-up: share of the way to 175 °F, so full boost waits for warm oil;
 * - turbo cool-down: seconds to idle before shutting off, built up by boost and run down by idling;
 * - 60-130 and the quarter mile with its trap speed, and power estimated from air flow.
 * Thresholds are deliberately wide: a notice is something worth checking, never a diagnosis. Fed by the
 * link service's ticker (about ten times a second), so every method is synchronized.
 */
public final class CayenneWatch {
    public static final String BOOST_SHORT = "boost_short", CAM_GAP = "cam_gap", BANK_GAP = "bank_gap",
            WARMUP = "warmup", COOLDOWN = "cooldown", SIXTY_130 = "sixty_130", QUARTER = "quarter",
            QUARTER_MPH = "quarter_mph", HP = "hp_est";
    public static final String[] OUTPUTS = {BOOST_SHORT, CAM_GAP, BANK_GAP, WARMUP, COOLDOWN, SIXTY_130, QUARTER, QUARTER_MPH, HP};

    /** Oil this warm before full boost. */
    public static final double OIL_WARM_F = 175;
    /** On boost: target above this, engine above this. */
    static final double ON_BOOST_PSI = 5, ON_BOOST_RPM = 2800;
    /** Short of target by this much for this long counts as one short pull; two short pulls in a drive give a notice. */
    static final double SHORT_PSI = 3;
    static final long SHORT_MS = 1500;
    static final int SHORT_PULLS = 2;
    /** Warm idle: engine speed under this, standing, oil warm. */
    static final double IDLE_RPM = 1000;
    static final double CAM_GAP_DEG = 6, BANK_GAP_PCT = 10;
    /** Warm idle this long before the cam and bank checks say anything. */
    static final long IDLE_SETTLE_MS = 20_000;
    /** Cool-down: each second on boost adds this many seconds, up to the cap; idling takes a second a second. */
    static final double COOL_PER_BOOST_S = 4, COOL_MAX_S = 120;
    /** Power from air flow: about 10 hp per pound of air a minute, a rule of thumb for petrol engines. */
    static final double HP_PER_LB_MIN = 10;
    static final double DROP_MPH = 3, QUARTER_FT = 1320, RUN_LIMIT_S = 30;

    private long last = -1;
    // boost
    private long shortSince = -1;
    private boolean pullShort, onBoostBefore;
    private double worstShort, pullWorst;
    private int shortPulls;
    // idle checks
    private long idleSince = -1;
    private double camGap = Double.NaN, bankGap = Double.NaN;
    // cool-down
    private double cool;
    // 60-130
    private boolean r60, armed60;
    private double t60, peak60, last60Mph = Double.NaN, lastT;
    private Double sixty130;
    // quarter
    private long stoppedSince = -1;
    private boolean rQ;
    private double tQ, feet, peakQ;
    private Double quarter, trap;
    private Double hp;
    private final Set<String> dismissed = new LinkedHashSet<>();
    private boolean warmOilNoted;
    private Double oilFrac;

    /** What the watches read on the Cayenne: the boost pair always, the idle checks' values at warm idle. */
    public static Set<String> withInputs(Set<String> ids, boolean stoppedWarm) {
        Set<String> out = new LinkedHashSet<>(ids);
        out.add("speed");
        out.add("rpm");
        out.add("oil_temp");
        out.add("boost_c");
        out.add("boost_set");
        out.add("baro");                  // the target is an absolute pressure: outside air pressure is taken off it
        out.add("coolant");               // the drive report's warm-up times and cold-start figures
        out.add("trim_1");
        out.add("trim_2");
        if (stoppedWarm) {
            out.add("cam_r");
            out.add("cam_l");
            out.add("trim_1");
            out.add("trim_2");
        }
        if (ids.contains(HP)) out.add("maf");
        return out;
    }

    private static Double fresh(LiveValues v, String id, long now) { return v.get(id, now); }

    /** One tick: reads the latest values and puts the watches' figures back. */
    public synchronized void tick(LiveValues v, long now) {
        double dt = last < 0 ? 0 : Math.min(0.5, (now - last) / 1000.0);
        last = now;
        Double mph = fresh(v, "speed", now), rpm = fresh(v, "rpm", now), oil = fresh(v, "oil_temp", now);
        Double boost = fresh(v, "boost_c", now), absTarget = fresh(v, "boost_set", now), baro = fresh(v, "baro", now);
        // the engine computer's boost target is an absolute pressure (1000 mbar = 14.5 psi at idle), the combined boost is
        // above outside air: take the outside air pressure off the target so both are on the same scale; without it, no check
        Double target = absTarget == null || baro == null ? null : absTarget - baro;

        // oil warm-up
        oilFrac = oil == null ? null : Math.max(0, Math.min(1, (oil - 60) / (OIL_WARM_F - 60)));

        // boost check: only while asking for real boost
        boolean onBoost = target != null && boost != null && rpm != null && target > ON_BOOST_PSI && rpm > ON_BOOST_RPM;
        if (onBoost) {
            double gap = target - boost;
            pullWorst = Math.max(pullWorst, gap);
            if (gap > SHORT_PSI) {
                if (shortSince < 0) shortSince = now;
                if (now - shortSince >= SHORT_MS) pullShort = true;
            } else shortSince = -1;
            cool = Math.min(COOL_MAX_S, cool + dt * COOL_PER_BOOST_S);
        } else {
            if (onBoostBefore) {                 // a pull just ended
                worstShort = Math.max(0, pullWorst);
                if (pullShort) shortPulls++;
                pullShort = false;
                pullWorst = 0;
            }
            shortSince = -1;
            boolean idling = mph != null && mph < 1 && rpm != null && rpm < IDLE_RPM;
            if (idling) cool = Math.max(0, cool - dt);
            else if (mph != null && mph < 35) cool = Math.max(0, cool - dt * 0.5);   // gentle driving cools it too
        }
        onBoostBefore = onBoost;

        // warm idle: the banks against each other
        boolean warmIdle = mph != null && mph < 1 && rpm != null && rpm < IDLE_RPM && rpm > 400 && oil != null && oil >= OIL_WARM_F - 15;
        if (warmIdle) {
            if (idleSince < 0) idleSince = now;
            if (now - idleSince >= IDLE_SETTLE_MS) {
                Double cr = fresh(v, "cam_r", now), cl = fresh(v, "cam_l", now), t1 = fresh(v, "trim_1", now), t2 = fresh(v, "trim_2", now);
                if (cr != null && cl != null) camGap = ease(camGap, Math.abs(cr - cl), dt, 5);
                if (t1 != null && t2 != null) bankGap = ease(bankGap, t1 - t2, dt, 5);
            }
        } else idleSince = -1;

        // 60-130: armed below 58, timed from 60 to 130 while the speed keeps climbing
        if (mph != null) {
            double t = now / 1000.0;
            if (mph < 58) { armed60 = true; r60 = false; }
            if (armed60 && !r60 && !Double.isNaN(last60Mph) && last60Mph < 60 && mph >= 60) {
                t60 = cross(lastT, last60Mph, t, mph, 60);
                r60 = true;
                armed60 = false;
                peak60 = mph;
            }
            if (r60) {
                peak60 = Math.max(peak60, mph);
                if (mph < peak60 - DROP_MPH || t - t60 > RUN_LIMIT_S) r60 = false;
                else if (mph >= 130) {
                    sixty130 = cross(lastT, last60Mph, t, mph, 130) - t60;
                    r60 = false;
                }
            }
            // quarter mile: from a stop, distance from speed
            if (mph < 1) {
                if (stoppedSince < 0) stoppedSince = now;
                rQ = false;
            } else {
                if (!rQ && stoppedSince >= 0 && now - stoppedSince >= 1000 && !Double.isNaN(last60Mph) && last60Mph < 1) {
                    rQ = true;
                    tQ = lastT;
                    feet = 0;
                    peakQ = mph;
                }
                stoppedSince = -1;
                if (rQ) {
                    double prev = Double.isNaN(last60Mph) ? mph : last60Mph;
                    feet += (prev + mph) / 2 * 5280 / 3600 * (t - lastT);
                    peakQ = Math.max(peakQ, mph);
                    if (mph < peakQ - DROP_MPH || t - tQ > RUN_LIMIT_S) rQ = false;
                    else if (feet >= QUARTER_FT) {
                        quarter = t - tQ;
                        trap = mph;
                        rQ = false;
                    }
                }
            }
            last60Mph = mph;
            lastT = t;
        }

        Double maf = fresh(v, "maf", now);
        hp = maf == null ? null : maf / 60.0 * HP_PER_LB_MIN;

        put(v, BOOST_SHORT, onBoost ? Math.max(0, target - boost) : worstShort, now);
        put(v, CAM_GAP, Double.isNaN(camGap) ? null : camGap, now);
        put(v, BANK_GAP, Double.isNaN(bankGap) ? null : bankGap, now);
        put(v, WARMUP, oilFrac == null ? null : oilFrac * 100, now);
        put(v, COOLDOWN, cool, now);
        put(v, SIXTY_130, sixty130, now);
        put(v, QUARTER, quarter, now);
        put(v, QUARTER_MPH, trap, now);
        put(v, HP, hp, now);
    }

    private static void put(LiveValues v, String id, Double x, long now) { if (x != null) v.put(id, x, now); }

    private static double ease(double was, double now, double dt, double tauS) {
        if (Double.isNaN(was)) return now;
        return was + (now - was) * (1 - Math.exp(-dt / tauS));
    }

    /** Time at which a straight line from (t0, a) to (t1, b) crosses mark. */
    private static double cross(double t0, double a, double t1, double b, double mark) {
        if (b == a) return t1;
        return t0 + (t1 - t0) * (mark - a) / (b - a);
    }

    /** A new drive: counts and dismissals start again (the timers' last results stay). */
    public synchronized void newDrive() {
        shortPulls = 0;
        worstShort = 0;
        camGap = Double.NaN;
        bankGap = Double.NaN;
        dismissed.clear();
    }

    public synchronized double coolDownSeconds() { return cool; }

    public synchronized Double oilWarmShare() { return oilFrac; }

    /** The most useful line for the dash's notice bar now, or null: cool-down when parked, then the checks. */
    public synchronized String notice(Double mph) {
        if (mph != null && mph < 1 && cool >= 5 && !dismissed.contains(COOLDOWN))
            return "Turbo cool-down: idle " + Math.round(cool) + " s more before shutting off";
        if (shortPulls >= SHORT_PULLS && !dismissed.contains(BOOST_SHORT))
            return "Boost fell " + Math.round(worstShort) + " psi short of target on " + shortPulls
                    + " pulls: worth checking for a boost leak, diverter valves or wastegates";
        if (!Double.isNaN(camGap) && camGap > CAM_GAP_DEG && !dismissed.contains(CAM_GAP))
            return String.format(java.util.Locale.US, "Camshafts %.0f° apart between banks at idle: worth checking the cam adjusters and chains", camGap);
        if (!Double.isNaN(bankGap) && Math.abs(bankGap) > BANK_GAP_PCT && !dismissed.contains(BANK_GAP))
            return String.format(java.util.Locale.US, "Bank %d is adding %.0f%% more fuel than bank %d at idle: often a vacuum leak on that side",
                    bankGap > 0 ? 1 : 2, Math.abs(bankGap), bankGap > 0 ? 2 : 1);
        return null;
    }

    /** Hides the notice now shown until the next drive. */
    public synchronized void dismiss(Double mph) {
        if (mph != null && mph < 1 && cool >= 5 && !dismissed.contains(COOLDOWN)) { dismissed.add(COOLDOWN); return; }
        if (shortPulls >= SHORT_PULLS && !dismissed.contains(BOOST_SHORT)) { dismissed.add(BOOST_SHORT); return; }
        if (!Double.isNaN(camGap) && camGap > CAM_GAP_DEG && !dismissed.contains(CAM_GAP)) { dismissed.add(CAM_GAP); return; }
        dismissed.add(BANK_GAP);
    }
}
