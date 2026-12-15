package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/** Glue for Commute learning: trips to stretches to an analysis for one direction and one kind of day, and the table of ways. */
public final class Commute {
    private Commute() { }

    public static final int MAX_WAYS = 5;

    /** One direction's trips cut into stretches (the slow part: map matching), kept so a weekday/weekend switch is instant. */
    public static final class Cut {
        public final CommuteStats.Book book = new CommuteStats.Book();
        public final List<CommuteStats.TripRun> runs = new ArrayList<>();
    }

    public static Cut cut(List<CommuteTrips.Trip> trips, RoadMap map) {
        Cut c = new Cut();
        for (CommuteTrips.Trip t : trips) {
            List<CommuteStretches.Stretch> s = CommuteStretches.cut(CommuteStretches.Path.of(t), map);
            if (s.isEmpty()) continue;
            c.runs.add(new CommuteStats.TripRun(t, s, c.book));
        }
        return c;
    }

    public static CommuteStats.Analysis analyze(Cut c, boolean weekday, TimeZone tz) {
        List<CommuteStats.TripRun> pick = new ArrayList<>();
        for (CommuteStats.TripRun r : c.runs) if (r.trip.weekday(tz) == weekday) pick.add(r);
        return CommuteStats.analyze(pick, c.book, tz);
    }

    /** Weekdays unless there are fewer than 5 weekday trips and at least 5 on weekends. */
    public static boolean defaultWeekday(Cut c, TimeZone tz) {
        int wd = 0, we = 0;
        for (CommuteStats.TripRun r : c.runs) if (r.trip.weekday(tz)) wd++; else we++;
        return !(wd < CommuteTips.MIN_TRIPS && we >= CommuteTips.MIN_TRIPS);
    }

    /** The table: the usual way, other ways he has driven (3+ trips, or any, labelled by count), then the router's, fastest first among those. */
    public static List<CommuteAlt.Way> ways(CommuteStats.Analysis a, List<CommuteAlt.Alt> alts) {
        List<CommuteAlt.Way> out = new ArrayList<>();
        if (a.usual == null) return out;
        out.add(CommuteAlt.measured(a, a.usual));
        List<CommuteAlt.Way> rest = new ArrayList<>();
        for (CommuteStats.Route r : a.routes) if (r != a.usual && r.n() >= 2) rest.add(CommuteAlt.measured(a, r));
        if (alts != null) for (CommuteAlt.Alt alt : alts) {
            CommuteAlt.Way w = CommuteAlt.evaluate(a, alt);
            if (w != null) rest.add(w);
        }
        rest.sort((x, y) -> Double.compare(x.minutes, y.minutes));
        for (CommuteAlt.Way w : rest) if (out.size() < MAX_WAYS) out.add(w);
        return out;
    }
}
