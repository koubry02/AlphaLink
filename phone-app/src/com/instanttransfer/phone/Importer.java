package com.instanttransfer.phone;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Downloads originals from the camera into Pictures/AlphaLink.
 * - Fast transfer (ALX over UDP) first, plain HTTP as the fallback
 * - Two files at once so the link never idles between files
 * - Resumes partial HTTP downloads with Range (kept in the app cache until complete)
 * - Accepts adaptive deflate from the camera (lossless; only used when it actually shrinks the file)
 * - Retries automatically, skips files that are already imported
 */
public class Importer {
    /** Pictures/AlphaLink/JPEG and Pictures/AlphaLink/RAW */
    public static final String FOLDER = "Pictures/AlphaLink/";
    public static final String JPEG_FOLDER = FOLDER + "JPEG/";
    public static final String RAW_FOLDER = FOLDER + "RAW/";

    public static class Job {
        public final String id, cam, folder, base, ext;
        public final long size, time;
        public final boolean hasJpg, hasRaw;
        volatile boolean cancelled; // Stop was tapped while it moved: this attempt ends, even if the file is asked for again

        public Job(Photo p, String ext) {
            this.id = p.id;
            this.cam = p.cam;
            this.hasJpg = p.hasJpg();
            this.hasRaw = p.hasRaw();
            this.folder = p.folder;
            this.base = p.base;
            this.ext = ext;
            this.size = ext.equals("ARW") ? p.raw : p.jpg;
            this.time = p.time;
        }

        public String key() {
            return id + "." + ext;
        }

        public String fileName() {
            return base + "." + ext;
        }
    }

    public interface Listener {
        /** name/done/total describe the file that started first; mbps and eta cover everything in flight. */
        void onProgress(String name, long done, long total, double mbps, int queued, long etaSec);
        void onImported(Job job, Uri uri);
        void onFailed(Job job, String reason);
        void onIdle();
    }

    private static final int MAX_TRIES = 6;
    private static final int BUF = 256 * 1024;
    private static final int WORKERS = 2;

    private final Context context;
    private final CameraLink link;
    private final Store store;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinkedBlockingDeque<Job> queue = new LinkedBlockingDeque<Job>();
    private final Set<String> pending = new HashSet<String>();
    private final Thread[] workers = new Thread[WORKERS];
    private volatile boolean running = true;
    private volatile long queuedBytes = 0;
    /** Files in flight, oldest first, with bytes received so far. */
    private final LinkedHashMap<Job, long[]> active = new LinkedHashMap<Job, long[]>();
    /** Fast transfer failures in a row; after two the camera probably runs an older app, so use HTTP. */
    private volatile int fastFailures = 0;
    // aggregate speed: total bytes received, sampled for a moving window
    private long received = 0;
    private final long[] sampleT = new long[16], sampleB = new long[16];
    private int sampleN = 0;
    private long lastReport = 0;
    // the batch since the queue was last empty: for "N shots saved, X MB/s over USB"
    private long batchT0, batchB0;
    private volatile double lastBatchMbps;
    private volatile String via = "Wi-Fi", lastBatchVia = "Wi-Fi";

    /** Average speed of the last finished batch (0 when too short to say), and over what. */
    public double lastBatchMbps() { return lastBatchMbps; }
    public String lastBatchVia() { return lastBatchVia; }
    /** Over what the files are coming right now: "USB" or "Wi-Fi". */
    public String via() { return via; }

    /** The file that started first among those in flight, or null. */
    public synchronized Job current() {
        return active.isEmpty() ? null : active.keySet().iterator().next();
    }

    /** Every file in flight, oldest first. */
    public synchronized java.util.List<Job> active() {
        return new java.util.ArrayList<Job>(active.keySet());
    }

    /** Bytes received so far for a file in flight, or -1. */
    public synchronized long doneOf(Job j) {
        long[] d = active.get(j);
        return d == null ? -1 : d[0];
    }

    /** Files waiting behind the ones in flight, in order. */
    public java.util.List<Job> waiting() {
        return new java.util.ArrayList<Job>(queue);
    }

