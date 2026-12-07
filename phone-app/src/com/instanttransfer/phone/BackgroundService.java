package com.instanttransfer.phone;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.IBinder;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Receives shots while the camera runs AlphaLink in the background and you shoot normally.
 * The camera announces itself on the phone's hotspot or the shared Wi-Fi; this service finds
 * it, waits for new shots and saves them, with a notification that can stop the camera.
 *
 * Built against an older android.jar, so newer notification and foreground calls go through
 * reflection.
 */
public class BackgroundService extends Service implements Importer.Listener {
    static final String STOP_CAMERA = "com.instanttransfer.phone.STOP_CAMERA";
    static final String TURN_OFF = "com.instanttransfer.phone.TURN_OFF";
    private static final int BEACON_PORT = 8093;
    private static final int HELLO_PORT = 8094; // the camera says hello here over TCP: gets through where broadcasts don't
    private volatile String helloFrom;
    private java.net.ServerSocket helloServer;
    private volatile String searched = "";
    private volatile String helloProblem; // why the camera's hello can't arrive, if it can't
    private volatile boolean bye; // the camera said it's going back to normal
    private volatile boolean stopAsked; // Stop camera was tapped in the notification
    private long seenSaved;
    /** Nothing from the camera this long: it's off or back to normal, so Send as you shoot ends. */
    static final long GIVE_UP_MS = 3 * 60000;

    /** Once the camera has been found: this long without a word means it was switched off. */
    static final long LOST_MS = 60000;

    /**
     * Send as you shoot is on but the camera is gone: never found within GIVE_UP_MS of starting
     * (joining can be slow), or found and then silent for LOST_MS (switched off).
     */
    static boolean stale(Store s) {
        if (!s.opt("background")) return false;
        long since = parse(s.str("bgSince")), seen = parse(s.str("bgSeen")), now = System.currentTimeMillis();
        if (seen > since) return now - seen > LOST_MS;
        return now - since > GIVE_UP_MS;
    }

    /** Seconds left before giving up on a camera that was found and went quiet, or -1. */
    static long secondsLeft(Store s) {
        long since = parse(s.str("bgSince")), seen = parse(s.str("bgSeen"));
        if (seen <= since) return -1;
        return Math.max(0, (LOST_MS - (System.currentTimeMillis() - seen)) / 1000);
    }

    private static long parse(String v) {
        try { return v == null ? 0 : Long.parseLong(v); } catch (Exception e) { return 0; }
    }

    private void markSeen() {
        long now = System.currentTimeMillis();
        if (now - seenSaved < 10000) return;
        seenSaved = now;
        Hub.store.setStr("bgSeen", String.valueOf(now));
    }

    /** Back to normal: the hotspot closes, the service stops, the app connects the usual way. */
    private void end(String why) {
        Hub.bgCam = null;
        Hub.bgState = "Send as you shoot ended: " + why;
        Hub.bgFound = false;
        Hub.store.setOpt("background", false);
        running = false;
        Hotspot.stop();
        try { // says so where the ongoing notice was
            Notification.Builder b = builder("shots", "New shots");
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Send as you shoot ended")
                    .setContentText(why + (saved > 0 ? ". " + saved + (saved == 1 ? " file saved" : " files saved") : ""))
                    .setContentIntent(PendingIntent.getActivity(this, 4, new Intent(this, MainActivity.class), 0x04000000))
                    .setAutoCancel(true);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(9, b.build());
        } catch (Throwable ignored) {}
        stopSelf();
    }
    private static final int NOTE_ID = 7;

    private volatile boolean running;
    /** The service is up (the app restarts it if Send as you shoot is on and it isn't). */
    static volatile boolean alive;
    private Thread worker;
    private WifiManager.MulticastLock lock;
    private volatile String state = "Looking for the camera";
    private volatile int saved = 0;

