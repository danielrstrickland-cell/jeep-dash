package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * Miles to the next oil change, counted from the car's own road speed (the dash has no odometer reading).
 * The owner taps "oil changed" to start again and picks the interval. Kept as one line ("v1 miles interval")
 * so it survives restarts; fed by the link service's ticker.
 */
public final class ServiceCountdown {
    public static final String GAUGE = "oil_due";
    public static final int[] INTERVALS = {3000, 5000, 7500, 10000};
    static final int DEFAULT_INTERVAL = 5000;

    private double miles;
    private int interval = DEFAULT_INTERVAL;

    public static ServiceCountdown parse(String s) {
        ServiceCountdown c = new ServiceCountdown();
        if (s == null) return c;
        String[] f = s.trim().split(" ");
        try {
            if (f.length == 3 && "v1".equals(f[0])) {
                double m = Double.parseDouble(f[1]);
                int i = Integer.parseInt(f[2]);
                if (m >= 0 && m < 1e6) c.miles = m;
                if (i >= 500 && i <= 50000) c.interval = i;
            }
        } catch (NumberFormatException e) {
            // a damaged line starts the count again
        }
        return c;
    }

    public synchronized String format() { return String.format(Locale.US, "v1 %.3f %d", miles, interval); }

    /** Adds the distance covered at mph for dtSec; returns true when a tenth of a mile has gone by (time to save). */
    public synchronized boolean add(double mph, double dtSec) {
        if (!(mph > 0.5) || !(dtSec > 0) || dtSec > 5 || mph > 250) return false;
        double before = miles;
        miles += mph * dtSec / 3600.0;
        return Math.floor(before * 10) != Math.floor(miles * 10);
    }

    public synchronized double milesLeft() { return interval - miles; }

    public synchronized int interval() { return interval; }

    public synchronized void oilChanged() { miles = 0; }

    public synchronized void setInterval(int miles) { if (miles >= 500 && miles <= 50000) interval = miles; }

    public synchronized String label() {
        double left = milesLeft();
        return left >= 0 ? String.format(Locale.US, "Oil change due in %,d mi (every %,d)", Math.round(left), interval)
                : String.format(Locale.US, "Oil change %,d mi overdue (every %,d)", Math.round(-left), interval);
    }
}
