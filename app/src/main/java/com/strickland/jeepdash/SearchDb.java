package com.strickland.jeepdash;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.strickland.jeepdash.core.MapSearch;
import com.strickland.jeepdash.core.Mvt;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The offline search index (files/map/search.db, an FTS4 table). It is built from the vector tiles MapLibre stored for the downloaded
 * areas (its offline database mbgl-offline.db, table tiles, the highest zoom of the OpenFreeMap source), decoded by core Mvt and
 * turned into entries by core MapSearch. Rebuilt from scratch when the set of downloaded parts changes. Use from a background thread.
 */
final class SearchDb {
    private static final int Z = 14;

    private final Context ctx;
    private final File dbFile;

    SearchDb(Context c) {
        ctx = c.getApplicationContext();
        dbFile = new File(MapKit.dir(ctx, "."), "search.db");
    }

    /** MapLibre's offline database, wherever this build keeps it (the app's files folder, or its external or cache folder). */
    File tileDb() {
        List<File> c = new ArrayList<>();
        c.add(new File(ctx.getFilesDir(), "mbgl-offline.db"));
        File ext = ctx.getExternalFilesDir(null);
        if (ext != null) c.add(new File(ext, "mbgl-offline.db"));
        c.add(new File(ctx.getCacheDir(), "mbgl-offline.db"));
        c.add(new File(ctx.getFilesDir().getParentFile(), "databases/mbgl-offline.db"));
        for (File f : c) if (f.isFile()) return f;
        return null;
    }

    private SQLiteDatabase open() {
        SQLiteDatabase db = SQLiteDatabase.openDatabase(dbFile.getPath(), null, SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.CREATE_IF_NECESSARY);
        db.execSQL("CREATE TABLE IF NOT EXISTS places (id INTEGER PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL, cls TEXT, lat REAL NOT NULL, lon REAL NOT NULL, k TEXT UNIQUE)");
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS fts USING fts4(name, extra, tokenize=unicode61)");
        db.execSQL("CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v TEXT)");
        return db;
    }