    /** Starts or stops the service to match the "Receive in the background" setting. */
    static void apply(Context c) {
        Hub.init(c);
        Intent i = new Intent(c, BackgroundService.class);
        if (Hub.store.opt("background") && !"home".equals(Hub.store.str("bgNet")) && !Hotspot.on())
            Hub.store.setOpt("background", false); // the phone's hotspot went with the app: its name changes each time
        if (Hub.store.opt("background")) {
            try {
                Context.class.getMethod("startForegroundService", Intent.class).invoke(c, i);
            } catch (Exception e) {
                c.startService(i);
            }
        } else {
            c.stopService(i);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Hub.init(this);
        String action = intent == null ? null : intent.getAction();
        if (TURN_OFF.equals(action) || (!"home".equals(Hub.store.str("bgNet")) && !Hotspot.on())) {
            // turned off, or the phone's hotspot is gone (its name and password change each time)
            Hotspot.stop();
            Hub.store.setOpt("background", false);
            stopSelf();
            return START_NOT_STICKY;
        }
        goForeground();
        alive = true;
        if (STOP_CAMERA.equals(action)) {
            new Thread(new Runnable() {
                public void run() {
                    try {
                        Hub.link.get("/api/stop", 5000);
                        stopAsked = true;
                        update("Camera stopped. Send as you shoot is ending");
                    } catch (Exception e) {
                        update("Camera not reachable");
                    }
                }
            }, "stop-camera").start();
            return START_STICKY;
        }
        if (!running) {
            running = true;
            stopAsked = false;
            bye = false;
            saved = 0;
            Hub.bgSaved = 0;
            Hub.bgState = "Waiting for the camera on " + network();
            Hub.listen(this);
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            lock = wm.createMulticastLock("alphalink-beacon"); // keeps broadcast beacons coming with the screen off
            lock.setReferenceCounted(false);
            lock.acquire();
            new Thread(new Runnable() { public void run() { listenForHello(); } }, "hello").start();
            worker = new Thread(new Runnable() {
                public void run() {
                    loop();
                }
            }, "background-receiver");
            worker.start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        alive = false;
        Hub.bgFound = false;
        Hub.unlisten(this);
        if (worker != null) worker.interrupt();
        if (helloServer != null) try { helloServer.close(); } catch (Exception ignored) {}
        if (lock != null && lock.isHeld()) lock.release();
        if (Hub.link != null && Hub.link.isLan()) Hub.link.leaveLan();
        Hotspot.stop();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- finding the camera

    /** Accepts the camera's hello: "ALPHALINK ..." and answers K. */
    private void listenForHello() {
        try {
            java.net.ServerSocket ss = new java.net.ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(HELLO_PORT));
            helloServer = ss;
            helloProblem = null;
            while (running) {
                java.net.Socket c = ss.accept();
                try {
                    c.setSoTimeout(2000);
                    byte[] b = new byte[128];
                    int n = c.getInputStream().read(b);
                    String msg = n > 0 ? new String(b, 0, n, "UTF-8").trim() : "";
                    if (msg.startsWith("ALPHALINK ")) {
                        c.getOutputStream().write('K');
                        c.getOutputStream().flush();
                        if (msg.endsWith(" bye")) bye = true; // AlphaLink opened on the camera, or it's stopping
                        else helloFrom = c.getInetAddress().getHostAddress();
                    }
                } catch (Exception ignored) {
                } finally {
                    try { c.close(); } catch (Exception ignored) {}
                }
            }
        } catch (Exception e) {
            if (running) helloProblem = "can't listen for the camera: " + e.getMessage(); // else: closed as the service stops
        }
    }

    private void loop() {
        DatagramSocket s = null;
        try {
            s = new DatagramSocket(null);
            s.setReuseAddress(true);
            s.setBroadcast(true);
            s.bind(new InetSocketAddress(BEACON_PORT));
            s.setSoTimeout(1500);
        } catch (Exception e) {
            s = null; // no beacons: the network search below still finds it
        }
        byte[] buf = new byte[256];
        long since = System.currentTimeMillis(), lastSearch = 0;
        Hub.bgFound = false;
        while (running) {
            String ip = helloFrom, how = ip != null ? "hello" : null;
            helloFrom = null;
            if (ip == null && s != null) {
                try {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    s.receive(p);
                    if (new String(p.getData(), 0, p.getLength(), "UTF-8").startsWith("ALPHALINK ")) {
                        ip = p.getAddress().getHostAddress();
                        how = "heard";
                    }
                } catch (SocketTimeoutException e) {
                    // nothing heard: try the last address and a search below
                } catch (Exception e) {
                    sleep(2000);
                }
            } else if (ip == null) sleep(1500);
            if (ip == null) {
                String last = Hub.store.str("bgHost");
                if (last != null && answers(last)) { ip = last; how = "last"; }
            }
            long now = System.currentTimeMillis();
            if (ip == null && now - lastSearch > 10000) { // no beacon came through: ask every address nearby
                lastSearch = now;
                ip = search();
                how = "search";
            }
            if (bye) { end(stopAsked ? "you stopped the camera" : "the camera went back to normal"); break; }
            if (ip == null && stale(Hub.store)) {
                end(secondsLeft(Hub.store) >= 0 ? "the camera went quiet for a minute, it's off" : "nothing from the camera for 3 minutes, it's off or back to normal");
                break;
            }
            if (ip == null && secondsLeft(Hub.store) >= 0) {
                update("Camera gone, switched off? Back to normal in " + secondsLeft(Hub.store) + " s unless it comes back");
                continue;
            }
            if (ip == null) {
                long secs = (now - since) / 1000;
                update("Waiting for the camera on " + network() + (secs >= 20 ? ", nothing heard for " + secs + " s" + searched : "")
                        + (helloProblem != null ? ". Problem: " + helloProblem : helloServer != null ? ". Listening for the camera" : ". Not listening yet")
                        + (localNetworkAllowed() ? "" : ". Local network access is off for AlphaLink: allow it in Settings > Apps > AlphaLink > Permissions"));
                continue;
            }
            if ("heard".equals(how) || "hello".equals(how) ? !answers(ip) : false) {
                update("Heard the camera at " + ip + " but it doesn't answer. Is Local network allowed for AlphaLink?");
                sleep(3000);
                continue;
            }
            Hub.store.setStr("bgHost", ip);
            Hub.link.useLan(ip);
            Hub.importer.linkChanged();
            Hub.bgFound = true;
            seenSaved = 0;
            markSeen();
            update("Camera connected on " + network() + ". New shots come by themselves");
            String why = session();
            Hub.bgFound = false;
            if (Hub.link.isLan()) Hub.link.leaveLan();
            since = System.currentTimeMillis();
            if (running) update("Camera gone" + (why != null ? " (" + why + ")" : "") + ". Waiting for it on " + network());
        }
        if (s != null) s.close();
    }

    private boolean localNetworkAllowed() {
        return android.os.Build.VERSION.SDK_INT < 36
                || checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** The network the camera was sent to, in words. */
    private static String network() {
        if ("home".equals(Hub.store.str("bgNet"))) {
            String h = Hub.store.str("homeSsid");
            return h != null ? h : "your Wi-Fi";
        }
        String n = Hotspot.name(), ip = Hotspot.ip;
        return (n != null ? "this phone's hotspot " + n : "this phone's hotspot") + (ip != null ? " (" + ip + "/" + Hotspot.prefix + " on " + Hotspot.iface + ")" : ", its address not found");
    }

    /**
     * Asks every address on the phone's Wi-Fi and hotspot networks (their /24) for AlphaLink,
     * many at once with short timeouts: a few seconds in all. For when beacons don't get through.
     */
    private String search() {
        final java.util.List<String> hosts = new java.util.ArrayList<String>();
        try {
            for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                String n = ni.getName().toLowerCase(java.util.Locale.US);
                if (!ni.isUp() || ni.isLoopback() || !(n.contains("wlan") || n.startsWith("ap") || n.contains("wifi") || n.contains("softap")))
                    continue;
                for (java.net.InetAddress a : java.util.Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof java.net.Inet4Address) || !a.isSiteLocalAddress()) continue;
                    byte[] b = a.getAddress();
                    String base = (b[0] & 255) + "." + (b[1] & 255) + "." + (b[2] & 255) + ".";
                    for (int i = 1; i < 255; i++) if (i != (b[3] & 255)) hosts.add(base + i);
                }
            }
        } catch (Exception ignored) {}
        java.util.Set<String> nets = new java.util.TreeSet<String>();
        for (String h : hosts) nets.add(h.substring(0, h.lastIndexOf('.')) + ".x");
        searched = hosts.isEmpty() ? ". No Wi-Fi or hotspot address on this phone to search" : ". Searched " + nets;
        if (hosts.isEmpty()) return null;
        final String[] found = new String[1];
        final java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
        Thread[] ts = new Thread[48];
        for (int t = 0; t < ts.length; t++) {
            ts[t] = new Thread(new Runnable() {
                public void run() {
                    int i;
                    while (found[0] == null && running && (i = next.getAndIncrement()) < hosts.size())
                        if (answers(hosts.get(i), 350)) synchronized (found) { if (found[0] == null) found[0] = hosts.get(i); }
                }
            }, "search");
            ts[t].start();
        }
        for (Thread t : ts) try { t.join(); } catch (InterruptedException ignored) {}
        return found[0];
    }