    public Importer(Context context, CameraLink link, Store store, Listener listener) {
        this.context = context.getApplicationContext();
        this.link = link;
        this.store = store;
        this.listener = listener;
        for (int i = 0; i < WORKERS; i++) {
            final int index = i;
            workers[i] = new Thread(new Runnable() {
                public void run() {
                    loop(index);
                }
            }, "importer-" + i);
            workers[i].start();
        }
    }

    /** Queues a file unless it is already imported or queued. Returns true if queued. */
    public synchronized boolean add(Job job) {
        if (job.size <= 0 || pending.contains(job.key()))
            return false;
        if (store.opt("skipImported") && store.isImported(job.key()))
            return false;
        pending.add(job.key());
        queuedBytes += job.size;
        queue.addLast(job);
        return true;
    }

    /** Queues a file ahead of everything waiting (to share it), or moves it to the front. */
    public synchronized boolean addFirst(Job job) {
        if (job.size <= 0) return false;
        if (pending.contains(job.key())) {
            for (Job j : queue)
                if (j.key().equals(job.key()) && queue.remove(j)) { queue.addFirst(j); break; }
            return true;
        }
        pending.add(job.key());
        queuedBytes += job.size;
        queue.addFirst(job);
        return true;
    }

    public synchronized boolean isPending(String key) {
        return pending.contains(key);
    }

    public synchronized int queued() {
        return pending.size();
    }

    /** True while files are moving: the viewer holds back its own prefetching then. */
    public synchronized boolean busy() {
        return !active.isEmpty();
    }

    /** What's moving now, to stop it mid-file: a fast receiver or an HTTP connection. */
    private final java.util.Map<Job, Object> inFlight = new java.util.HashMap<Job, Object>();

    /** Stops everything: the queue, and the files moving now, on the phone and on the camera. */
    public synchronized void cancelAll() {
        queue.clear();
        pending.clear();
        for (Job j : active.keySet()) j.cancelled = true;
        queuedBytes = 0;
        for (final Object o : inFlight.values()) {
            if (o instanceof FastReceiver) ((FastReceiver) o).cancelled = true;
            else if (o instanceof java.util.concurrent.atomic.AtomicBoolean) ((java.util.concurrent.atomic.AtomicBoolean) o).set(true); // over USB
            else if (o instanceof HttpURLConnection) // closing the connection stops the camera's sending
                new Thread(new Runnable() { public void run() { try { ((HttpURLConnection) o).disconnect(); } catch (Throwable ignored) {} } }).start();
        }
    }

    private synchronized boolean wanted(Job j) { return !j.cancelled && pending.contains(j.key()); }

    /** Another worker still has this file (a stopped one, finishing): they'd write the same part file. */
    private boolean moving(String key) {
        for (Job a : active.keySet()) if (a.key().equals(key)) return true;
        return false;
    }

    /** The job's own camera is connected, over the cable or Wi-Fi. */
    private boolean reachable(Job j) {
        if (Hub.usbServes(j.cam)) return true;
        return link.isUp() && Hub.usb == null && (j.cam.equals(Hub.liveCam) || j.cam.equals(Hub.bgCam));
    }

    private synchronized void flying(Job j, Object o) {
        if (o == null) inFlight.remove(j); else inFlight.put(j, o);
    }

    /** A new connection: give fast transfer another chance. */
    public void linkChanged() {
        fastFailures = 0;
    }

    public void shutdown() {
        running = false;
        for (Thread t : workers) t.interrupt();
    }

