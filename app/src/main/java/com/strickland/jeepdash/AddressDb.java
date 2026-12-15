package com.strickland.jeepdash;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.strickland.jeepdash.core.AddressParse;
import com.strickland.jeepdash.core.AddressSearch;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The offline address store (files/map/address.db): county address points (table addr), TIGER address ranges (rng, geometry as a blob), the
 * distinct street names (names, with an FTS4 copy nfts for prefix matching) and a small meta table per county that the download keeps its
 * place in. It is the {@link AddressSearch.Index} the core search runs over. Use from a background thread.
 */
final class AddressDb implements AddressSearch.Index {
    private static volatile List<String> NAMES;
    private static final Object LOCK = new Object();

    private final File file;
    private SQLiteDatabase db;

    AddressDb(Context c) { file = new File(MapKit.dir(c, "."), "address.db"); }

    File file() { return file; }

    private SQLiteDatabase open() {
        if (db != null && db.isOpen()) return db;
        db = SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.CREATE_IF_NECESSARY);
        db.enableWriteAheadLogging();
        db.execSQL("CREATE TABLE IF NOT EXISTS addr (id INTEGER PRIMARY KEY, county TEXT NOT NULL, n INTEGER NOT NULL, num TEXT, unit TEXT, pre TEXT, name TEXT NOT NULL, type TEXT, post TEXT, city TEXT, zip TEXT, lat REAL NOT NULL, lon REAL NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS addr_name_n ON addr (name, n)");
        db.execSQL("CREATE TABLE IF NOT EXISTS rng (id INTEGER PRIMARY KEY, county TEXT NOT NULL, name TEXT NOT NULL, pre TEXT, type TEXT, post TEXT, zip TEXT, side TEXT, fr INTEGER, tto INTEGER, par TEXT, geo BLOB)");
        db.execSQL("CREATE INDEX IF NOT EXISTS rng_name ON rng (name)");
        db.execSQL("CREATE TABLE IF NOT EXISTS names (id INTEGER PRIMARY KEY, name TEXT UNIQUE NOT NULL)");
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS nfts USING fts4(name, tokenize=unicode61)");
        db.execSQL("CREATE TABLE IF NOT EXISTS meta (county TEXT NOT NULL, k TEXT NOT NULL, v TEXT, PRIMARY KEY (county, k))");
        return db;
    }

    void close() {
        if (db != null) db.close();
        db = null;
    }

    // ---------------- meta ----------------

    String meta(String county, String k) {
        try (Cursor c = open().rawQuery("SELECT v FROM meta WHERE county = ? AND k = ?", new String[]{county, k})) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }

    long metaLong(String county, String k) {
        try { return Long.parseLong(meta(county, k)); } catch (NumberFormatException e) { return 0; }
    }

    void putMeta(String county, String k, String v) {
        ContentValues cv = new ContentValues();
        cv.put("county", county);
        cv.put("k", k);
        cv.put("v", v);
        open().insertWithOnConflict("meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    long count(String county, String table) {
        try (Cursor c = open().rawQuery("SELECT COUNT(*) FROM " + table + " WHERE county = ?", new String[]{county})) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        }
    }

    // ---------------- writing ----------------

    void clear(String county, String table) {
        open().execSQL("DELETE FROM " + table + " WHERE county = ?", new Object[]{county});
    }

    void deleteCounty(String county) {
        SQLiteDatabase d = open();
        d.execSQL("DELETE FROM addr WHERE county = ?", new Object[]{county});
        d.execSQL("DELETE FROM rng WHERE county = ?", new Object[]{county});
        d.execSQL("DELETE FROM meta WHERE county = ?", new Object[]{county});
        rebuildNames();
    }

    void insertPoints(String county, List<AddressSearch.Point> pts) {
        SQLiteDatabase d = open();
        d.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            for (AddressSearch.Point p : pts) {
                v.clear();
                v.put("county", county); v.put("n", p.num); v.put("num", p.number); v.put("unit", p.unit); v.put("pre", p.pre); v.put("name", p.name);
                v.put("type", p.type); v.put("post", p.post); v.put("city", p.city); v.put("zip", p.zip); v.put("lat", p.lat); v.put("lon", p.lon);
                d.insert("addr", null, v);
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    void insertRanges(String county, List<AddressSearch.Range> rs) {
        SQLiteDatabase d = open();
        d.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            for (AddressSearch.Range r : rs) {
                v.clear();
                v.put("county", county); v.put("name", r.name); v.put("pre", r.pre); v.put("type", r.type); v.put("post", r.post); v.put("zip", r.zip);
                v.put("side", String.valueOf(r.side)); v.put("fr", r.from); v.put("tto", r.to); v.put("par", String.valueOf(r.parity)); v.put("geo", r.geometry());
                d.insert("rng", null, v);
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    /** Rebuilds the street name list (and its FTS copy) from the points and ranges now stored. */
    void rebuildNames() {
        SQLiteDatabase d = open();
        d.beginTransaction();
        try {
            d.execSQL("DELETE FROM nfts");
            d.execSQL("DELETE FROM names");
            d.execSQL("INSERT OR IGNORE INTO names (name) SELECT DISTINCT name FROM addr");
            d.execSQL("INSERT OR IGNORE INTO names (name) SELECT DISTINCT name FROM rng");
            d.execSQL("INSERT INTO nfts (docid, name) SELECT id, name FROM names");
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
        synchronized (LOCK) { NAMES = null; }
    }

    // ---------------- reading ----------------

    /** True when any county has points or ranges stored. */
    boolean ready() {
        if (!file.isFile()) return false;
        try {
            try (Cursor c = open().rawQuery("SELECT EXISTS(SELECT 1 FROM addr) OR EXISTS(SELECT 1 FROM rng)", null)) { return c.moveToFirst() && c.getInt(0) == 1; }
        } catch (RuntimeException e) {
            return false;
        } finally {
            close();
        }
    }

    /** The typed address against everything stored; empty when nothing matched or no pack is installed. */
    List<AddressSearch.Hit> search(AddressParse.Parsed q, double lat, double lon, int limit) {
        if (!file.isFile()) return new ArrayList<>();
        try {
            return AddressSearch.search(this, q, lat, lon, limit);
        } catch (RuntimeException e) {
            Diag.warn("MAP", "address search failed: " + e);
            return new ArrayList<>();
        } finally {
            close();
        }
    }

    @Override public List<String> streetNames() {
        List<String> n = NAMES;
        if (n != null) return n;
        synchronized (LOCK) {
            if (NAMES != null) return NAMES;
            List<String> out = new ArrayList<>();
            try (Cursor c = open().rawQuery("SELECT name FROM names", null)) {
                while (c.moveToNext()) out.add(c.getString(0));
            }
            NAMES = out;
            return out;
        }
    }

    @Override public List<String> namesWithPrefix(String prefixWords) {
        List<String> out = new ArrayList<>();
        String q = AddressSearch.ftsQuery(prefixWords);
        if (q == null) return out;
        try (Cursor c = open().rawQuery("SELECT n.name FROM nfts JOIN names n ON n.id = nfts.docid WHERE nfts MATCH ? LIMIT 80", new String[]{q})) {
            while (c.moveToNext()) out.add(c.getString(0));
        } catch (RuntimeException e) {
            Diag.warn("MAP", "address name lookup failed: " + e);
        }
        return out;
    }

    @Override public List<AddressSearch.Point> points(String name, int num) {
        List<AddressSearch.Point> out = new ArrayList<>();
        try (Cursor c = open().rawQuery("SELECT num, unit, pre, type, post, city, zip, lat, lon FROM addr WHERE name = ? AND n = ? LIMIT 200", new String[]{name, String.valueOf(num)})) {
            while (c.moveToNext())
                out.add(new AddressSearch.Point(s(c, 0), num, s(c, 1), s(c, 2), name, s(c, 3), s(c, 4), s(c, 5), s(c, 6), c.getDouble(7), c.getDouble(8)));
        }
        return out;
    }

    @Override public List<AddressSearch.Range> ranges(String name) {
        List<AddressSearch.Range> out = new ArrayList<>();
        try (Cursor c = open().rawQuery("SELECT pre, type, post, zip, side, fr, tto, par, geo FROM rng WHERE name = ?", new String[]{name})) {
            while (c.moveToNext()) {
                double[][] g = AddressSearch.decode(c.getBlob(8));
                out.add(new AddressSearch.Range(s(c, 0), name, s(c, 1), s(c, 2), s(c, 3), s(c, 4).isEmpty() ? 'L' : s(c, 4).charAt(0), c.getInt(5), c.getInt(6),
                        s(c, 7).isEmpty() ? 'B' : s(c, 7).charAt(0), g[0], g[1]));
            }
        }
        return out;
    }

    private static String s(Cursor c, int i) { return c.isNull(i) ? "" : c.getString(i); }
}
