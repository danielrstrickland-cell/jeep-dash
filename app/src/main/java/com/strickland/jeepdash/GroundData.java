package com.strickland.jeepdash;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;

import com.strickland.jeepdash.core.Contours;
import com.strickland.jeepdash.core.DiagLog;
import com.strickland.jeepdash.core.DrivePositions;
import com.strickland.jeepdash.core.GroundPatch;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.Mvt;
import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.TrailLog;
import com.strickland.jeepdash.scene.GroundSource;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * The Map ground's data (Holo Drive scene, Jeep only): the GPS position from the live values, and the square of
 * ground round it made from what is already on the tablet. The picture is the downloaded satellite tiles stitched
 * together on the processor (read straight out of MapLibre's offline database, like the search index does; JPEGs
 * decoded and drawn into one bitmap by the software canvas), or where none are stored the downloaded vector map
 * painted once as a picture. The heights come from the downloaded terrain tiles. The route (purple) and the way
 * back breadcrumb (white dots) are painted into the picture. Nothing here touches the network or the graphics chip.
 */
final class GroundData implements GroundSource {
    static final String PREF = "holo_mapground";
    static final String NO_IMAGERY = "Map ground: no offline imagery here";
    private static final long TEMPLATES_MS = 5 * 60_000;
    private static volatile String status = "";

    /** Where Map ground stands, in plain words, or empty when it is not running. */
    static String status() { return status; }

    /** The route and breadcrumb handed from the main thread to the painter. */
    private static final class Lines {
        NavRoute route;
        int routeVersion;
        TrailLog trail;
        double trailM;
    }

    private final Context ctx;
    private final Supplier<LinkService> service;
    private final Nav nav;
    private boolean positionOn;
    private long triedMs;
    // the tile addresses in the offline database (worker thread only)
    private List<String> templates;
    private long templatesAtMs;

    GroundData(Context c, Supplier<LinkService> service) {
        ctx = c.getApplicationContext();
        this.service = service;
        nav = Nav.get(ctx);
    }

    /** Main thread: Map ground is off or the dash is leaving: let go of the GPS. */
    void stop() {
        LinkService s = service.get();
        if (s != null && positionOn) s.wantPosition("ground", false);
        positionOn = false;
    }

    /** Map ground was switched off: nothing to say about it. */
    static void clear() { status = ""; }

    @Override
    public boolean fix(long nowMs, Fix out) {
        LinkService s = service.get();
        if (s == null) return false;
        if (!positionOn) {
            // asked for at most every two seconds: this runs every frame
            if (nowMs - triedMs < 2000 && triedMs != 0) return false;
            triedMs = nowMs;
            if (!GpsFeed.usable(ctx)) {
                status = "Map ground: location is off (allow it for Jeep Dash in Android's settings)";
                return false;
            }
            positionOn = s.wantPosition("ground", true);
            if (!positionOn) return false;
        }
        LiveValues v = s.values();
        Double lat = v.get(DrivePositions.LAT, nowMs), lon = v.get(DrivePositions.LON, nowMs);
        Long at = v.timeOf(DrivePositions.LON);
        if (lat == null || lon == null || at == null) return false;
        Double bearing = v.get(DrivePositions.BEARING, nowMs), mph = v.get("gps_mph", nowMs);
        out.lat = lat;
        out.lon = lon;
        out.bearingDeg = bearing == null ? Double.NaN : bearing;
        out.speedMps = mph == null ? Double.NaN : mph * 0.44704;
        out.atMs = at;
        return true;
    }

    @Override
    public int routeVersion() { return nav.version(); }

    @Override
    public double trailM() {
        LinkService s = service.get();
        return s == null ? 0 : s.wayBack().distanceM();
    }

    @Override
    public Object lines() {
        Lines l = new Lines();
        l.route = nav.route();
        l.routeVersion = nav.version();
        LinkService s = service.get();
        l.trail = s == null ? null : s.wayBack();
        l.trailM = l.trail == null ? 0 : l.trail.distanceM();
        return l;
    }

    @Override
    public void note(String text) { status = text == null ? "" : text; }

    // ---------------- the worker thread ----------------