    private void loop(int index) {
        while (running) {
            Job job;
            try {
                // the second worker only takes files when "Two files at once" is on
                while (index > 0 && (!store.opt("parallel") || Hub.lowBattery()) && running)
                    Thread.sleep(1000);
                while (Hub.criticalBattery() && running) // camera under 10%: finish nothing new until told to go on
                    Thread.sleep(1500);
                job = queue.takeFirst();
            } catch (InterruptedException e) {
                return;
            }
            synchronized (this) {
                try { while (moving(job.key()) && running) wait(200); } catch (InterruptedException e) { return; }
                active.put(job, new long[] {0});
            }
            String error = null;
            Uri uri = null;
            int tries = store.opt("retry") ? MAX_TRIES : 1;
            for (int attempt = 1; attempt <= tries && running && wanted(job); attempt++) {
                try {
                    // only from the camera the job is for: another camera can have a file of the same name
                    while (!reachable(job) && running && wanted(job))
                        Thread.sleep(500);
                    if (!wanted(job)) break; // stopped while waiting for its camera
                    File part = download(job);
                    if (!wanted(job)) { part.delete(); break; } // stopped while it came in: not saved
                    uri = save(job, part);
                    part.delete();
                    error = null;
                    break;
                } catch (InterruptedException e) {
                    return;
                } catch (Exception e) {
                    error = e.getMessage() == null ? e.toString() : e.getMessage();
                    try {
                        Thread.sleep(Math.min(8000, 1000L * attempt));
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
            }
            boolean idle;
            synchronized (this) {
                active.remove(job);
                notifyAll();
                // saved means imported, even if Stop came just after; else stopped is stopped
                boolean cancelled = uri == null && (job.cancelled || !pending.contains(job.key()));
                if (!job.cancelled || uri != null) pending.remove(job.key());
                if (!cancelled)
                    queuedBytes = Math.max(0, queuedBytes - job.size);
                idle = pending.isEmpty() && active.isEmpty();
                if (idle && batchT0 > 0) {
                    long ms = SystemClock.elapsedRealtime() - batchT0;
                    lastBatchMbps = ms > 1500 ? (received - batchB0) / 1048576.0 / (ms / 1000.0) : 0;
                    lastBatchVia = via;
                    batchT0 = 0;
                }
                if (cancelled) {
                    if (idle) main.post(new Runnable() { public void run() { listener.onIdle(); } });
                    continue;
                }
            }
            final Job j = job;
            final Uri u = uri;
            final String err = error;
            if (u != null) {
                store.markImported(j.key(), u, j.size, j.time);
                main.post(new Runnable() { public void run() { listener.onImported(j, u); } });
            } else {
                main.post(new Runnable() { public void run() { listener.onFailed(j, err); } });
            }
            if (idle)
                main.post(new Runnable() { public void run() { listener.onIdle(); } });
        }
    }

    private File download(Job job) throws IOException {
        File part = new File(context.getCacheDir(), job.id.replace('/', '_') + "." + job.ext + ".part");
        UsbCamera usb = Hub.usb;
        via = usb != null && job.cam.equals(usb.cam) ? "USB" : "Wi-Fi";
        if (usb != null && job.cam.equals(usb.cam)) return overUsb(usb, job, part);
        File marker = new File(part.getPath() + ".fast");
        if (!store.opt("resume") || marker.exists()) { // an interrupted fast transfer has holes: start over
            part.delete();
            marker.delete();
        }
        long have = part.exists() ? part.length() : 0;
        if (have > job.size) {
            part.delete();
            have = 0;
        }
        if (have == job.size)
            return part;

        // fast transfer first, for whole files; a partial file from HTTP resumes over HTTP
        if (store.opt("fastTransfer") && fastFailures < 2 && have == 0 && fast(job, part))
            return part;
        if (!wanted(job)) throw new IOException("Stopped");

        HttpURLConnection c = link.open("/file/" + job.folder + "/" + job.fileName(), 30000);
        flying(job, c);
        try {
            if (have > 0) {
                c.setRequestProperty("Range", "bytes=" + have + "-");
                c.setRequestProperty("Accept-Encoding", "identity");
            } else {
                c.setRequestProperty("Accept-Encoding", store.opt("compress") ? "deflate" : "identity");
            }
            int code = c.getResponseCode();
            boolean append;
            if (code == 206) {
                append = true;
            } else if (code == 200) {
                append = false;
                have = 0;
            } else {
                throw new IOException("Camera answered HTTP " + code);
            }
            InputStream in = c.getInputStream();
            if ("deflate".equalsIgnoreCase(c.getContentEncoding()))
                in = new InflaterInputStream(in, new Inflater(), BUF);

            OutputStream out = new BufferedOutputStream(new FileOutputStream(part, append), BUF);
            byte[] buf = new byte[BUF];
            long done = have;
            setDone(job, done);
            try {
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    progress(job, done, n);
                }
            } finally {
                out.close();
                in.close();
            }
            if (done != job.size)
                throw new IOException("Transfer cut at " + done + " of " + job.size + " bytes");
            return part;
        } catch (IOException e) {
            c.disconnect(); // a broken connection must not go back to the keep-alive pool
            throw e;
        } finally {
            flying(job, null);
        }
    }

    /** Over the cable: the whole file in one go (PTP doesn't resume). */
    private File overUsb(UsbCamera usb, final Job job, File part) throws IOException {
        new File(part.getPath() + ".fast").delete();
        if (!wanted(job)) throw new IOException("Stopped");
        setDone(job, 0);
        final long[] last = { 0 };
        final java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        flying(job, stop);
        OutputStream out = new BufferedOutputStream(new FileOutputStream(part, false), BUF);
        try {
            usb.copy(job.folder, job.fileName(), out, new UsbPtp.Progress() {
                public void at(long done, long total) throws IOException {
                    if (stop.get()) throw new IOException("Stopped");
                    progress(job, done, done - last[0]);
                    last[0] = done;
                }
            });
        } catch (IOException e) {
            part.delete();
            throw e;
        } finally {
            out.close();
            flying(job, null);
        }
        if (part.length() != job.size) {
            part.delete();
            throw new IOException("Transfer cut at " + part.length() + " of " + job.size + " bytes");
        }
        return part;
    }

    /** ALX over UDP. The file arrives out of order, so a failed attempt is thrown away, never resumed. */
    private boolean fast(final Job job, File part) {
        File marker = new File(part.getPath() + ".fast");
        try {
            marker.createNewFile();
            FastReceiver r = new FastReceiver(InetAddress.getByName(link.host()), FastReceiver.PORT);
            r.binder = new FastReceiver.Binder() {
                public void bind(DatagramSocket s) throws IOException {
                    link.bind(s);
                }
            };
            final long[] last = {0};
            flying(job, r);
            if (!wanted(job)) return false;
            boolean ok = r.fetch(job.folder + "/" + job.fileName(), part, new FastReceiver.Progress() {
                public void progress(long bytes, long total) {
                    Importer.this.progress(job, bytes, bytes - last[0]);
                    last[0] = bytes;
                }
            });
            if (ok && part.length() != job.size) { // not the file that was listed: never keep it
                android.util.Log.w("AlphaLink", "fast transfer of " + job.fileName() + " gave " + part.length() + " bytes, expected " + job.size);
                ok = false;
            }
            if (ok) {
                flying(job, null);
                fastFailures = 0;
                marker.delete();
                return true;
            }
            flying(job, null);
            if (r.cancelled) { part.delete(); marker.delete(); return false; } // stopped, not a failure
            fastFailures++;
            android.util.Log.w("AlphaLink", "fast transfer of " + job.fileName() + " failed: " + r.lastError + ", using HTTP");
        } catch (IOException e) {
            fastFailures++;
        }
        part.delete();
        marker.delete();
        setDone(job, 0);
        return false;
    }

    private synchronized void setDone(Job job, long done) {
        long[] d = active.get(job);
        if (d != null) d[0] = done;
    }

    private void progress(Job job, long done, long delta) {
        long now = SystemClock.elapsedRealtime();
        synchronized (this) {
            long[] d = active.get(job);
            if (d != null) d[0] = done;
            received += Math.max(0, delta);
            if (batchT0 == 0) { batchT0 = now; batchB0 = received - Math.max(0, delta); }
            if (now - lastReport < 250) return;
            lastReport = now;
            sampleT[sampleN % 16] = now;
            sampleB[sampleN % 16] = received;
            sampleN++;
        }
        report(now);
    }

    private void report(long now) {
        final Job lead;
        final long leadDone;
        double mbps = 0;
        long remaining;
        synchronized (this) {
            if (active.isEmpty()) return;
            lead = active.keySet().iterator().next();
            leadDone = active.get(lead)[0];
            // speed over the last ~2 s of samples, across all files in flight
            int newest = (sampleN - 1) % 16;
            for (int back = Math.min(sampleN - 1, 8); back >= 1; back--) {
                int oldest = (sampleN - 1 - back) % 16;
                long dt = sampleT[newest] - sampleT[oldest];
                if (dt > 0) { mbps = (sampleB[newest] - sampleB[oldest]) / 1048576.0 / (dt / 1000.0); break; }
            }
            long inFlightLeft = 0, inFlightSize = 0;
            for (java.util.Map.Entry<Job, long[]> e : active.entrySet()) {
                inFlightLeft += Math.max(0, e.getKey().size - e.getValue()[0]);
                inFlightSize += e.getKey().size;
            }
            remaining = inFlightLeft + Math.max(0, queuedBytes - inFlightSize);
        }
        final double speed = mbps;
        final long eta = speed > 0.05 ? (long) (remaining / 1048576.0 / speed) : -1;
        final int q = queued();
        main.post(new Runnable() {
            public void run() {
                listener.onProgress(lead.fileName(), leadDone, lead.size, speed, q, eta);
            }
        });
    }

    private Uri save(Job job, File part) throws IOException {
        return save(context, store, job, part);
    }

    /** Saves a downloaded file where it belongs (its collection's folder, else by the Folders setting). */
    static Uri save(Context context, Store store, Job job, File part) throws IOException {
        boolean raw = job.ext.equals("ARW");
        // a shot in a collection goes to the collection's folder; one saved while a collection is on joins it
        String col = Collections.of(store, job.id, job.cam, job.time);
        Collections.Col c = Collections.get(store, col);
        if (c == null) {
            c = Collections.active(store);
            if (c != null && store.str("col:" + job.id) == null) Collections.assign(store, job.id, c.id);
        }
        if (c != null) Collections.touch(store, c.id);
        return saveToGallery(context, part, job.fileName(), raw ? "image/x-sony-arw" : "image/jpeg",
                c != null ? c.folder() : folderFor(store, job.cam, job.time, raw), job.time);
    }

    /**
     * Where a file goes, by the Folders setting: Pictures/AlphaLink/CAMERA/DATE/ (default),
     * Pictures/AlphaLink/JPEG and /RAW, or all in Pictures/AlphaLink.
     */
    static String folderFor(Store store, String cam, long time, boolean raw) {
        String f = store.folders();
        if (f.equals(Store.FOLDERS[1])) return raw ? RAW_FOLDER : JPEG_FOLDER;
        if (f.equals(Store.FOLDERS[2])) return FOLDER;
        Cameras.Cam c = Cameras.get(store, cam);
        String name = (c == null ? "Camera" : c.label()).replaceAll("[^A-Za-z0-9 ._()\\-α]", "").trim();
        if (name.length() == 0) name = "Camera";
        long t = time + (c == null ? 0 : c.offset);
        String day = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date(t));
        return FOLDER + name + "/" + day + "/";
    }

