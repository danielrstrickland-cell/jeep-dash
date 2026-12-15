package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * Injector duty and fuel flow worked out from real readings (Jeep only): the injector pulse width ({@code F4 27 28}, in ms)
 * and the engine speed. The 5.9 is fired sequentially: each injector squirts once every two turns, so
 * <pre>duty % = pulse ms x rpm / 1200</pre>
 * (pulses a second = rpm / 120, each ms / 1000 of a second long). Fuel flow is every injector open that share of the time:
 * <pre>lb/h = 8 x injector flow x duty</pre>
 * with the factory spec for the 5.9's stock injectors, 24 lb/h at 49 psi fuel pressure (the owner's fuel-pressure spec,
 * about 49). That is a spec figure, not a measured one, so this "injector spec" flow is offered next to the fill-up
 * calibrated flow ({@link FuelUse}, which multiplies the same sum by its calibration factor) and does not replace it.
 */
public final class InjectorFlow {
    private InjectorFlow() { }

    public static final String DUTY = "inj_duty", GPH = "inj_gph";
    /** Factory flow of one stock 5.9 injector, lb/h at 49 psi (same as {@link FuelUse}'s starting figure). */
    public static final double INJECTOR_LB_H = FuelUse.JEEP_INJECTOR_LB_H;
    public static final int INJECTORS = FuelUse.JEEP_INJECTORS;
    /** Over 100 % is not possible; a reading that gives more is a misread. */
    public static final double MAX_DUTY = 100;

    /** Injector open time as a percent of the time; null when a reading is missing or the figure is impossible. */
    public static Double dutyPct(Double injMs, Double rpm) {
        if (injMs == null || rpm == null || injMs < 0 || rpm < 0) return null;
        double d = injMs * rpm / 1200.0;
        return d > MAX_DUTY ? null : d;
    }

    /** Fuel flow in gallons an hour at the factory injector spec. */
    public static Double gallonsPerHour(Double dutyPct) {
        return dutyPct == null ? null : INJECTORS * INJECTOR_LB_H * (dutyPct / 100.0) / FuelUse.LB_PER_GAL;
    }

    /** Puts both values in from the live readings (or takes them off when a reading is missing). */
    public static void publish(LiveValues v, long now) {
        Double duty = dutyPct(v.get("inj_ms", now), v.get("rpm", now));
        if (duty == null) { v.remove(DUTY); v.remove(GPH); return; }
        v.put(DUTY, duty, now);
        v.put(GPH, gallonsPerHour(duty), now);
    }

    public static String describe(double duty) { return String.format(Locale.US, "%.1f %%", duty); }
}
