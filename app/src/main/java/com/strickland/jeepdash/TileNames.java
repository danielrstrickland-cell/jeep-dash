package com.strickland.jeepdash;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.strickland.jeepdash.core.Mvt;
import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.StreetName;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Street names for the turn banner, read from the map tiles already on the tablet (MapLibre's offline database, the same z14
 * vector tiles the search index is built from). The routing data has no street names; a step gets one only when a named road of
 * the downloaded map lies under the route just after the turn. Background thread; opens the database read-only for one route.
 */
final class TileNames {
    private TileNames() { }

    /** Fills in the steps' street names; returns how many were named (0 when no map tiles are on the tablet). */
    static int fill(Context c, NavRoute route) {
        File src = new SearchDb(c).tileDb();
        if (src == null) return 0;
        SQLiteDatabase db = null;
        try {
            db = SQLiteDatabase.openDatabase(src.getPath(), null, SQLiteDatabase.OPEN_READONLY);
            final SQLiteDatabase tiles = db;
            final Map<Long, List<Mvt.Layer>> cache = new HashMap<>();
            return StreetName.fill(route, (z, x, y) -> {
                long key = ((long) x << 24) | y;
                if (cache.containsKey(key)) return cache.get(key);
                List<Mvt.Layer> got = null;
                try (Cursor cur = tiles.rawQuery("SELECT data FROM tiles WHERE z = ? AND x = ? AND y = ? AND url_template NOT LIKE '%nationalmap%' AND url_template NOT LIKE '%elevation-tiles%'",
                        new String[]{String.valueOf(z), String.valueOf(x), String.valueOf(y)})) {
                    while (got == null && cur.moveToNext()) {
                        if (cur.isNull(0)) continue;
                        try {
                            List<Mvt.Layer> l = Mvt.decode(cur.getBlob(0));
                            for (Mvt.Layer layer : l) if (layer.name.equals("transportation_name")) { got = l; break; }
                        } catch (java.io.IOException | RuntimeException bad) {
                            // not a vector tile: try the next row
                        }
                    }
                } catch (RuntimeException e) {
                    Diag.warn("MAP", "street names: tile " + x + "/" + y + ": " + e);
                }
                cache.put(key, got);
                return got;
            });
        } catch (RuntimeException e) {
            Diag.warn("MAP", "street names failed: " + e);
            return 0;
        } finally {
            if (db != null) db.close();
        }
    }

    /**
     * The named roads of the z14 tiles that cover the given places, for Commute learning (map matching a drive to road names).
     * Keys are (x shl 24) or y of the z14 tile. Null when the tablet has no map tiles at all.
     */
    static com.strickland.jeepdash.core.RoadMap roads(Context c, java.util.Set<Long> keys) {
        File src = new SearchDb(c).tileDb();
        if (src == null) return null;
        SQLiteDatabase db = null;
        com.strickland.jeepdash.core.RoadMap map = new com.strickland.jeepdash.core.RoadMap();
        try {
            db = SQLiteDatabase.openDatabase(src.getPath(), null, SQLiteDatabase.OPEN_READONLY);
            for (long key : keys) {
                int x = (int) (key >> 24), y = (int) (key & 0xffffff);
                try (Cursor cur = db.rawQuery("SELECT data FROM tiles WHERE z = ? AND x = ? AND y = ? AND url_template NOT LIKE '%nationalmap%' AND url_template NOT LIKE '%elevation-tiles%'",
                        new String[]{String.valueOf(StreetName.ZOOM), String.valueOf(x), String.valueOf(y)})) {
                    boolean done = false;
                    while (!done && cur.moveToNext()) {
                        if (cur.isNull(0)) continue;
                        try {
                            List<Mvt.Layer> l = Mvt.decode(cur.getBlob(0));
                            for (Mvt.Layer layer : l) if (layer.name.equals("transportation_name")) { map.addTile(l, StreetName.ZOOM, x, y); done = true; break; }
                        } catch (java.io.IOException | RuntimeException bad) {
                            // not a vector tile: try the next row
                        }
                    }
                } catch (RuntimeException e) {
                    Diag.warn("MAP", "commute: tile " + x + "/" + y + ": " + e);
                }
            }
            return map;
        } catch (RuntimeException e) {
            Diag.warn("MAP", "commute: road tiles failed: " + e);
            return null;
        } finally {
            if (db != null) db.close();
        }
    }
}