    /** Copies a finished file into Pictures/AlphaLink/... through MediaStore. */
    static Uri saveToGallery(Context context, File part, String name, String mime, String folder, long time) throws IOException {
        ContentResolver r = context.getContentResolver();
        ContentValues v = new ContentValues();
        v.put("_display_name", name);
        v.put("mime_type", mime);
        v.put("relative_path", folder);     // MediaStore.MediaColumns.RELATIVE_PATH (API 29)
        v.put("is_pending", 1);             // MediaStore.MediaColumns.IS_PENDING (API 29)
        if (time > 0)
            v.put("datetaken", time);

        Uri uri = null;
        try {
            uri = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        } catch (Exception ignored) {}
        if (uri == null) // some builds reject RAW MIME types in the Images table
            uri = r.insert(MediaStore.Files.getContentUri("external"), v);
        if (uri == null)
            throw new IOException("Could not create " + name + " in " + folder);

        try {
            OutputStream out = r.openOutputStream(uri);
            if (out == null) throw new IOException("Could not write " + name);
            try {
                InputStream in = new FileInputStream(part);
                try {
                    byte[] buf = new byte[BUF];
                    int n;
                    while ((n = in.read(buf)) > 0)
                        out.write(buf, 0, n);
                } finally {
                    in.close();
                }
            } finally {
                out.close();
            }
        } catch (IOException e) { // no half-made, hidden entry left behind
            try { r.delete(uri, null, null); } catch (Exception ignored) {}
            throw e;
        } catch (RuntimeException e) {
            try { r.delete(uri, null, null); } catch (Exception ignored) {}
            throw new IOException("Could not write " + name + ": " + e.getMessage());
        }
        ContentValues done = new ContentValues();
        done.put("is_pending", 0);
        r.update(uri, done, null, null);
        return uri;
    }

    public static String formatEta(long sec) {
        if (sec < 0) return "";
        if (sec < 60) return sec + " s";
        return String.format(Locale.US, "%d min %02d s", sec / 60, sec % 60);
    }
}
