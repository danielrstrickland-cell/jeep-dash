package com.strickland.jeepdash;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.StatFs;

import com.strickland.jeepdash.core.CountyAerial;
import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.MapStyle;

import org.maplibre.android.MapLibre;
import org.maplibre.android.module.http.HttpRequestUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;

/** The map's one-time setup (MapLibre, the network client OpenFreeMap's terms ask for) and small helpers shared by the Map tab and the gauge. */
final class MapKit {
    private MapKit() { }

    private static boolean ready;

    /** A reserved name (RFC 2606 .invalid) for the download styles; requests to it are answered on the tablet, never sent out. */
    static final String STYLE_HOST = "jeepdash-style.invalid";

    private static String styleAddress(File f) { return "https://" + STYLE_HOST + "/map/" + f.getName(); }

    /** Safe to call many times; must run before a MapView is made. */
    static synchronized void init(Context c) {
        if (ready) return;
        Context app = c.getApplicationContext();
        MapLibre.getInstance(app);
        // OpenFreeMap: a User-Agent that names the app, and at most 4 requests at once to the tile server
        final String ua = MapLimits.userAgent(versionName(app));
        Dispatcher d = new Dispatcher();
        d.setMaxRequestsPerHost(MapLimits.MAX_PARALLEL);
        d.setMaxRequests(16);
        // the USGS imagery server is a free government service: at most 3 requests at once there
        final java.util.concurrent.Semaphore usgs = new java.util.concurrent.Semaphore(MapLimits.SAT_PARALLEL);
        // the Palm Beach County imagery server: at most 2 requests at once
        final java.util.concurrent.Semaphore county = new java.util.concurrent.Semaphore(CountyAerial.PARALLEL);
        final File styles = new File(app.getFilesDir(), "map");
        OkHttpClient client = new OkHttpClient.Builder()
                .dispatcher(d)
                // MapLibre's offline downloader fetches everything through the network client, the style too, so a file:// style
                // never downloads anything. The download styles get an https address on a reserved name that never leaves the tablet,
                // answered here from the files the app wrote.
                .addInterceptor(chain -> {
                    okhttp3.Request req = chain.request();
                    if (!STYLE_HOST.equals(req.url().host())) return chain.proceed(req);
                    String name = req.url().pathSegments().isEmpty() ? "" : req.url().pathSegments().get(req.url().pathSegments().size() - 1);
                    File f = new File(styles, name);
                    if (!name.startsWith("download-style") || !f.isFile()) {
                        return new okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1).code(404).message("no style")
                                .body(okhttp3.ResponseBody.create(new byte[0], null)).build();
                    }
                    byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                    return new okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                            .header("Content-Type", "application/json")
                            .body(okhttp3.ResponseBody.create(b, okhttp3.MediaType.parse("application/json"))).build();
                })
                .addInterceptor(chain -> {
                    okhttp3.Request req = chain.request().newBuilder().header("User-Agent", ua).build();
                    final java.util.concurrent.Semaphore gate = MapLimits.SAT_HOST.equals(req.url().host()) ? usgs
                            : CountyAerial.HOST.equals(req.url().host()) ? county : null;
                    if (gate == null) return chain.proceed(req);
                    try {
                        gate.acquire();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("interrupted");
                    }
                    try {
                        return chain.proceed(req);
                    } finally {
                        gate.release();
                    }
                })
                .build();
        HttpRequestUtil.setOkHttpClient(client);
        ready = true;
    }

    static String versionName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return null;
        }
    }

    /**
     * The style the offline downloads use, as an address the app answers itself (a download takes a style address, not JSON text). It has the same
     * sources as every look, so the tiles it fetches are the ones every look shows. Rewritten each time so it follows the app.
     */
    static String downloadStyleUrl(Context c) throws IOException {
        File dir = new File(c.getFilesDir(), "map");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder " + dir);
        File f = new File(dir, "download-style.json");
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(MapStyle.build(MapStyle.Theme.DARK, true).getBytes(StandardCharsets.UTF_8));
        }
        return styleAddress(f);
    }

    /** The map download style without terrain (terrain has its own download), as an address the app answers itself. */
    static String vecDownloadStyleUrl(Context c) throws IOException { return styleFile(c, "download-style-vec.json", MapStyle.buildVectorDownload()); }

    /** The terrain download style (elevation tiles only), as an address the app answers itself. */
    static String demDownloadStyleUrl(Context c) throws IOException { return styleFile(c, "download-style-dem.json", MapStyle.buildTerrainDownload()); }

    private static String styleFile(Context c, String name, String json) throws IOException {
        File dir = new File(c.getFilesDir(), "map");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder " + dir);
        File f = new File(dir, name);
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return styleAddress(f);
    }

    /** The satellite download style (imagery only), as an address the app answers itself. */
    static String satDownloadStyleUrl(Context c) throws IOException {
        File dir = new File(c.getFilesDir(), "map");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder " + dir);
        File f = new File(dir, "download-style-sat.json");
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(MapStyle.buildSatelliteDownload().getBytes(StandardCharsets.UTF_8));
        }
        return styleAddress(f);
    }

    /** The county photo download style (that source only, down to maxZoom), as an address the app answers itself. */
    static String countyDownloadStyleUrl(Context c, int maxZoom) throws IOException { return styleFile(c, "download-style-county-z" + maxZoom + ".json", MapStyle.buildCountyDownload(maxZoom)); }

    /** The folder for what the map keeps on the tablet (spots, public land, search index). */
    static File dir(Context c, String sub) {
        File d = new File(new File(c.getFilesDir(), "map"), sub);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** The public land fill's hatch: diagonal green lines on a faint green, a 32 px tile that repeats without a seam. */
    static Bitmap hatch(float density) {
        int s = 32;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0x2b2fa05a);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xcc3ddc84);
        p.setStrokeWidth(2.2f * Math.max(1f, density / 2f));
        p.setStyle(Paint.Style.STROKE);
        c.drawLine(0, s, s, 0, p);
        c.drawLine(-s / 2f, s / 2f, s / 2f, -s / 2f, p);
        c.drawLine(s / 2f, s * 1.5f, s * 1.5f, s / 2f, p);
        return b;
    }

    /** Free bytes where the offline tiles are kept. */
    static long freeBytes(Context c) {
        try {
            StatFs fs = new StatFs(c.getFilesDir().getAbsolutePath());
            return fs.getAvailableBytes();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** True on Wi-Fi or any other unmetered network (what "Wi-Fi only" allows). */
    static boolean onWifi(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            Network n = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean online(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            Network n = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The Jeep's arrow (points up = north when the rotation is 0). */
    static Bitmap arrow(float density) {
        int s = Math.round(46 * density);
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Path p = new Path();
        p.moveTo(s * 0.5f, s * 0.06f);
        p.lineTo(s * 0.84f, s * 0.90f);
        p.lineTo(s * 0.5f, s * 0.70f);
        p.lineTo(s * 0.16f, s * 0.90f);
        p.close();
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(0xffffffff);
        paint.setStyle(Paint.Style.FILL);
        c.drawPath(p, paint);
        paint.setColor(0xff0b1220);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.5f * density);
        paint.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(p, paint);
        return b;
    }
}