    private boolean answers(String ip) {
        return answers(ip, 800);
    }

    private boolean answers(String ip, int connectMs) {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("http://" + ip + ":8080/api/info").openConnection();
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(1500);
            String body = new String(CameraLink.readAll(c.getInputStream()), "UTF-8");
            return body.contains("\"background\"");
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- receiving

    /** Waits for new shots until the camera stops answering. Returns why it ended. */
    private String session() {
        Set<String> known = new HashSet<String>();
        long gen;
        String cam = Hub.store.cameraId();
        try { // the camera says who it is: with several, its shots go to its own library
            String id = new JSONObject(new String(Hub.link.get("/api/info", 8000), "UTF-8")).optString("id", null);
            if (id != null && id.length() > 0 && Cameras.get(Hub.store, id) != null) cam = id;
        } catch (Exception ignored) {}
        Hub.bgCam = cam; // the importer fetches this camera's files only
        try {
            byte[] b = Hub.link.get("/api/photos", 20000);
            Library.saveList(cam, b);
            Hub.bgListAt = System.currentTimeMillis();
            JSONObject root = new JSONObject(new String(b, "UTF-8"));
            gen = root.optLong("gen", -1);
            List<Photo> list = Photo.parseList(root, cam);
            for (Photo p : list) known.add(p.id);
            catchUp(list);
        } catch (Exception e) {
            return "couldn't read its shots: " + e.getMessage();
        }
        int fails = 0;
        long lastOk = System.currentTimeMillis();
        while (running && !bye) {
            try {
                byte[] b = Hub.link.get("/api/wait?gen=" + gen, 35000);
                lastOk = System.currentTimeMillis();
                JSONObject root = new JSONObject(new String(b, "UTF-8"));
                long g = root.optLong("gen", gen);
                if (g != gen) {
                    Library.saveList(cam, b);
                    Hub.bgListAt = System.currentTimeMillis();
                }
                gen = g;
                for (Photo p : Photo.parseList(root, cam))
                    if (known.add(p.id)) queue(p);
                fails = 0;
                markSeen();
            } catch (Exception e) {
                if (++fails >= 3 || System.currentTimeMillis() - lastOk > 40000) return e.getMessage(); // switched off: don't wait on it
                sleep(1500);
            }
        }
        return null;
    }

    /** Shots taken while nothing was listening: everything newer than the newest one already saved. */
    private void catchUp(List<Photo> list) {
        long newest = -1;
        for (Photo p : list)
            if (Hub.store.anyImported(p)) newest = Math.max(newest, p.time);
        if (newest < 0) return; // a card never imported from: don't start a whole-card import
        for (Photo p : list)
            if (p.time > newest && !Hub.store.isPhotoImported(p)) queue(p);
    }

    /** JPG goes on its own; RAW only with "Also send RAW automatically" (radio time is battery). */
    private void queue(Photo p) {
        if (p.hasJpg()) Hub.importer.add(new Importer.Job(p, "JPG"));
        if (p.hasRaw() && Hub.store.opt("bgRaw")) Hub.importer.add(new Importer.Job(p, "ARW"));
    }

    // ---------------------------------------------------------------- importer events

    public void onProgress(String name, long done, long total, double mbps, int queued, long etaSec) {
        update(String.format(java.util.Locale.US, "Getting %s, %d%%", name, total > 0 ? done * 100 / total : 0));
    }

    public void onImported(Importer.Job job, Uri uri) {
        saved++;
        Hub.bgSaved = saved;
        shotNotice(job.fileName(), uri);
        update(Hub.link.isLan() ? "Camera connected on " + network() + ". New shots come by themselves" : state);
    }

    public void onFailed(Importer.Job job, String reason) {
        update("Couldn't get " + job.fileName() + ": " + reason);
    }

    public void onIdle() {
        if (Hub.link.isLan()) update("Camera connected on " + network() + ". New shots come by themselves");
    }

    // ---------------------------------------------------------------- notification

    private void update(String s) {
        state = s;
        Hub.bgState = s;
        try {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTE_ID, build());
        } catch (Exception ignored) {}
    }

