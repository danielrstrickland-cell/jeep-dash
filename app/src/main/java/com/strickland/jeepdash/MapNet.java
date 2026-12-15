package com.strickland.jeepdash;

import android.content.Context;
import android.net.Network;

import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.MapDl;
import com.strickland.jeepdash.core.MapLimits;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * The map's own small downloads (public land pages, FWC pages, terrain tiles for contours) run inside the shared download service: every
 * request waits for an allowed network (Wi-Fi when the job is Wi-Fi only) through {@link DownloadService#awaitNetwork}, goes out on that
 * network, and a busy or failing server is retried after a short wait. A failure carries its plain-words reason ({@link MapDl}).
 */
final class MapNet {
    private MapNet() { }

    /** A request that failed for good: the message is the reason in plain words ("server said 403 (refused)"). */
    static final class Failed extends IOException {
        final int code;

        Failed(String reason, int code) { super(reason); this.code = code; }
    }

    static byte[] get(Context c, String url, boolean wifiOnly, BooleanSupplier cancelled, LongConsumer bytesSoFar) throws IOException, DownloadJob.Stopped {
        String ua = MapLimits.userAgent(MapKit.versionName(c));
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            if (cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
            Network n = DownloadService.awaitNetwork(wifiOnly, cancelled);
            HttpURLConnection h = null;
            try {
                h = (HttpURLConnection) n.openConnection(new URL(url));
                h.setConnectTimeout(20000);
                h.setReadTimeout(60000);
                h.setRequestProperty("User-Agent", ua);
                h.setRequestProperty("Accept", "application/json, application/geo+json, image/png, */*");
                int code = h.getResponseCode();
                if (code == 429 || code >= 500) {
                    last = new Failed(MapDl.http(code), code);
                } else if (code != 200) {
                    throw new Failed(MapDl.http(code), code);
                } else {
                    try (InputStream in = h.getInputStream()) {
                        ByteArrayOutputStream o = new ByteArrayOutputStream(Math.max(1024, h.getContentLength()));
                        byte[] b = new byte[32768];
                        int r;
                        while ((r = in.read(b)) > 0) {
                            if (cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
                            o.write(b, 0, r);
                            if (bytesSoFar != null) bytesSoFar.accept(r);
                        }
                        return o.toByteArray();
                    }
                }
            } catch (Failed f) {
                throw f;
            } catch (IOException | RuntimeException e) {
                last = new IOException(MapDl.exception(e.getClass().getName(), e.getMessage()), e);
            } finally {
                if (h != null) h.disconnect();
            }
            DownloadService.sleep(2000L * (attempt * 3 + 1), cancelled);
        }
        throw last == null ? new IOException("the download failed") : last;
    }

    static String getText(Context c, String url, boolean wifiOnly, BooleanSupplier cancelled, LongConsumer bytesSoFar) throws IOException, DownloadJob.Stopped {
        return new String(get(c, url, wifiOnly, cancelled, bytesSoFar), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** The reason text for any exception from a download. */
    static String reason(Throwable t) {
        if (t instanceof Failed) return t.getMessage();
        return MapDl.exception(t.getClass().getName(), t.getMessage());
    }
}
