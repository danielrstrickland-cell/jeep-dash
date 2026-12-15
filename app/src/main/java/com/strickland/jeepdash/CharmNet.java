package com.strickland.jeepdash;

import android.net.Network;

import com.strickland.jeepdash.core.CharmCrawl;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.function.BooleanSupplier;

/**
 * The one door to charm.li for the download service and the page viewer: at most CharmCrawl.MAX_IN_FLIGHT requests at once
 * (one after a 429), request starts at least CharmCrawl.MIN_GAP_MS apart overall, and a shared pause when the site says
 * slow down (every caller waits, none retries early). Only https://charm.li addresses are ever requested.
 */
final class CharmNet {
    private CharmNet() { }

    static final class Res {
        final int code;               // HTTP status, or -1 when the request failed
        final byte[] data;            // the body when code is 200, else null
        final String type;            // content type, lower case, or ""
        Res(int code, byte[] data, String type) { this.code = code; this.data = data; this.type = type; }
    }

    private static final Object GATE = new Object();
    private static int inFlight, limit = CharmCrawl.MAX_IN_FLIGHT;
    private static long lastStart, pauseUntil;

    /** A new run starts with two at a time again. */
    static void resetLimit() { synchronized (GATE) { limit = CharmCrawl.MAX_IN_FLIGHT; GATE.notifyAll(); } }

    /** After a 429: one at a time for the rest of the run. */
    static void dropToOne() { synchronized (GATE) { limit = 1; } }

    static int limit() { synchronized (GATE) { return limit; } }

    /** Every caller waits until this long from now (never shortens a pause already set). */
    static void pauseAll(long ms) {
        synchronized (GATE) { pauseUntil = Math.max(pauseUntil, System.currentTimeMillis() + ms); GATE.notifyAll(); }
    }

    static long pausedFor() { synchronized (GATE) { return Math.max(0, pauseUntil - System.currentTimeMillis()); } }

    static long pauseEnd() { synchronized (GATE) { return pauseUntil; } }

    static void wake() { synchronized (GATE) { GATE.notifyAll(); } }

    private static void acquire(BooleanSupplier cancelled) throws InterruptedIOException {
        synchronized (GATE) {
            while (true) {
                if (cancelled.getAsBoolean()) throw new InterruptedIOException("stopped");
                long now = System.currentTimeMillis();
                long wait;
                if (pauseUntil > now) wait = pauseUntil - now;
                else if (inFlight >= limit) wait = 1000;
                else {
                    wait = CharmCrawl.waitMs(lastStart, now);
                    if (wait == 0) { lastStart = now; inFlight++; return; }
                }
                try { GATE.wait(Math.min(wait, 1000)); } catch (InterruptedException e) { throw new InterruptedIOException("stopped"); }
            }
        }
    }

    private static void release() { synchronized (GATE) { inFlight--; GATE.notifyAll(); } }

    /**
     * One GET of an allowed address on the given network (null: the default one), following up to 3 redirects that stay on
     * charm.li; each hop takes its own turn. Never retries: 429 and 5xx come back as the code. IOException on a network
     * failure; InterruptedIOException when cancelled.
     */
    static Res fetch(Network net, String url, int maxBytes, BooleanSupplier cancelled) throws IOException {
        String cur = url;
        for (int hop = 0; hop < 4; hop++) {
            if (!CharmCrawl.isAllowed(cur)) return new Res(404, null, "");
            acquire(cancelled);
            HttpURLConnection c = null;
            try {
                URL u = new URL(cur);
                c = (HttpURLConnection) (net == null ? u.openConnection() : net.openConnection(u));
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent", CharmCrawl.USER_AGENT);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || hop == 3) return new Res(404, null, "");
                    cur = CharmCrawl.normalize(new URL(u, loc).toString());
                    continue;
                }
                if (code != 200) return new Res(code, null, "");
                String type = c.getContentType() == null ? "" : c.getContentType().toLowerCase(java.util.Locale.ROOT);
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int k;
                    while ((k = in.read(buf)) > 0) {
                        if (cancelled.getAsBoolean()) throw new InterruptedIOException("stopped");
                        b.write(buf, 0, k);
                        if (b.size() > maxBytes) return new Res(404, null, "");
                    }
                }
                return new Res(200, b.toByteArray(), type);
            } finally {
                if (c != null) c.disconnect();
                release();
            }
        }
        return new Res(404, null, "");
    }
}
