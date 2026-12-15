package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.AddressSearch;
import com.strickland.jeepdash.core.AddressSources;
import com.strickland.jeepdash.core.AddressSources.County;
import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.MapDl;
import com.strickland.jeepdash.core.TigerAddr;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/**
 * Downloads and stores one county's address pack in {@link AddressDb}: the Census TIGER/Line address ranges (one zip, the fallback that
 * covers every road) and the county's address points (paged ArcGIS queries, 1,000 a page, carried on from the stored offset after a
 * pause). Used by {@link AddressJob} (standalone, on its own lane) and by the map area download's "Address search (county)" layer.
 * Each call to {@link #step} does at most about the given time and says how far it is; a piece that failed is reported with its reason and
 * the next call retries only what is missing. Real data only: nothing is stored that the services did not send.
 */
final class AddressPack {
    private AddressPack() { }

    static final class Result {
        boolean done;
        String error = "";
        long bytes;
        double frac;
        String detail = "";
    }

    private static final String RNG_DONE = "rng_done", PTS_DONE = "pts_done", PTS_OFFSET = "pts_offset", PTS_TOTAL = "pts_total", PTS_SERVICE = "pts_service",
            DL_BYTES = "dl_bytes", DONE_MS = "done_ms", RNG_YEAR = "rng_year";

    static boolean complete(Context c, County cty) {
        AddressDb db = new AddressDb(c);
        try {
            return db.file().isFile() && db.metaLong(cty.fips, DONE_MS) > 0;
        } catch (RuntimeException e) {
            return false;
        } finally {
            db.close();
        }
    }

    /** "412,345 address points + 88,120 ranges · 63 MB downloaded", or "" when this county has no finished pack. */
    static String summary(Context c, County cty) {
        AddressDb db = new AddressDb(c);
        try {
            if (!db.file().isFile() || db.metaLong(cty.fips, DONE_MS) <= 0) return "";
            long pts = db.count(cty.fips, "addr"), rng = db.count(cty.fips, "rng");
            return String.format(Locale.US, "%,d address points + %,d ranges · %s downloaded · %s", pts, rng, MapDl.mb(db.metaLong(cty.fips, DL_BYTES)),
                    MapDl.date(db.metaLong(cty.fips, DONE_MS)));
        } catch (RuntimeException e) {
            return "";
        } finally {
            db.close();
        }
    }

    static void delete(Context c, County cty) {
        AddressDb db = new AddressDb(c);
        try { db.deleteCounty(cty.fips); } finally { db.close(); }
    }

    /** The start of the pack again: used by "Download again". */
    static void reset(Context c, County cty) {
        AddressDb db = new AddressDb(c);
        try { db.deleteCounty(cty.fips); } finally { db.close(); }
    }

    static Result step(Context c, County cty, boolean wifiOnly, BooleanSupplier cancelled, long budgetMs) throws DownloadJob.Stopped {
        Result res = new Result();
        AddressDb db = new AddressDb(c);
        long end = System.currentTimeMillis() + budgetMs;
        StringBuilder errors = new StringBuilder();
        try {
            final long[] bytes = {db.metaLong(cty.fips, DL_BYTES)};
            if (!"1".equals(db.meta(cty.fips, RNG_DONE))) {
                String e = ranges(c, db, cty, wifiOnly, cancelled, bytes);
                if (e != null) errors.append("Address ranges (Census TIGER/Line): ").append(e);
            }
            boolean hasPoints = cty.pointServices.length > 0;
            if (hasPoints && !"1".equals(db.meta(cty.fips, PTS_DONE)) && System.currentTimeMillis() < end) {
                String e = points(c, db, cty, wifiOnly, cancelled, bytes, end);
                if (e != null) { if (errors.length() > 0) errors.append("; "); errors.append("Address points: ").append(e); }
            }
            db.putMeta(cty.fips, DL_BYTES, String.valueOf(bytes[0]));
            res.bytes = bytes[0];
            boolean rngOk = "1".equals(db.meta(cty.fips, RNG_DONE)), ptsOk = !hasPoints || "1".equals(db.meta(cty.fips, PTS_DONE));
            long total = db.metaLong(cty.fips, PTS_TOTAL), off = db.metaLong(cty.fips, PTS_OFFSET);
            double pf = !hasPoints ? 1 : ptsOk ? 1 : total > 0 ? Math.min(0.99, off / (double) total) : 0;
            res.frac = hasPoints ? (rngOk ? 0.15 : 0) + 0.85 * pf : (rngOk ? 1 : 0);
            res.detail = (rngOk ? "ranges ready" : "ranges") + (hasPoints ? ", points " + String.format(Locale.US, "%,d", off) + (total > 0 ? " of " + String.format(Locale.US, "%,d", total) : "") : "");
            if (errors.length() > 0) { res.error = errors.toString(); return res; }
            if (rngOk && ptsOk) {
                db.rebuildNames();
                db.putMeta(cty.fips, DONE_MS, String.valueOf(System.currentTimeMillis()));
                res.done = true;
                res.frac = 1;
                Diag.info(MapDl.LOG_TAG, MapDl.ev(cty.name, null, "address pack done", summary(c, cty)));
            }
            return res;
        } catch (DownloadJob.Stopped s) {
            throw s;
        } catch (RuntimeException e) {
            res.error = "could not store the addresses: " + e.getMessage();
            Diag.warn(MapDl.LOG_TAG, cty.name + " | address pack | " + e);
            return res;
        } finally {
            db.close();
        }
    }