    /** True when the index has been built and holds something. */
    boolean ready() {
        if (!dbFile.isFile()) return false;
        try (SQLiteDatabase db = open(); Cursor c = db.rawQuery("SELECT COUNT(*) FROM places", null)) {
            return c.moveToFirst() && c.getInt(0) > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    interface Progress { void on(int done, int total); }

    /** Rebuilds the index from the stored tiles. Returns null on success or a sentence saying what went wrong. */
    static final String STOPPED = "stopped";

    String rebuild(Progress progress) { return rebuild(progress, () -> false); }

    /** As above, ending early with {@link #STOPPED} (nothing changed) when cancelled turns true. */
    String rebuild(Progress progress, java.util.function.BooleanSupplier cancelled) {
        File src = tileDb();
        if (src == null) return "Search could not find the map's offline database on this tablet.";
        SQLiteDatabase tiles = null;
        SQLiteDatabase db = null;
        try {
            tiles = SQLiteDatabase.openDatabase(src.getPath(), null, SQLiteDatabase.OPEN_READONLY);
            db = open();
            List<Long> ids = new ArrayList<>();
            try (Cursor c = tiles.rawQuery("SELECT id FROM tiles WHERE z = ? AND url_template LIKE '%openfreemap%'", new String[]{String.valueOf(Z)})) {
                while (c.moveToNext()) ids.add(c.getLong(0));
            }
            if (ids.isEmpty()) {       // the tile address of the source is not what was expected: take every z14 tile that is not imagery or terrain
                try (Cursor c = tiles.rawQuery("SELECT id FROM tiles WHERE z = ? AND url_template NOT LIKE '%nationalmap%' AND url_template NOT LIKE '%elevation-tiles%'",
                        new String[]{String.valueOf(Z)})) {
                    while (c.moveToNext()) ids.add(c.getLong(0));
                }
            }
            db.beginTransaction();
            try {
                db.execSQL("DELETE FROM places");
                db.execSQL("DELETE FROM fts");
                int n = 0;
                for (long id : ids) {
                    if (cancelled.getAsBoolean()) return STOPPED;
                    n++;
                    try (Cursor c = tiles.rawQuery("SELECT data, x, y FROM tiles WHERE id = ?", new String[]{String.valueOf(id)})) {
                        if (!c.moveToFirst() || c.isNull(0)) continue;
                        byte[] data = c.getBlob(0);
                        int x = c.getInt(1), y = c.getInt(2);
                        try {
                            for (MapSearch.Entry e : MapSearch.index(Mvt.decode(data), Z, x, y)) insert(db, e);
                        } catch (java.io.IOException | RuntimeException bad) {
                            Diag.warn("MAP", "search index: skipped tile " + x + "/" + y + ": " + bad);
                        }
                    }
                    if (progress != null && n % 25 == 0) progress.on(n, ids.size());
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            if (progress != null) progress.on(ids.size(), ids.size());
            Diag.info("MAP", "search index built from " + ids.size() + " tiles");
            return null;
        } catch (RuntimeException e) {
            Diag.warn("MAP", "search index failed: " + e);
            return "Search index failed: " + e.getMessage();
        } finally {
            if (tiles != null) tiles.close();
            if (db != null) db.close();
        }
    }

    private static void insert(SQLiteDatabase db, MapSearch.Entry e) {
        android.content.ContentValues v = new android.content.ContentValues();
        v.put("name", e.name);
        v.put("kind", e.kind);
        v.put("cls", e.cls);
        v.put("lat", e.lat);
        v.put("lon", e.lon);
        v.put("k", e.key());
        long id = db.insertWithOnConflict("places", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        if (id < 0) return;
        android.content.ContentValues f = new android.content.ContentValues();
        f.put("docid", id);
        f.put("name", e.name);
        f.put("extra", e.kind + " " + e.extra);
        db.insert("fts", null, f);
    }

    /** Matches near a point (nearest few hundred by flat distance; the caller ranks them properly). */
    List<MapSearch.Hit> query(String typed, double lat, double lon) {
        List<MapSearch.Hit> out = new ArrayList<>();
        String match = MapSearch.match(typed);
        if (match == null || !dbFile.isFile()) return out;
        try (SQLiteDatabase db = open();
             Cursor c = db.rawQuery("SELECT p.name, p.kind, p.cls, p.lat, p.lon FROM fts JOIN places p ON p.id = fts.docid WHERE fts MATCH ? ORDER BY "
                     + MapSearch.distanceOrder("p.lat", "p.lon", lat, lon) + " LIMIT 400", new String[]{match})) {
            while (c.moveToNext()) out.add(new MapSearch.Hit(c.getString(0), c.getString(1), c.getString(2), c.getDouble(3), c.getDouble(4), false, null));
        } catch (RuntimeException e) {
            Diag.warn("MAP", "search failed: " + e);
        }
        return out;
    }

    /** Gas stations (OpenMapTiles poi class "fuel", named ones) inside a box, from the stored index: names and {lat, lon}. Offline; a worker thread. */
    List<MapSearch.Hit> fuelIn(double south, double west, double north, double east) {
        List<MapSearch.Hit> out = new ArrayList<>();
        if (!dbFile.isFile()) return out;
        try (SQLiteDatabase db = open();
             Cursor c = db.rawQuery("SELECT name, kind, cls, lat, lon FROM places WHERE kind = 'poi' AND cls = 'fuel' AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? LIMIT 2000",
                     new String[]{String.valueOf(south), String.valueOf(north), String.valueOf(west), String.valueOf(east)})) {
            while (c.moveToNext()) out.add(new MapSearch.Hit(c.getString(0), c.getString(1), c.getString(2), c.getDouble(3), c.getDouble(4), false, null));
        } catch (RuntimeException e) {
            Diag.warn("MAP", "fuel query failed: " + e);
        }
        return out;
    }
}
