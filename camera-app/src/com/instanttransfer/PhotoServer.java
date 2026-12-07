package com.instanttransfer;

import android.media.ExifInterface;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Minimal HTTP/1.0 server for the phone app.
 *
 *   GET /api/info                     camera info, card space, mode
 *   GET /api/photos                   all shots, newest first, with the list generation
 *   GET /api/wait?gen=N               long poll: answers when the list differs from N (max 25 s)
 *   GET /api/delete?file=F/NAME.EXT   deletes one file from the card
 *   GET /api/delete?shot=F/BASE        deletes a whole shot through the camera's image database
 *   GET /api/dbprobe                  what the camera's image database offers (diagnostics)
 *   POST /api/update                  body: a new AlphaLink camera APK; installs it if the camera allows
 *   GET /api/updatelog                the last update's outcome and the system install log (diagnostics)
 *   GET /api/stop                     background mode: stop and turn Wi-Fi off
 *   GET /api/crashlog                 errors AlphaLink caught on the camera (diagnostics)
 *   GET /thumb/FOLDER/BASE            small JPEG (embedded thumbnail)
 *   GET /preview/FOLDER/BASE          ~1616x1080 JPEG (embedded preview, falls back to full JPG)
 *   GET /file/FOLDER/NAME.JPG|.ARW    original file; supports Range and adaptive deflate
 */
public class PhotoServer {
    public interface Listener {
        void onTransfer(String name, long bytes, long millis, boolean compressed);
        void onSending(String name, long sent, long total);
        /** A send ended early: the phone hung up or the card read failed. */
        void onStopped(String name);
        void onClient(String address);
    }

    public static final int PORT = 8080;

    /** Battery percentage if the camera reports one to apps, else -1. */
    public volatile int battery = -1;

    /** "phone" in the app, "background" in the background service. */
    public volatile String mode = "phone";
    /** Send as you shoot: the phone gives a network to join (its hotspot or the home Wi-Fi). */
    /** ip, gw, mask: a fixed address on the phone's hotspot (no DHCP), or null. */
    public interface Network { boolean use(String ssid, String pass, String ip, String gw, String mask); }
    /** Null in the background service. */
    public volatile Network onNetwork;
    /** Runs when the phone asks the background service to stop. */
    public volatile Runnable onStopRequest;
    /** The last stop request asked to leave Wi-Fi on (the camera app is taking over). */
    public volatile boolean stopKeepsWifi;
    /** Last time a phone asked for anything, for the background idle timer. */
    public volatile long lastRequestAt = System.currentTimeMillis();
    /** For the image database and updates; null in the background service. */
    public volatile android.content.Context ctx;
    /** Opens the camera's installer screen; null in the background service. */
    public volatile Updater.Launcher launcher;
    /** Stable id of this camera, so the phone can tell cameras apart. */
    public volatile String cameraId;
    public volatile int appVersion;
    public volatile String appVersionName = "";
    private static final int SAMPLE = 512 * 1024;
    private static final double MIN_SAVING = 0.05; // compress only if it saves at least 5%
    private static final int BUF = 64 * 1024;

    private final CardScanner scanner;
    private final Listener listener;
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private Thread acceptThread;
    private volatile boolean running;

    public PhotoServer(CardScanner scanner, Listener listener) {
        this.scanner = scanner;
        this.listener = listener;
    }

    public synchronized void start() throws IOException {
        if (running)
            return;
        serverSocket = new ServerSocket(PORT);
        serverSocket.setReuseAddress(true);
        pool = Executors.newFixedThreadPool(12); // keep-alive connections each hold a thread
        running = true;
        acceptThread = new Thread(new Runnable() {
            public void run() {
                while (running) {
                    try {
                        final Socket s = serverSocket.accept();
                        pool.execute(new Runnable() {
                            public void run() {
                                handle(s);
                            }
                        });
                    } catch (Throwable e) { // never let the server's thread die: the camera would stop answering
                        if (running) {
                            Guard.record("accept", e);
                            try { Thread.sleep(100); } catch (InterruptedException ignored) {}
                        }
                    }
                }
            }
        }, "http-accept");
        acceptThread.start();
        Log.i("Server listening on " + PORT);
    }