    // ---------------- TIGER ranges ----------------

    private static String ranges(Context c, AddressDb db, County cty, boolean wifiOnly, BooleanSupplier cancelled, long[] bytes) throws DownloadJob.Stopped {
        String last = "no TIGER/Line file found for " + cty.name;
        for (int year : AddressSources.TIGER_YEARS) {
            String url = AddressSources.tigerUrl(cty, year);
            byte[] zip;
            try {
                DownloadService.progress(cty.shortName + " address ranges (TIGER " + year + ")", 0, 1000);
                zip = MapNet.get(c, url, wifiOnly, cancelled, n -> bytes[0] += n);
            } catch (MapNet.Failed f) {
                if (f.code == 404) { last = "Census has no " + year + " file for this county (server said 404)"; continue; }
                return f.getMessage();
            } catch (IOException e) {
                return MapNet.reason(e);
            }
            try {
                TigerAddr.Files f = TigerAddr.read(zip);
                zip = null;
                db.clear(cty.fips, "rng");
                int n = f.size();
                for (int i = 0; i < n; i += 4000) {
                    if (cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
                    List<AddressSearch.Range> part = TigerAddr.ranges(f.rows, f.lines, i, Math.min(n, i + 4000));
                    db.insertRanges(cty.fips, part);
                }
                if (db.count(cty.fips, "rng") == 0) return "the TIGER " + year + " file had no address ranges";
                db.putMeta(cty.fips, RNG_YEAR, String.valueOf(year));
                db.putMeta(cty.fips, RNG_DONE, "1");
                Diag.info(MapDl.LOG_TAG, MapDl.ev(cty.name, null, "address ranges", db.count(cty.fips, "rng") + " ranges, TIGER " + year));
                return null;
            } catch (IOException | RuntimeException e) {
                db.clear(cty.fips, "rng");
                return "the TIGER " + year + " file could not be read (" + e.getMessage() + ")";
            }
        }
        return last;
    }

    // ---------------- county points ----------------

    private static String points(Context c, AddressDb db, County cty, boolean wifiOnly, BooleanSupplier cancelled, long[] bytes, long end) throws DownloadJob.Stopped {
        int svc = (int) db.metaLong(cty.fips, PTS_SERVICE);
        long offset = db.metaLong(cty.fips, PTS_OFFSET);
        String lastError = "no service answered";
        for (; svc < cty.pointServices.length; svc++) {
            String service = cty.pointServices[svc];
            try {
                if (offset == 0) {
                    db.clear(cty.fips, "addr");
                    long total = -1;
                    try { total = AddressSources.countIn(MapNet.getText(c, AddressSources.countUrl(cty, service), wifiOnly, cancelled, n -> bytes[0] += n)); }
                    catch (IOException ignored) { /* the count is only for the progress bar */ }
                    db.putMeta(cty.fips, PTS_TOTAL, String.valueOf(Math.max(0, total)));
                }
                db.putMeta(cty.fips, PTS_SERVICE, String.valueOf(svc));
                int off = (int) offset;
                while (off >= 0) {
                    if (cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
                    String page = MapNet.getText(c, AddressSources.pointsUrl(cty, service, off), wifiOnly, cancelled, n -> bytes[0] += n);
                    AddressSources.Page p = AddressSources.parsePage(page, cty.fields);
                    if (p.error != null) throw new IOException(p.error);
                    db.insertPoints(cty.fips, p.points);
                    int next = AddressSources.nextOffset(off, p.features, p.exceeded);
                    long total = db.metaLong(cty.fips, PTS_TOTAL);
                    db.putMeta(cty.fips, PTS_OFFSET, String.valueOf(next < 0 ? off + p.features : next));
                    db.putMeta(cty.fips, DL_BYTES, String.valueOf(bytes[0]));
                    DownloadService.progress(cty.shortName + " address points " + String.format(Locale.US, "%,d", off + p.features) + (total > 0 ? " of " + String.format(Locale.US, "%,d", total) : ""),
                            total > 0 ? (int) Math.min(990, (off + p.features) * 1000L / total) : 0, 1000);
                    off = next;
                    if (off >= 0 && System.currentTimeMillis() > end) return null;          // the next step carries on from the stored offset
                }
                if (db.count(cty.fips, "addr") == 0) throw new IOException("the service returned no usable addresses");
                db.putMeta(cty.fips, PTS_DONE, "1");
                Diag.info(MapDl.LOG_TAG, MapDl.ev(cty.name, null, "address points", db.count(cty.fips, "addr") + " points from " + service));
                return null;
            } catch (DownloadJob.Stopped s) {
                throw s;
            } catch (IOException | RuntimeException e) {
                lastError = MapNet.reason(e);
                if (svc + 1 < cty.pointServices.length) { offset = 0; db.putMeta(cty.fips, PTS_OFFSET, "0"); }
                else return lastError;
            }
        }
        return lastError;
    }
}
