package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Round-trip generator for the Drives panel: given where the Jeep is, how long Dan wants to drive and which way, it proposes a handful
 * of candidate waypoint lists on a rough loop of the right size. The roads between the waypoints are the router's job and the judging is
 * {@link ScenicScore}'s: this only chooses where to aim. Helper points are pulled toward nearby waypoints of the hand-picked drives
 * (roads already known to be good) and kept west of the shoreline. Deterministic for a given seed.
 */
public final class ScenicLoop {
    private ScenicLoop() { }

    public enum Dir {
        ANY("Any way"), NORTH("North"), SOUTH("South"), WEST("West"), COAST("Coast");
        public final String label;
        Dir(String label) { this.label = label; }
    }

    public static final class Candidate {
        public final String label;
        /** Waypoints {lat, lon} between the start and the finish (the start again). */
        public final double[][] via;
        /** Saved drives this loop was pulled toward. */
        public final List<String> driveIds;
        /** "uses saved drive "Juno Beach and Jupiter A1A"" or "". */
        public final String note;

        Candidate(String label, double[][] via, List<String> driveIds, String note) {
            this.label = label; this.via = via; this.driveIds = driveIds; this.note = note;
        }
    }

    /** What a scenic drive averages here, with lights and 35 mph roads: used to size the loop and to estimate a time when the router gives none. */
    public static final double AVG_MPS = 11.2;
    /** Roads wind and the loop is a polygon: route length over the circle's circumference. */
    private static final double WIND = 1.3;
    public static final int COUNT = 5;

    /** Rough shoreline aim points (A1A and Intracoastal side) from Miami Beach to Stuart, south to north: for aiming and for keeping helpers out of the sea only. */
    static final double[][] COAST = {
            {25.79, -80.130}, {26.12, -80.100}, {26.24, -80.085}, {26.35, -80.065}, {26.459, -80.058}, {26.545, -80.043}, {26.615, -80.0386},
            {26.705, -80.033}, {26.755, -80.037}, {26.865, -80.054}, {26.94, -80.071}, {27.06, -80.124}, {27.19, -80.165}, {27.25, -80.20}};

    /** Longitude of the shoreline at a latitude, or NaN away from the table. */
    public static double coastLon(double lat) {
        if (lat < COAST[0][0] || lat > COAST[COAST.length - 1][0]) return Double.NaN;
        for (int i = 1; i < COAST.length; i++) {
            if (lat <= COAST[i][0]) {
                double f = (lat - COAST[i - 1][0]) / (COAST[i][0] - COAST[i - 1][0]);
                return COAST[i - 1][1] + f * (COAST[i][1] - COAST[i - 1][1]);
            }
        }
        return COAST[COAST.length - 1][1];
    }

    /** Length the loop should be for a number of minutes, metres. */
    public static double loopLengthM(int minutes) { return minutes * 60.0 * AVG_MPS; }

    public static List<Candidate> generate(double lat, double lon, int minutes, Dir dir, List<ScenicDrives.Anchor> anchors, long seed) {
        Random rnd = new Random(seed ^ Double.doubleToLongBits(lat) * 31 ^ Double.doubleToLongBits(lon) * 17 ^ minutes * 7919L ^ dir.ordinal() * 104729L);
        double radius = loopLengthM(minutes) / (2 * Math.PI * 0.95 * WIND);
        int points = minutes <= 30 ? 4 : minutes <= 120 ? 5 : 6;
        double mLat = 111194.9, mLon = 111194.9 * Math.cos(Math.toRadians(lat));
        double base;
        double[] offsets;
        switch (dir) {
            case NORTH: base = 0; offsets = new double[]{0, -40, 40, -20, 20}; break;
            case SOUTH: base = 180; offsets = new double[]{0, -40, 40, -20, 20}; break;
            case WEST: base = 270; offsets = new double[]{0, -40, 40, -20, 20}; break;
            case COAST: {
                double cl = coastLon(lat);
                base = Double.isNaN(cl) ? 90 : (cl > lon ? 90 : 270);   // east toward the water
                offsets = new double[]{0, -35, 35, -70, 70};
                break;
            }
            default: base = rnd.nextDouble() * 360; offsets = new double[]{0, 72, 144, 216, 288}; break;
        }
        List<Candidate> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < COUNT; i++) {
            double theta = Math.toRadians(base + offsets[i] + (dir == Dir.ANY ? 0 : (rnd.nextDouble() - 0.5) * 10));
            double cx = Math.sin(theta) * radius, cy = Math.cos(theta) * radius;            // loop centre, metres east/north of the start
            double a0 = Math.atan2(-cx, -cy);                                               // angle (from north) of the start as seen from the centre
            double sign = i % 2 == 0 ? 1 : -1;                                              // clockwise or not
            List<double[]> via = new ArrayList<>();
            List<String> drives = new ArrayList<>();
            double snapR = Math.max(900, radius * 0.45);
            for (int j = 1; j < points; j++) {
                double a = a0 + sign * j * 2 * Math.PI / points;
                double px = cx + Math.sin(a) * radius, py = cy + Math.cos(a) * radius;
                double hLat = lat + py / mLat, hLon = lon + px / mLon;
                double cl = coastLon(hLat);
                if (!Double.isNaN(cl) && hLon > cl - 0.004) hLon = cl - 0.004;              // not in the sea
                ScenicDrives.Anchor best = null;
                double bd = snapR;
                if (anchors != null) for (ScenicDrives.Anchor an : anchors) {
                    double d = TrailLog.metres(hLat, hLon, an.lat, an.lon);
                    if (d < bd && !alreadyHas(via, an.lat, an.lon)) { bd = d; best = an; }
                }
                if (best != null) {
                    hLat = best.lat;
                    hLon = best.lon;
                    if (!drives.contains(best.drive.id)) drives.add(best.drive.id);
                }
                via.add(new double[]{round(hLat), round(hLon)});
            }
            String key = keyOf(via);
            if (!seen.add(key)) continue;
            String note = drives.isEmpty() ? "" : "uses saved drive \"" + nameOf(anchors, drives.get(0)) + "\"" + (drives.size() > 1 ? " and " + (drives.size() - 1) + " more" : "");
            out.add(new Candidate(compass(Math.toDegrees(theta)) + " loop " + (out.size() + 1), via.toArray(new double[0][]), drives, note));
        }
        return out;
    }

    private static String nameOf(List<ScenicDrives.Anchor> anchors, String id) {
        if (anchors != null) for (ScenicDrives.Anchor a : anchors) if (a.drive.id.equals(id)) return a.drive.name;
        return id;
    }

    private static boolean alreadyHas(List<double[]> via, double la, double lo) {
        for (double[] p : via) if (Math.abs(p[0] - la) < 1e-5 && Math.abs(p[1] - lo) < 1e-5) return true;
        return false;
    }

    private static double round(double v) { return Math.round(v * 1e5) / 1e5; }

    private static String keyOf(List<double[]> via) {
        StringBuilder sb = new StringBuilder();
        for (double[] p : via) sb.append(p[0]).append(',').append(p[1]).append(';');
        return sb.toString();
    }

    static String compass(double deg) {
        String[] n = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        double d = ((deg % 360) + 360) % 360;
        return n[(int) Math.round(d / 45) % 8];
    }
}
