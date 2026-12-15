package com.strickland.jeepdash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.strickland.jeepdash.core.Contours;
import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.MapDl;
import com.strickland.jeepdash.core.MapGeoJson;
import com.strickland.jeepdash.core.MapLimits;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Contour lines for a downloaded area, made on the tablet from terrain tiles (AWS Terrain Tiles, Terrarium PNG, zoom 13: about 19 m a
 * pixel) by core {@link Contours}. The tiles are fetched in the download service, kept in the cache folder while the job runs (so a stop
 * resumes), turned into lines on the CPU and stored as GeoJSON features in files/map/contours/AREAID.part. Drawing them needs no connection.
 */
final class ContourStore {
    private ContourStore() { }

    static final int ZOOM = 13, MAX_TILES = 80, MAX_POINTS = 150_000;
    static final double THIN_M = 6;

    interface Progress { void on(String text, long bytes); }

    static File file(Context c, String areaId) { return new File(MapKit.dir(c, "contours"), areaId + ".part"); }

    static boolean has(Context c, String areaId) { return file(c, areaId).isFile(); }

    static void delete(Context c, String areaId) {
        //noinspection ResultOfMethodCallIgnored
        file(c, areaId).delete();
    }

    static long bytes(Context c, String areaId) { return file(c, areaId).length(); }

    /** True when the box is small enough for contours (tile count at zoom 13). */
    static boolean fits(double south, double west, double north, double east) {
        return Contours.tileCount(south, west, north, east, ZOOM) <= MAX_TILES;
    }

    /** Builds and stores the lines. Returns null on success (summary gets "N lines, 3 to 36 ft"), else the reason. */
    static String build(Context c, String areaId, double south, double west, double north, double east, double intervalFt, boolean wifiOnly,
                        BooleanSupplier cancelled, StringBuilder summary, Progress progress) throws DownloadJob.Stopped {
        int[] r = Contours.tileRange(south, west, north, east, ZOOM);
        int tilesX = r[2] - r[0] + 1, tilesY = r[3] - r[1] + 1;
        if (tilesX * tilesY > MAX_TILES) return "the area is too big for contours (more than " + MAX_TILES + " terrain tiles): draw a smaller one";
        File cache = new File(c.getCacheDir(), "contour-tiles/" + areaId);
        //noinspection ResultOfMethodCallIgnored
        cache.mkdirs();
        Contours.Grid grid = new Contours.Grid(ZOOM, r[0], r[1], tilesX, tilesY);
        long bytes = 0;
        try {
            for (int y = r[1]; y <= r[3]; y++) {
                for (int x = r[0]; x <= r[2]; x++) {
                    if (cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
                    File f = new File(cache, x + "_" + y + ".png");
                    byte[] png;
                    if (f.isFile() && f.length() > 0) {
                        png = read(f);
                    } else {
                        png = MapNet.get(c, MapLimits.DEM_URL.replace("{z}", String.valueOf(ZOOM)).replace("{x}", String.valueOf(x)).replace("{y}", String.valueOf(y)),
                                wifiOnly, cancelled, null);
                        try (FileOutputStream o = new FileOutputStream(f)) { o.write(png); }
                    }
                    bytes += png.length;
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    o.inPremultiplied = false;
                    Bitmap bm = BitmapFactory.decodeByteArray(png, 0, png.length, o);
                    if (bm == null || bm.getWidth() != Contours.TILE || bm.getHeight() != Contours.TILE) return "a terrain tile could not be read";
                    int[] px = new int[Contours.TILE * Contours.TILE];
                    bm.getPixels(px, 0, Contours.TILE, 0, 0, Contours.TILE, Contours.TILE);
                    bm.recycle();
                    grid.put(x, y, px);
                    if (progress != null) progress.on("terrain tile " + grid.tilesDone() + " of " + (tilesX * tilesY), bytes);
                }
            }
            if (!grid.complete()) return "some terrain tiles are missing";
            if (progress != null) progress.on("working out the lines", bytes);
            float[] smooth = Contours.smooth(grid.z, grid.w, grid.h, 2);
            List<Contours.Line> raw = Contours.generate(smooth, grid.w, grid.h, ZOOM, r[0], r[1], intervalFt * Contours.FT, 10);
            List<Contours.Line> thin = Contours.thinTo(raw, THIN_M, MAX_POINTS);
            String gj = thin.isEmpty() ? MapGeoJson.EMPTY : Contours.geoJson(thin, intervalFt);
            String features = gj.substring(gj.indexOf('[') + 1, gj.lastIndexOf(']'));
            File dest = file(c, areaId), tmp = new File(dest.getPath() + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(features.getBytes(StandardCharsets.UTF_8)); }
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
            if (!tmp.renameTo(dest)) return "could not store the contour lines";
            summary.append(thin.size()).append(" lines, ").append(String.format(java.util.Locale.US, "%.0f to %.0f ft", grid.min() / Contours.FT, grid.max() / Contours.FT))
                    .append(", every ").append(String.format(java.util.Locale.US, "%.0f", intervalFt)).append(" ft");
            Diag.info(MapDl.LOG_TAG, areaId + " | contours | " + raw.size() + " lines made, " + thin.size() + " kept, " + Contours.points(thin) + " points");
            deleteDir(cache);
            return null;
        } catch (IOException | RuntimeException e) {
            return MapNet.reason(e);
        }
    }

    private static void deleteDir(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        d.delete();
    }

    private static byte[] read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream((int) Math.max(16, f.length()));
            byte[] b = new byte[32768];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    /** Every stored area's lines as one FeatureCollection. */
    static String merged(Context c) {
        File[] fs = MapKit.dir(c, "contours").listFiles((d, n) -> n.endsWith(".part"));
        if (fs == null || fs.length == 0) return MapGeoJson.EMPTY;
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (File f : fs) {
            try {
                String part = new String(read(f), StandardCharsets.UTF_8);
                if (part.isEmpty()) continue;
                if (!first) sb.append(',');
                sb.append(part);
                first = false;
            } catch (IOException e) {
                Diag.warn("MAP", "could not read " + f.getName() + ": " + e);
            }
        }
        return first ? MapGeoJson.EMPTY : sb.append("]}").toString();
    }
}
