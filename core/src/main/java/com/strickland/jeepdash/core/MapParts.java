package com.strickland.jeepdash.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Cuts a download area into parts that each fit the free server's limits (tiles and megabytes), so the owner can start
 * them one by one. A part is the area's polygon clipped to a box; boxes come from halving the area's bounding box along its
 * longer side until the clipped polygon's tile count fits.
 */
public final class MapParts {
    private MapParts() { }

    public static final class Part {
        public final GeoPoly poly;
        public final long vectorTiles, demTiles;
        Part(GeoPoly poly, long vectorTiles, long demTiles) { this.poly = poly; this.vectorTiles = vectorTiles; this.demTiles = demTiles; }

        /** Rough size in MB (vector plus terrain). */
        public double estMb() { return (vectorTiles * MapLimits.VECTOR_TILE_KB + demTiles * MapLimits.DEM_TILE_KB) / 1024.0; }

        /** Rough size of the vector tiles alone, the part the 50 MB server limit counts. */
        public double vectorMb() { return vectorTiles * MapLimits.VECTOR_TILE_KB / 1024.0; }
    }

    public static final class Plan {
        public final List<Part> parts;
        public final boolean tooBig;
        public final double areaSqMi;
        Plan(List<Part> parts, boolean tooBig, double areaSqMi) { this.parts = parts; this.tooBig = tooBig; this.areaSqMi = areaSqMi; }

        public long vectorTiles() { long t = 0; for (Part p : parts) t += p.vectorTiles; return t; }
        public double estMb() { double t = 0; for (Part p : parts) t += p.estMb(); return t; }
    }

    private static Part measure(GeoPoly p) {
        return new Part(p, MapTiles.tiles(p, MapLimits.VECTOR_MIN_ZOOM, MapLimits.VECTOR_MAX_ZOOM),
                MapTiles.tiles(p, MapLimits.VECTOR_MIN_ZOOM, MapLimits.DEM_MAX_ZOOM));
    }

    private static boolean fits(Part p) { return p.vectorTiles <= MapLimits.PART_MAX_TILES && p.vectorMb() <= MapLimits.PART_MAX_MB; }

    public static Plan plan(GeoPoly area) { return plan(area, MapLimits.MAX_PARTS); }

    static Plan plan(GeoPoly area, int maxParts) {
        double sq = area.areaSqMi();
        Part whole = measure(area);
        List<Part> out = new ArrayList<>();
        if (fits(whole)) {
            out.add(whole);
            return new Plan(out, false, sq);
        }
        ArrayDeque<double[]> work = new ArrayDeque<>();
        work.add(new double[]{area.minLat(), area.maxLat(), area.minLon(), area.maxLon(), 0});
        while (!work.isEmpty()) {
            double[] c = work.poll();
            GeoPoly clipped = area.clip(c[0], c[1], c[2], c[3]);
            if (clipped == null) continue;
            Part p = measure(clipped);
            if (p.vectorTiles == 0) continue;
            if (fits(p) || c[4] >= 14) {
                out.add(p);
                if (out.size() > maxParts) return new Plan(out, true, sq);
                continue;
            }
            double midLat = (c[0] + c[1]) / 2, midLon = (c[2] + c[3]) / 2;
            double h = c[1] - c[0], w = (c[3] - c[2]) * Math.cos(Math.toRadians(midLat));
            if (h >= w) {
                work.add(new double[]{c[0], midLat, c[2], c[3], c[4] + 1});
                work.add(new double[]{midLat, c[1], c[2], c[3], c[4] + 1});
            } else {
                work.add(new double[]{c[0], c[1], c[2], midLon, c[4] + 1});
                work.add(new double[]{c[0], c[1], midLon, c[3], c[4] + 1});
            }
        }
        // north-west first, then reading order, so "part 1 of N" is where the eye starts
        Collections.sort(out, new Comparator<Part>() {
            @Override public int compare(Part a, Part b) {
                int r = Double.compare(Math.round(b.poly.maxLat() * 100), Math.round(a.poly.maxLat() * 100));
                return r != 0 ? r : Double.compare(a.poly.minLon(), b.poly.minLon());
            }
        });
        return new Plan(out, out.size() > maxParts, sq);
    }
}