    public synchronized void stop() {
        running = false;
        try {
            if (serverSocket != null)
                serverSocket.close();
        } catch (IOException ignored) {}
        if (pool != null)
            pool.shutdownNow();
    }

    // ---------------------------------------------------------------- request handling

    private static class Request {
        String method;
        String path;
        boolean version11;
        Map<String, String> query = new HashMap<String, String>();
        Map<String, String> headers = new HashMap<String, String>();
    }

    /** Per-request connection state: keep the TCP connection open for the next request? */
    private static final ThreadLocal<boolean[]> KEEP = new ThreadLocal<boolean[]>() {
        @Override
        protected boolean[] initialValue() { return new boolean[2]; } // [0] client wants keep-alive, [1] must close
    };

    private void handle(Socket socket) {
        OutputStream out = null;
        try {
            socket.setTcpNoDelay(true);
            socket.setSendBufferSize(256 * 1024);
            socket.setSoTimeout(15000); // idle keep-alive connections close after 15 s
            InputStream in = new BufferedInputStream(socket.getInputStream(), 4096);
            out = new BufferedOutputStream(socket.getOutputStream(), BUF);
            boolean first = true;
            while (running) {
                Request req = parse(in);
                if (req == null)
                    return;
                if (first && listener != null)
                    listener.onClient(socket.getInetAddress().getHostAddress());
                first = false;
                boolean[] k = KEEP.get();
                String conn = req.headers.get("connection");
                k[0] = req.version11 ? (conn == null || !conn.equalsIgnoreCase("close")) : (conn != null && conn.equalsIgnoreCase("keep-alive"));
                k[1] = false;
                try {
                    route(req, in, out);
                } catch (IOException e) {
                    throw e;
                } catch (Throwable e) { // a bug or out of memory: answer with the error, keep serving
                    Guard.record("request " + req.path, e);
                    try { text(out, 500, "Camera error: " + e); } catch (Throwable ignored) {}
                    return;
                }
                out.flush();
                if (!k[0] || k[1])
                    return;
            }
        } catch (SocketException e) {
            // phone went away; normal
        } catch (Throwable e) {
            Guard.record("request", e);
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private Request parse(InputStream in) throws IOException {
        String line = readLine(in);
        if (line == null)
            return null;
        String[] parts = line.split(" ");
        if (parts.length < 2)
            return null;
        Request r = new Request();
        r.method = parts[0];
        r.version11 = parts.length > 2 && parts[2].trim().equals("HTTP/1.1");
        String target = parts[1];
        int q = target.indexOf('?');
        r.path = q >= 0 ? target.substring(0, q) : target;
        if (q >= 0) {
            for (String kv : target.substring(q + 1).split("&")) {
                int eq = kv.indexOf('=');
                if (eq > 0)
                    r.query.put(kv.substring(0, eq), kv.substring(eq + 1));
            }
        }
        String h;
        int n = 0;
        while ((h = readLine(in)) != null && h.length() > 0 && n++ < 64) {
            int c = h.indexOf(':');
            if (c > 0)
                r.headers.put(h.substring(0, c).trim().toLowerCase(Locale.US), h.substring(c + 1).trim());
        }
        return r;
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n')
                break;
            if (c != '\r')
                sb.append((char) c);
            if (sb.length() > 8192)
                throw new IOException("header too long");
        }
        return (c < 0 && sb.length() == 0) ? null : sb.toString();
    }

    private void route(Request req, InputStream in, OutputStream out) throws IOException, JSONException {
        if (req.method.equals("POST") && req.path.equals("/api/update")) {
            lastRequestAt = System.currentTimeMillis();
            receiveUpdate(req, in, out);
            return;
        }
        if (!req.method.equals("GET") && !req.method.equals("HEAD")) {
            text(out, 405, "Method Not Allowed");
            return;
        }
        String p = req.path;
        lastRequestAt = System.currentTimeMillis();
        if (p.equals("/api/info")) {
            JSONObject o = new JSONObject();
            o.put("app", "AlphaLink");
            o.put("api", 2);
            o.put("model", Build.MODEL);
            o.put("mode", mode);
            o.put("gen", scanner.getGeneration());
            if (battery >= 0) o.put("battery", battery);
            if (cameraId != null) o.put("id", cameraId);
            o.put("time", System.currentTimeMillis());
            SonyClock.describe(o); // the clock written into photos
            o.put("version", appVersion);
            o.put("versionName", appVersionName);
            if (Guard.last() != null) { // an error AlphaLink caught on the camera, for the phone to show
                o.put("problem", Guard.last());
                o.put("problemAt", Guard.lastAt());
            }
            if (ctx != null) {
                String[] u = Updater.status(ctx);
                if (u != null) {
                    JSONObject up = new JSONObject();
                    up.put("state", u[0]);
                    up.put("via", u[1]);
                    up.put("message", u[2]);
                    up.put("time", Long.parseLong(u[3]));
                    o.put("update", up);
                }
            }
            try {
                android.os.StatFs st = new android.os.StatFs(scanner.getDcim().getParent());
                o.put("cardFree", (long) st.getAvailableBlocks() * st.getBlockSize());
                o.put("cardSize", (long) st.getBlockCount() * st.getBlockSize());
            } catch (Throwable ignored) {}
            json(out, o);
        } else if (p.equals("/api/clock")) { // set the camera's clock: ?utc=MS[&tz=MINUTES]
            long utc = parseLong(req.query.get("utc"), -1);
            long tz = parseLong(req.query.get("tz"), Integer.MIN_VALUE);
            if (utc <= 0) { text(out, 400, "utc missing"); return; }
            long raw = parseLong(req.query.get("raw"), Integer.MIN_VALUE), dst = parseLong(req.query.get("dst"), Integer.MIN_VALUE);
            JSONObject r = SonyClock.set(ctx, utc, (int) tz, (int) raw, (int) dst);
            Log.i("Clock: " + r);
            json(out, r);
        } else if (p.equals("/api/photos")) {
            json(out, photoList());
        } else if (p.equals("/api/wait")) {
            long known = parseLong(req.query.get("gen"), -1);
            scanner.waitForChange(known, 25000);
            json(out, photoList());
        } else if (p.equals("/api/network")) {
            Network n = onNetwork;
            String ss = req.query.get("ssid"), pw = req.query.get("pass");
            JSONObject o = new JSONObject();
            o.put("ok", n != null && ss != null && pw != null
                    && n.use(java.net.URLDecoder.decode(ss, "UTF-8"), java.net.URLDecoder.decode(pw, "UTF-8"),
                            req.query.get("ip"), req.query.get("gw"), req.query.get("mask")));
            json(out, o);
        } else if (p.equals("/api/stop")) {
            JSONObject o = new JSONObject();
            o.put("stopping", onStopRequest != null);
            stopKeepsWifi = "keep".equals(req.query.get("wifi"));
            json(out, o);
            out.flush();
            final Runnable r = onStopRequest;
            if (r != null) new Thread(r, "stop").start();
        } else if (p.equals("/api/delete")) {
            if (req.query.get("shot") != null) deleteShot(out, req.query.get("shot"));
            else deleteFile(out, req.query.get("file"));
        } else if (p.equals("/api/updatelog")) {
            JSONObject o = new JSONObject();
            String[] u = ctx == null ? null : Updater.status(ctx);
            if (u != null) {
                o.put("state", u[0]);
                o.put("via", u[1]);
                o.put("message", u[2]);
            }
            if (ctx != null) {
                o.put("installer", Updater.hasInstaller(ctx));
                o.put("log", Updater.rootLog(ctx));
            }
            json(out, o);
        } else if (p.equals("/api/crashlog")) {
            text(out, 200, Guard.read());
        } else if (p.equals("/api/dbprobe")) {
            json(out, Avindex.probe(ctx));
        } else if (p.startsWith("/thumb/") || p.startsWith("/preview/")) {
            boolean thumb = p.startsWith("/thumb/");
            String[] seg = p.substring(thumb ? 7 : 9).split("/");
            if (seg.length != 2 || !safe(seg[0]) || !safe(seg[1])) {
                text(out, 400, "Bad path");
                return;
            }
            CardScanner.Shot s = scanner.find(seg[0], seg[1]);
            if (s == null) {
                text(out, 404, "Not found");
                return;
            }
            sendEmbedded(out, s, thumb);
        } else if (p.startsWith("/file/")) {
            String[] seg = p.substring(6).split("/");
            if (seg.length != 2 || !safe(seg[0])) {
                text(out, 400, "Bad path");
                return;
            }
            String name = seg[1];
            int dot = name.lastIndexOf('.');
            if (dot <= 0 || !safe(name.substring(0, dot))) {
                text(out, 400, "Bad name");
                return;
            }
            String ext = name.substring(dot + 1).toUpperCase(Locale.US);
            CardScanner.Shot s = scanner.find(seg[0], name.substring(0, dot));
            File f = s == null ? null : ext.equals("JPG") ? s.jpg : ext.equals("ARW") ? s.raw : null;
            if (f == null) {
                text(out, 404, "Not found");
                return;
            }
            sendFile(out, req, f);
        } else {
            text(out, 404, "Not found");
        }
    }

    /** Deletes FOLDER/NAME.JPG or .ARW of a listed shot; nothing outside DCIM, nothing else. */
    private void deleteFile(OutputStream out, String file) throws IOException, JSONException {
        String[] seg = file == null ? new String[0] : file.split("/");
        int dot = seg.length == 2 ? seg[1].lastIndexOf('.') : -1;
        if (dot <= 0 || !safe(seg[0]) || !safe(seg[1].substring(0, dot))) {
            text(out, 400, "Bad file");
            return;
        }
        String ext = seg[1].substring(dot + 1).toUpperCase(Locale.US);
        CardScanner.Shot s = scanner.find(seg[0], seg[1].substring(0, dot));
        File f = s == null ? null : ext.equals("JPG") ? s.jpg : ext.equals("ARW") ? s.raw : null;
        JSONObject o = new JSONObject();
        if (f == null || !f.exists()) { // already gone (a database delete removes RAW and JPG together)
            if (f == null && s != null) { text(out, 404, "Not found"); return; }
            if (f != null) scanner.forget(seg[0], f.getName());
            o.put("deleted", true);
            o.put("via", "gone");
            json(out, o);
            return;
        }
        boolean alone = (s.jpg == null) != (s.raw == null); // the only file of this shot
        String via = "file", dbError = null;
        boolean ok = false;
        if (alone) {
            try {
                ok = Avindex.delete(ctx, s) && !f.exists();
                if (ok) via = "database";
            } catch (Throwable t) {
                dbError = String.valueOf(t);
            }
        }
        if (!ok) ok = f.delete();
        if (ok) scanner.forget(seg[0], f.getName());
        Log.i("Delete " + file + ": " + (ok ? "done via " + via : "failed") + (dbError != null ? " (" + dbError + ")" : ""));
        o.put("deleted", ok);
        o.put("via", via);
        if (dbError != null) o.put("dbError", dbError);
        json(out, o);
    }

    /**
     * Deletes a whole shot (RAW and JPG). First through the camera's own image database, so its
     * playback stays in step; files the database didn't remove are then deleted directly.
     */
    private void deleteShot(OutputStream out, String shot) throws IOException, JSONException {
        String[] seg = shot == null ? new String[0] : shot.split("/");
        if (seg.length != 2 || !safe(seg[0]) || !safe(seg[1])) {
            text(out, 400, "Bad shot");
            return;
        }
        JSONObject o = new JSONObject();
        CardScanner.Shot s = scanner.find(seg[0], seg[1]);
        if (s == null) {
            o.put("deleted", true);
            o.put("via", "gone");
            json(out, o);
            return;
        }
        String via = "file", dbError = null;
        try {
            if (Avindex.delete(ctx, s)) via = "database";
        } catch (Throwable t) {
            dbError = String.valueOf(t);
        }
        boolean ok = true;
        for (File f : new File[] { s.jpg, s.raw }) {
            if (f == null) continue;
            if (f.exists() && !f.delete()) ok = false;
            else scanner.forget(seg[0], f.getName());
        }
        if (via.equals("database") && !ok) via = "file";
        Log.i("Delete shot " + shot + ": " + (ok ? "done via " + via : "failed") + (dbError != null ? " (" + dbError + ")" : ""));
        o.put("deleted", ok);
        o.put("via", via);
        if (dbError != null) o.put("dbError", dbError);
        json(out, o);
    }

    /** Saves an uploaded APK, then hands it to Updater. The answer goes out before any install starts. */
    private void receiveUpdate(Request req, InputStream in, OutputStream out) throws IOException, JSONException {
        long len = parseLong(req.headers.get("content-length"), -1);
        JSONObject o = new JSONObject();
        if (ctx == null || len <= 0 || len > 32L * 1024 * 1024) {
            KEEP.get()[1] = true;
            text(out, 400, "Bad update");
            return;
        }
        File apk = new File(ctx.getFilesDir(), "update.apk");
        OutputStream fo = ctx.openFileOutput("update.apk", android.content.Context.MODE_WORLD_READABLE);
        try {
            copy(in, fo, len);
        } finally {
            fo.close();
        }
        if (apk.length() != len) {
            KEEP.get()[1] = true;
            text(out, 400, "Update incomplete");
            return;
        }
        String r = Updater.check(ctx, apk);
        if (r != null) { // not an AlphaLink APK, or not newer
            o.put("ok", false);
            o.put("message", r);
            json(out, o);
            return;
        }
        int version = Updater.versionOf(ctx, apk);
        // first choice: the camera's own installer, opened on the camera's screen
        final Updater.Launcher l = launcher;
        if (l != null) {
            android.content.Intent intent = null;
            String why = null;
            try {
                intent = Updater.prepareInstaller(ctx, apk);
            } catch (Throwable t) {
                why = String.valueOf(t.getMessage());
                Log.e("installer not usable", t);
            }
            if (intent != null) {
                Updater.started(ctx, version, "installer");
                o.put("ok", true);
                o.put("via", "installer");
                o.put("message", "The camera's installer is opening on the camera. When it's done, open AlphaLink on the camera again");
                KEEP.get()[1] = true;
                json(out, o);
                out.flush();
                l.launch(intent);
                return;
            }
            o.put("installerError", why);
        }
        // fallback: install as the system
        String how = Updater.rootMethod(ctx);
        o.put("ok", how != null);
        o.put("via", how == null ? "none" : how);
        o.put("message", how != null ? "Installing. AlphaLink on the camera restarts in about 30 seconds"
                : "This camera can't install over Wi-Fi. Install with a computer for now");
        if (how != null) Updater.started(ctx, version, how);
        KEEP.get()[1] = true;
        json(out, o);
        out.flush();
        if (how != null) Updater.rootInstall(ctx, apk, how);
    }

    private JSONObject photoList() throws JSONException {
        List<CardScanner.Shot> shots = scanner.getShots();
        JSONArray arr = new JSONArray();
        for (CardScanner.Shot s : shots) {
            JSONObject o = new JSONObject();
            o.put("id", s.id());
            o.put("folder", s.folder);
            o.put("base", s.base);
            o.put("time", s.time);
            if (s.jpg != null) o.put("jpg", s.jpgSize);
            if (s.raw != null) o.put("raw", s.rawSize);
            arr.put(o);
        }
        JSONObject root = new JSONObject();
        root.put("photos", arr);
        root.put("gen", scanner.getGeneration());
        return root;
    }

    // ---------------------------------------------------------------- senders

    private void sendEmbedded(OutputStream out, CardScanner.Shot s, boolean thumb) throws IOException {
        // Both ARW and JPG carry a 160x120 thumbnail and a 1920x1080 preview; the JPG's is found faster
        // (EXIF at the start, MPF index right after), so prefer it.
        File src = s.jpg != null ? s.jpg : s.raw;
        Map<String, String> orient = new HashMap<String, String>(); // previews are stored landscape: say how to turn them
        orient.put("X-Orientation", String.valueOf(EmbeddedJpeg.orientation(src)));
        EmbeddedJpeg.Range r = thumb ? EmbeddedJpeg.smallest(src) : EmbeddedJpeg.largest(src);
        if (r == null && s.raw != null && src != s.raw) {
            src = s.raw;
            r = thumb ? EmbeddedJpeg.smallest(src) : EmbeddedJpeg.largest(src);
        }
        if (r == null && thumb && s.jpg != null) {
            byte[] t = null;
            try {
                t = new ExifInterface(s.jpg.getPath()).getThumbnail();
            } catch (Exception ignored) {}
            if (t != null) {
                header(out, 200, "image/jpeg", t.length, orient);
                out.write(t);
                return;
            }
        }
        if (r == null || (!thumb && r.length < 64 * 1024 && s.jpg != null)) {
            Log.i("No embedded preview in " + src.getName() + ", sending the whole JPG");
            // No usable preview (JPG-only shot): send the full JPG and let the phone downscale.
            if (s.jpg != null) {
                header(out, 200, "image/jpeg", s.jpg.length(), orient);
                FileInputStream in = new FileInputStream(s.jpg);
                try {
                    copy(in, out, Long.MAX_VALUE);
                } finally {
                    in.close();
                }
            } else {
                text(out, 404, "No preview");
            }
            return;
        }
        header(out, 200, "image/jpeg", r.length, orient);
        RandomAccessFile raf = new RandomAccessFile(src, "r");
        try {
            raf.seek(r.offset);
            byte[] buf = new byte[256 * 1024]; // few big reads: each read crosses the camera's FUSE layer
            int left = r.length;
            while (left > 0) {
                int n = raf.read(buf, 0, Math.min(buf.length, left));
                if (n < 0) break;
                out.write(buf, 0, n);
                left -= n;
            }
        } finally {
            raf.close();
        }
    }

    private void sendFile(OutputStream out, Request req, File f) throws IOException {
        long length = f.length();
        long start = 0;
        String range = req.headers.get("range");
        if (range != null && range.startsWith("bytes=")) {
            String spec = range.substring(6);
            int dash = spec.indexOf('-');
            start = parseLong(dash >= 0 ? spec.substring(0, dash) : spec, 0);
            if (start < 0 || start >= length)
                start = 0;
        }
        String accept = req.headers.get("accept-encoding");
        boolean mayCompress = start == 0 && accept != null && accept.contains("deflate");
        long t0 = System.currentTimeMillis();

        FileInputStream in = new FileInputStream(f);
        try {
            if (mayCompress) {
                // Adaptive: compress a sample first. JPEG/ARW are already compressed, so this
                // usually says "not worth it" and we send the bytes untouched.
                byte[] sample = new byte[(int) Math.min(SAMPLE, length)];
                int got = readFully(in, sample);
                if (worthCompressing(sample, got)) {
                    Map<String, String> extra = new HashMap<String, String>();
                    extra.put("Content-Encoding", "deflate");
                    extra.put("X-Original-Length", String.valueOf(length));
                    header(out, 200, mime(f), -1, extra);
                    if (req.method.equals("HEAD")) return;
                    Deflater d = new Deflater(Deflater.BEST_SPEED);
                    DeflaterOutputStream dos = new DeflaterOutputStream(out, d, BUF);
                    dos.write(sample, 0, got);
                    send(in, dos, f.getName(), got, length);
                    dos.finish();
                    d.end();
                    done(f, length, t0, true);
                    return;
                }
                Map<String, String> extra = new HashMap<String, String>();
                extra.put("Accept-Ranges", "bytes");
                header(out, 200, mime(f), length, extra);
                if (req.method.equals("HEAD")) return;
                out.write(sample, 0, got);
                send(in, out, f.getName(), got, length);
                done(f, length, t0, false);
                return;
            }

            Map<String, String> extra = new HashMap<String, String>();
            extra.put("Accept-Ranges", "bytes");
            if (start > 0) {
                extra.put("Content-Range", "bytes " + start + "-" + (length - 1) + "/" + length);
                header(out, 206, mime(f), length - start, extra);
                long skipped = 0;
                while (skipped < start) {
                    long k = in.skip(start - skipped);
                    if (k <= 0) throw new IOException("skip failed");
                    skipped += k;
                }
            } else {
                header(out, 200, mime(f), length, extra);
            }
            if (req.method.equals("HEAD")) return;
            send(in, out, f.getName(), start, length);
            done(f, length - start, t0, false);
        } finally {
            in.close();
        }
    }

    private void done(File f, long bytes, long t0, boolean compressed) {
        long ms = System.currentTimeMillis() - t0;
        Log.i("Sent " + f.getName() + " " + bytes + " B in " + ms + " ms" + (compressed ? " (deflate)" : ""));
        if (listener != null)
            listener.onTransfer(f.getName(), bytes, ms, compressed);
    }

    private static boolean worthCompressing(byte[] sample, int len) {
        if (len < 4096)
            return false;
        Deflater d = new Deflater(Deflater.BEST_SPEED);
        d.setInput(sample, 0, len);
        d.finish();
        ByteArrayOutputStream bos = new ByteArrayOutputStream(len);
        byte[] buf = new byte[BUF];
        while (!d.finished()) {
            int n = d.deflate(buf);
            bos.write(buf, 0, n);
            if (bos.size() > len) break;
        }
        d.end();
        double ratio = bos.size() / (double) len;
        Log.i("Deflate sample ratio " + ratio);
        return ratio < 1.0 - MIN_SAVING;
    }

    private static String mime(File f) {
        return f.getName().toUpperCase(Locale.US).endsWith(".ARW") ? "image/x-sony-arw" : "image/jpeg";
    }

    private static void header(OutputStream out, int code, String type, long length, Map<String, String> extra)
            throws IOException {
        boolean[] k = KEEP.get();
        boolean keep = k[0] && length >= 0; // unknown length (compressed stream) ends by closing
        if (!keep) k[1] = true;
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
        sb.append("Content-Type: ").append(type).append("\r\n");
        if (length >= 0)
            sb.append("Content-Length: ").append(length).append("\r\n");
        sb.append("Cache-Control: no-store\r\n");
        sb.append(keep ? "Connection: keep-alive\r\n" : "Connection: close\r\n");
        if (extra != null)
            for (Map.Entry<String, String> e : extra.entrySet())
                sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        sb.append("\r\n");
        out.write(sb.toString().getBytes("ISO-8859-1"));
    }

    private static void json(OutputStream out, JSONObject o) throws IOException {
        byte[] b = o.toString().getBytes("UTF-8");
        header(out, 200, "application/json", b.length, null);
        out.write(b);
    }

    private static void text(OutputStream out, int code, String msg) throws IOException {
        byte[] b = msg.getBytes("UTF-8");
        header(out, code, "text/plain", b.length, null);
        out.write(b);
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 206: return "Partial Content";
            case 400: return "Bad Request";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            default: return "Error";
        }
    }

    /** Copies a file to the phone, reporting progress about four times a second. */
    private void send(InputStream in, OutputStream out, String name, long already, long total) throws IOException {
        byte[] buf = new byte[BUF];
        long sent = already, last = 0;
        int n;
        try {
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                sent += n;
                long now = System.currentTimeMillis();
                if (listener != null && now - last > 250) {
                    last = now;
                    listener.onSending(name, sent, total);
                }
            }
        } catch (IOException e) {
            if (listener != null) listener.onStopped(name);
            throw e;
        }
        if (listener != null)
            listener.onSending(name, sent, total);
    }

    private static void copy(InputStream in, OutputStream out, long max) throws IOException {
        byte[] buf = new byte[BUF];
        long total = 0;
        int n;
        while (total < max && (n = in.read(buf, 0, (int) Math.min(buf.length, max - total))) > 0) {
            out.write(buf, 0, n);
            total += n;
        }
    }

    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    private static boolean safe(String s) {
        return CardScanner.SAFE_NAME.matcher(s).matches();
    }

    private static long parseLong(String s, long def) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return def;
        }
    }
}