    @Override
    public Result build(GroundPatch patch, Object linesObj, Result same, Result spare) {
        long t0 = SystemClock.elapsedRealtime();
        Lines lines = linesObj instanceof Lines ? (Lines) linesObj : new Lines();
        Result r = new Result();
        r.routeVersion = lines.routeVersion;
        r.trailM = lines.trailM;
        int tex = patch.tex;
        if (same != null && same.base != null && !same.base.isRecycled() && same.base.getWidth() == tex) {
            // the same square: only the lines again, over the picture kept without them
            r.surface = same.surface;
            r.base = same.base;
            r.picture = take(spare == null ? null : spare.picture, tex, same.picture, same.base);
            bake(patch, r, lines);
            r.detail = same.detail;
            return r;
        }
        File file = new SearchDb(ctx).tileDb();
        if (file == null) {
            r.failure = NO_IMAGERY;
            return r;
        }
        SQLiteDatabase db = null;
        try {
            db = SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READONLY);
            String sat = template(db, MapLimits.SAT_URL, "nationalmap"), dem = template(db, MapLimits.DEM_URL, "elevation-tiles");

            // ---- imagery: the sharpest zoom stored, with coarser ones under it wherever a tile is missing ----
            List<List<GroundPatch.Tile>> levelTiles = new ArrayList<>();
            List<List<byte[]>> levelData = new ArrayList<>();
            boolean full = false;
            int topZoom = -1, satTiles = 0;
            for (int z = MapLimits.SAT_MAX_ZOOM; sat != null && z >= GroundPatch.SAT_MIN_ZOOM && !full; z--) {
                List<GroundPatch.Tile> tiles = patch.tiles(z);
                List<byte[]> data = new ArrayList<>();
                int have = 0;
                for (GroundPatch.Tile t : tiles) {
                    byte[] d = blob(db, sat, t.z, t.x, t.y);
                    data.add(d);
                    if (d != null) have++;
                }
                if (have == 0) continue;
                if (topZoom < 0) {
                    topZoom = z;
                    satTiles = have;
                }
                levelTiles.add(tiles);
                levelData.add(data);
                full = have == tiles.size();
            }
            // ---- the vector map, where imagery does not cover the square ----
            List<GroundPatch.Tile> vecTiles = new ArrayList<>();
            List<List<Mvt.Layer>> vecData = new ArrayList<>();
            if (!full) {
                for (GroundPatch.Tile t : patch.tiles(GroundPatch.VECTOR_ZOOM)) {
                    List<Mvt.Layer> layers = vector(db, t);
                    if (layers == null) continue;
                    vecTiles.add(t);
                    vecData.add(layers);
                }
            }
            if (levelTiles.isEmpty() && vecTiles.isEmpty()) {
                r.failure = NO_IMAGERY;
                return r;
            }
            r.base = take(spare == null ? null : spare.base, tex);
            r.picture = take(spare == null ? null : spare.picture, tex, r.base);
            Canvas c = new Canvas(r.base);
            c.drawColor(0xff000000 | GroundPatch.LAND);
            if (!vecTiles.isEmpty()) paintVector(c, patch, vecTiles, vecData);
            Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            RectF to = new RectF();
            for (int i = levelTiles.size() - 1; i >= 0; i--) {
                List<GroundPatch.Tile> tiles = levelTiles.get(i);
                for (int k = 0; k < tiles.size(); k++) {
                    byte[] d = levelData.get(i).get(k);
                    if (d == null) continue;
                    Bitmap bm = BitmapFactory.decodeByteArray(d, 0, d.length, o);
                    if (bm == null) continue;
                    GroundPatch.Tile t = tiles.get(k);
                    to.set((float) t.left, (float) t.top, (float) (t.left + t.size), (float) (t.top + t.size));
                    c.drawBitmap(bm, null, to, smooth);
                    bm.recycle();
                }
            }
            // ---- heights ----
            Contours.Grid grid = null;
            int demZoom = -1;
            for (int z = MapLimits.DEM_MAX_ZOOM; dem != null && z >= GroundPatch.DEM_MIN_ZOOM && grid == null; z--) {
                Contours.Grid g = terrain(db, dem, patch, z);
                if (g != null) {
                    grid = g;
                    demZoom = z;
                }
            }
            r.surface = patch.surface(grid);
            float[] verts = r.surface.vertices();
            ByteBuffer vb = ByteBuffer.allocateDirect(verts.length * 4).order(ByteOrder.nativeOrder());
            vb.asFloatBuffer().put(verts);
            r.vertices = vb;
            bake(patch, r, lines);
            r.detail = (topZoom >= 0 ? (full ? "satellite picture" : "satellite picture in part") + " (zoom " + topZoom + ", " + satTiles + " tiles)"
                    : "map picture (no satellite stored here)")
                    + (r.surface.real ? String.format(Locale.US, ", terrain zoom %d (%.0f to %.0f m)", demZoom, r.surface.min, r.surface.max)
                    : ", flat (no terrain stored here)")
                    + String.format(Locale.US, ", %d px, %,d triangles, made in %d ms", tex, GroundPatch.TRIANGLES, SystemClock.elapsedRealtime() - t0);
            return r;
        } catch (RuntimeException e) {
            Diag.warn(DiagLog.GFX, "map ground: " + e);
            r.failure = "Map ground: could not read the offline map (" + e.getMessage() + ")";
            return r;
        } finally {
            if (db != null) db.close();
        }
    }

    /** A bitmap to paint on: the spare one when it fits and is not one of those still needed, else a new one. */
    private static Bitmap take(Bitmap spare, int tex, Bitmap... inUse) {
        boolean ok = spare != null && !spare.isRecycled() && spare.isMutable() && spare.getConfig() == Bitmap.Config.ARGB_8888
                && spare.getWidth() == tex && spare.getHeight() == tex;
        for (Bitmap b : inUse) if (b == spare) ok = false;
        return ok ? spare : Bitmap.createBitmap(tex, tex, Bitmap.Config.ARGB_8888);
    }

    /**
     * The address tiles of one kind are stored under: the one the app's own style uses when the database has it
     * (an exact match is one index look-up), else whichever stored address has the word in it.
     */
    private String template(SQLiteDatabase db, String exact, String word) {
        try (Cursor c = db.rawQuery("SELECT 1 FROM tiles WHERE url_template = ? LIMIT 1", new String[]{exact})) {
            if (c.moveToFirst()) return exact;
        }
        for (String t : templates(db)) if (t.contains(word)) return t;
        return null;
    }

    /** Every tile address in the database (a walk through its index, so kept for a few minutes). */
    private List<String> templates(SQLiteDatabase db) {
        long now = SystemClock.elapsedRealtime();
        if (templates != null && now - templatesAtMs < TEMPLATES_MS) return templates;
        List<String> out = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT DISTINCT url_template FROM tiles", null)) {
            while (c.moveToNext()) if (!c.isNull(0)) out.add(c.getString(0));
        }
        templates = out;
        templatesAtMs = now;
        return out;
    }

    /** One stored tile's bytes (unpacked when MapLibre stored it packed), or null when it is not on the tablet. */
    private static byte[] blob(SQLiteDatabase db, String template, int z, int x, int y) {
        try (Cursor c = db.rawQuery("SELECT data, compressed FROM tiles WHERE url_template = ? AND pixel_ratio IN (1, 2, 3) AND z = ? AND x = ? AND y = ?"
                + " AND data IS NOT NULL LIMIT 1", new String[]{template, String.valueOf(z), String.valueOf(x), String.valueOf(y)})) {
            if (!c.moveToFirst() || c.isNull(0)) return null;
            byte[] d = c.getBlob(0);
            if (d == null || d.length == 0) return null;
            if (c.getInt(1) != 0) {
                try {
                    d = Mvt.unpack(d);
                } catch (java.io.IOException e) {
                    return null;
                }
            }
            return d;
        }
    }

    /** The vector tile stored for a place (any map address that is not imagery or terrain), decoded; null when none. */
    private List<Mvt.Layer> vector(SQLiteDatabase db, GroundPatch.Tile t) {
        for (String template : templates(db)) {
            if (template.contains("nationalmap") || template.contains("elevation-tiles")) continue;
            byte[] d = blob(db, template, t.z, t.x, t.y);
            if (d == null) continue;
            try {
                List<Mvt.Layer> layers = Mvt.decode(d);
                for (Mvt.Layer l : layers) if (l.name.equals("transportation") || l.name.equals("water") || l.name.equals("landcover")) return layers;
            } catch (java.io.IOException | RuntimeException bad) {
                // not a vector tile: try the next address
            }
        }
        return null;
    }

    /** The terrain tiles of a zoom that cover the square (with room for the smooth read), or null when one is missing. */
    private static Contours.Grid terrain(SQLiteDatabase db, String template, GroundPatch patch, int zoom) {
        int[] range = patch.tileRange(zoom, 2 * patch.metresPerTilePixel(zoom));
        Contours.Grid g = new Contours.Grid(zoom, range[0], range[1], range[2] - range[0] + 1, range[3] - range[1] + 1);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        o.inPremultiplied = false;
        int[] px = new int[Contours.TILE * Contours.TILE];
        for (int y = range[1]; y <= range[3]; y++) {
            for (int x = range[0]; x <= range[2]; x++) {
                byte[] d = blob(db, template, zoom, x, y);
                if (d == null) return null;
                Bitmap bm = BitmapFactory.decodeByteArray(d, 0, d.length, o);
                if (bm == null) return null;
                boolean fits = bm.getWidth() == Contours.TILE && bm.getHeight() == Contours.TILE;
                if (fits) {
                    bm.getPixels(px, 0, Contours.TILE, 0, 0, Contours.TILE, Contours.TILE);
                    g.put(x, y, px);
                }
                bm.recycle();
                if (!fits) return null;
            }
        }
        return g.complete() ? g : null;
    }

    /** The vector map as a plain picture: water, woods and parks, buildings, roads at their real widths. Layer by layer across the tiles. */
    private static void paintVector(Canvas c, GroundPatch patch, List<GroundPatch.Tile> tiles, List<List<Mvt.Layer>> data) {
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        Path path = new Path();
        float pxPerM = (float) patch.pxPerM();
        String[] order = {"landcover", "park", "water", "waterway", "building", "transportation"};
        for (String name : order) {
            for (int i = 0; i < tiles.size(); i++) {
                GroundPatch.Tile t = tiles.get(i);
                for (Mvt.Layer l : data.get(i)) {
                    if (!l.name.equals(name)) continue;
                    float k = (float) (t.size / Math.max(1, l.extent)), ox = (float) t.left, oy = (float) t.top;
                    for (Mvt.Feature f : l.features) {
                        String cls = f.str("class");
                        boolean area = f.type == Mvt.POLYGON, way = f.type == Mvt.LINE;
                        int color;
                        float width = 0;
                        switch (name) {
                            case "landcover":
                                if (!area) continue;
                                color = "sand".equals(cls) ? GroundPatch.DIRT : GroundPatch.GREEN;
                                if ("ice".equals(cls) || "rock".equals(cls) || "farmland".equals(cls)) continue;
                                break;
                            case "park":
                                if (!area) continue;
                                color = GroundPatch.GREEN;
                                break;
                            case "water":
                                if (!area) continue;
                                color = GroundPatch.WATER;
                                break;
                            case "waterway":
                                if (!way) continue;
                                color = GroundPatch.WATER;
                                width = 3 * pxPerM;
                                break;
                            case "building":
                                if (!area) continue;
                                color = GroundPatch.BUILDING;
                                break;
                            default:
                                if (!way) continue;
                                width = (float) GroundPatch.roadWidthM(cls) * pxPerM;
                                if (width <= 0) continue;
                                color = GroundPatch.dirt(cls) ? GroundPatch.DIRT : GroundPatch.ROAD;
                        }
                        path.rewind();
                        for (int[] part : f.parts) {
                            if (part.length < 4) continue;
                            path.moveTo(ox + part[0] * k, oy + part[1] * k);
                            for (int p = 2; p + 1 < part.length; p += 2) path.lineTo(ox + part[p] * k, oy + part[p + 1] * k);
                            if (area) path.close();
                        }
                        if (area) {
                            path.setFillType(Path.FillType.EVEN_ODD);
                            fill.setColor(0xff000000 | color);
                            c.drawPath(path, fill);
                        } else {
                            path.setFillType(Path.FillType.WINDING);
                            line.setStrokeWidth(width);
                            line.setColor(0xff000000 | color);
                            c.drawPath(path, line);
                        }
                    }
                }
            }
        }
    }

    /** The finished picture: the imagery, then the route in purple and the way back as white dots, painted on the processor. */
    private static void bake(GroundPatch patch, Result r, Lines lines) {
        Canvas c = new Canvas(r.picture);
        Paint copy = new Paint();
        copy.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC));
        c.drawBitmap(r.base, 0, 0, copy);
        float pxPerM = (float) patch.pxPerM();
        NavRoute route = lines.route;
        if (route != null && route.size() >= 2) {
            float w = (float) GroundPatch.ROUTE_WIDTH_M * pxPerM;
            Path path = new Path();
            for (float[] l : patch.lines(route.lat, route.lon, route.size(), w * 2)) {
                path.moveTo(l[0], l[1]);
                for (int i = 2; i + 1 < l.length; i += 2) path.lineTo(l[i], l[i + 1]);
            }
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(w * 1.5f);
            p.setColor(0xff000000 | GroundPatch.ROUTE_EDGE);
            c.drawPath(path, p);
            p.setStrokeWidth(w);
            p.setColor(0xff000000 | GroundPatch.ROUTE);
            c.drawPath(path, p);
        }
        TrailLog trail = lines.trail;
        if (trail != null && trail.size() >= 1) {
            List<TrailLog.Point> pts = trail.points();
            double[] la = new double[pts.size()], lo = new double[pts.size()];
            for (int i = 0; i < la.length; i++) {
                la[i] = pts.get(i).lat;
                lo[i] = pts.get(i).lon;
            }
            float rad = (float) GroundPatch.DOT_RADIUS_M * pxPerM;
            float[] dots = patch.dots(la, lo, la.length, GroundPatch.DOT_EVERY_M, rad * 2);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xff000000 | GroundPatch.DOT_EDGE);
            for (int i = 0; i + 1 < dots.length; i += 2) c.drawCircle(dots[i], dots[i + 1], rad * 1.4f, p);
            p.setColor(0xff000000 | GroundPatch.DOT);
            for (int i = 0; i + 1 < dots.length; i += 2) c.drawCircle(dots[i], dots[i + 1], rad, p);
        }
    }
}
