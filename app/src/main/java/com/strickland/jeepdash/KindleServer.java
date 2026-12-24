package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.JeepDriveReport;
import com.strickland.jeepdash.core.KeyOnCheck;
import com.strickland.jeepdash.core.KindleBoard;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.ParkedDrain;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The Kindle board's web server: plain HTTP on port 8080 for the Paperwhite's old browser (see core KindleBoard).
 * GET / or /board is the page, /board.png the same board as an 8-bit grayscale picture, /status.json the data.
 * Written on java.net.ServerSocket, one request at a time on one background thread, a 5 s read limit, only GET,
 * and only clients on the local network (the tablet's hotspot or Wi-Fi). Off until the "Kindle board" setting is on.
 * Started at app start and by the link service, so it runs while the screen is off.
 */
final class KindleServer {
    static final String PREF = "kindle_board", REFRESH_RUNNING_PREF = "kindle_refresh_running", REFRESH_PARKED_PREF = "kindle_refresh_parked";
    private static final int READ_MS = 5000, MAX_REQUEST = 8192;
    private static final String TAG = "KINDLE";
    private static KindleServer inst;

    private final Context app;
    private final SharedPreferences prefs;
    private ServerSocket server;
    private Thread thread;

    private KindleServer(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE);
    }

    static synchronized KindleServer get(Context c) {
        if (inst == null) inst = new KindleServer(c);
        return inst;
    }

    boolean wanted() { return prefs.getBoolean(PREF, false); }

    synchronized boolean running() { return server != null && !server.isClosed(); }

    /** Starts the server when the setting is on (safe to call again and again). */
    synchronized void startIfWanted() { if (wanted()) start(); }

    /** Turns the setting on or off and starts or stops the server to match. */
    synchronized void setWanted(boolean on) {
        prefs.edit().putBoolean(PREF, on).apply();
        if (on) start(); else stop();
    }

    synchronized boolean start() {
        if (running()) return true;
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(InetAddress.getByName("0.0.0.0"), KindleBoard.PORT));
            server = ss;
            Thread t = new Thread(() -> serve(ss), "kindle-board");
            t.setDaemon(true);
            thread = t;
            t.start();
            Diag.info(TAG, "Kindle board listening on port " + KindleBoard.PORT);
            return true;
        } catch (IOException | RuntimeException e) {
            Diag.warn(TAG, "Kindle board could not start: " + e);
            server = null;
            return false;
        }
    }

    synchronized void stop() {
        ServerSocket ss = server;
        server = null;
        thread = null;
        if (ss != null) {
            try { ss.close(); } catch (IOException ignored) { }
            Diag.info(TAG, "Kindle board stopped");
        }
    }

    // ---------------- serving ----------------

    private void serve(ServerSocket ss) {
        while (!ss.isClosed()) {
            Socket s = null;
            try {
                s = ss.accept();
                s.setSoTimeout(READ_MS);
                if (!local(s.getInetAddress())) continue;               // finally closes it
                handle(s);
            } catch (IOException e) {
                if (ss.isClosed()) break;
            } catch (RuntimeException e) {
                Diag.warn(TAG, "request failed: " + e);
            } finally {
                if (s != null) try { s.close(); } catch (IOException ignored) { }
            }
        }
    }

    /** Only the local network: private addresses (the hotspot's are 192.168.x, 10.x or 172.16-31.x) and the tablet itself. */
    static boolean local(InetAddress a) {
        return a != null && (a.isSiteLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress());
    }

    private void handle(Socket s) throws IOException {
        String head = readHead(new java.io.BufferedInputStream(s.getInputStream(), 1024));
        if (head == null) return;
        String line = head.split("\r?\n", 2)[0];
        String[] parts = line.split(" ");
        OutputStream out = s.getOutputStream();
        if (parts.length < 2) { send(out, 400, "text/plain", "Bad request\n".getBytes(StandardCharsets.UTF_8)); return; }
        if (!parts[0].equals("GET")) { send(out, 405, "text/plain", "Only GET\n".getBytes(StandardCharsets.UTF_8)); return; }
        String path = parts[1];
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        try {
            switch (path) {
                case "/":
                case "/board":
                case "/index.html":
                    send(out, 200, "text/html; charset=utf-8", KindleBoard.html(collect()).getBytes(StandardCharsets.UTF_8));
                    break;
                case "/board.png":
                    send(out, 200, "image/png", KindleRender.png(KindleBoard.board(collect())));
                    break;
                case "/status.json":
                    send(out, 200, "application/json; charset=utf-8", KindleBoard.json(collect()).getBytes(StandardCharsets.UTF_8));
                    break;
                default:
                    send(out, 404, "text/plain", "Not found\n".getBytes(StandardCharsets.UTF_8));
            }
        } catch (RuntimeException e) {
            Diag.warn(TAG, "page failed: " + e);
            send(out, 500, "text/plain", "Error\n".getBytes(StandardCharsets.UTF_8));
        }
    }

    /** The request line and headers (up to the blank line); null when the client sent nothing, or too much, or went quiet. */
    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int last4 = 0, c;
        try {
            while (b.size() < MAX_REQUEST && (c = in.read()) >= 0) {
                b.write(c);
                last4 = (last4 << 8) | c;
                if (last4 == 0x0d0a0d0a || (last4 & 0xffff) == 0x0a0a) return b.toString("ISO-8859-1");    // blank line: CRLF CRLF or LF LF
            }
        } catch (SocketTimeoutException e) {
            return null;
        }
        return null;
    }

    private static void send(OutputStream out, int code, String type, byte[] body) throws IOException {
        String reason = code == 200 ? "OK" : code == 400 ? "Bad Request" : code == 404 ? "Not Found" : code == 405 ? "Method Not Allowed" : "Server Error";
        String head = "HTTP/1.0 " + code + " " + reason + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n" + (code == 405 ? "Allow: GET\r\n" : "") + "\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    // ---------------- the data: only what the app has stored or reads live ----------------

    KindleBoard.Data collect() {
        KindleBoard.Data d = new KindleBoard.Data();
        d.nowMs = System.currentTimeMillis();
        d.tz = TimeZone.getDefault();
        LinkService svc = LinkService.current();
        boolean live = svc != null && svc.status() == LinkService.Status.LIVE;
        d.connected = live;
        if (live) {
            LiveValues v = svc.values();
            long t = LinkService.now();
            d.running = KeyOnCheck.engineRunning(v.get("rpm", t));
            Double volts = v.get("batt_v", t);
            if (volts == null) volts = v.get(Catalog.SOCKET_V, t);
            d.liveVolts = volts;
        }
        ParkedDrain pd = ParkedDrain.parse(prefs.getString(LinkService.PARKED_PREF, ""));
        d.parkedVolts = pd.lastVolts();
        d.parkedVoltsAtMs = pd.lastWallMs();
        List<JeepDriveReport> drives = JeepDriveReport.parseAll(prefs.getString(LinkService.JEEP_DRIVE_REPORTS_PREF, ""));
        KindleBoard.fillDrive(d, drives);
        d.stallAlert = com.strickland.jeepdash.core.EngineStop.boardAlert(
                com.strickland.jeepdash.core.EngineStop.parseAll(prefs.getString(LinkService.ENGINE_STOPS_PREF, "")), System.currentTimeMillis(),
                ms -> { java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("h:mm a", java.util.Locale.US); f.setTimeZone(d.tz); return f.format(new java.util.Date(ms)); });
        KindleBoard.fillMaint(d, MaintStore.get(app).m, java.time.LocalDate.now());
        CodeHistoryStore.fill(app, d);
        d.refreshSeconds = KindleBoard.refreshSeconds(live || d.running, prefs.getInt(REFRESH_RUNNING_PREF, 0), prefs.getInt(REFRESH_PARKED_PREF, 0));
        return d;
    }

    // ---------------- the address to type on the Kindle ----------------

    /** "http://192.168.43.1:8080/  (ap0)" for each IPv4 address of the tablet that is up (the hotspot's is often on ap0, wlan1 or swlan0). */
    static List<String> urls() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address && !a.isLoopbackAddress())
                        out.add(String.format(Locale.US, "http://%s:%d/  (%s)", a.getHostAddress(), KindleBoard.PORT, ni.getName()));
            }
        } catch (IOException | RuntimeException ignored) {
            // no list: the dialog says so
        }
        return out;
    }
}