    private void goForeground() {
        Notification n = build();
        try {
            // Android 10+: startForeground(id, notification, FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            Service.class.getMethod("startForeground", int.class, Notification.class, int.class).invoke(this, NOTE_ID, n, 0x10);
        } catch (Exception e) {
            startForeground(NOTE_ID, n);
        }
    }

    /** A channel shown in the shade (not only under "Silent"), with no sound. */
    private Notification.Builder builder(String id, String name) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        try {
            Class<?> ch = Class.forName("android.app.NotificationChannel");
            Object channel = ch.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(id, name, 3 /* IMPORTANCE_DEFAULT: in the shade and the status bar */);
            ch.getMethod("setSound", Uri.class, android.media.AudioAttributes.class).invoke(channel, null, null);
            ch.getMethod("enableVibration", boolean.class).invoke(channel, false);
            NotificationManager.class.getMethod("createNotificationChannel", ch).invoke(nm, channel);
            return Notification.Builder.class.getConstructor(Context.class, String.class).newInstance(this, id);
        } catch (Exception e) {
            return new Notification.Builder(this);
        }
    }

    private static final int SHOTS_ID = 8;

    /** "3 new shots from the camera", with the newest one's picture. */
    private void shotNotice(final String name, final Uri uri) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    Notification.Builder b = builder("shots", "New shots");
                    PendingIntent open = PendingIntent.getActivity(BackgroundService.this, 3, new Intent(BackgroundService.this, MainActivity.class), 0x04000000);
                    b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                            .setContentTitle(saved == 1 ? "New shot from the camera" : saved + " new shots from the camera")
                            .setContentText(name)
                            .setContentIntent(open)
                            .setAutoCancel(true)
                            .setOnlyAlertOnce(true);
                    try {
                        android.graphics.Bitmap t = getContentResolver().loadThumbnail(uri, new android.util.Size(640, 640), null);
                        b.setLargeIcon(t).setStyle(new Notification.BigPictureStyle().bigPicture(t));
                    } catch (Throwable ignored) {}
                    ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(SHOTS_ID, b.build());
                } catch (Throwable ignored) {}
            }
        }, "shot-notice").start();
    }

    private Notification build() {
        try { NotificationManager.class.getMethod("deleteNotificationChannel", String.class).invoke(getSystemService(NOTIFICATION_SERVICE), "background"); } catch (Throwable ignored) {} // the old, silent one
        Notification.Builder b = builder("sending", "Send as you shoot");
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), 0x04000000 /* IMMUTABLE */);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, BackgroundService.class).setAction(STOP_CAMERA), 0x04000000);
        PendingIntent off = PendingIntent.getService(this, 2, new Intent(this, BackgroundService.class).setAction(TURN_OFF), 0x04000000);
        String text = saved > 0 ? state + ". " + saved + (saved == 1 ? " file saved" : " files saved") : state;
        b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Send as you shoot")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(0, "Stop camera", stop)
                .addAction(0, "Turn off", off);
        return b.build();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {}
    }
}
