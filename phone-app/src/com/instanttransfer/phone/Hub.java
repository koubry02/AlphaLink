package com.instanttransfer.phone;

import android.content.Context;
import android.net.Uri;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The parts the gallery and the background service share: one store, one camera link, one
 * importer and one thumbnail cache per process, so both see the same transfers.
 */
final class Hub {
    static Store store;
    static CameraLink link;
    static Importer importer;
    static ThumbLoader thumbs;
    /** The camera on a USB cable in MTP mode, its card read (null when none). */
    static volatile UsbCamera usb;

    /** Runs on the main thread after something on the cable's card changed (MainActivity reads it again). */
    static volatile Runnable usbCardChanged;

    /** The shots of this camera can be read over the cable right now. */
    static boolean usbServes(String cam) {
        UsbCamera u = usb;
        return u != null && cam != null && cam.equals(u.cam);
    }

    /** Id of the camera Send as you shoot is receiving from (null when none). */
    static volatile String bgCam;

    /** Id of the camera connected right now (null when none). */
    static volatile String liveCam;
    /** The connected camera's battery, -1 when unknown. */
    static volatile int cameraBattery = -1;
    /** The user chose to go on below 10%. */
    static volatile boolean ignoreLowBattery;

    // Send as you shoot, as the background service sees it (shown in the app's camera pill)
    static volatile String bgState = "Waiting for the camera";
    static volatile boolean bgFound;
    static volatile int bgSaved;
    static volatile long bgListAt; // when the service last saved the camera's shot list

    /** Under 20%: one file at a time, nothing loaded ahead. */
    static boolean lowBattery() { return cameraBattery >= 0 && cameraBattery < 20; }
    /** Under 10%: the file in flight finishes, nothing new starts unless the user says so. */
    static boolean criticalBattery() { return cameraBattery >= 0 && cameraBattery < 10 && !ignoreLowBattery; }

    private static final CopyOnWriteArrayList<Importer.Listener> listeners = new CopyOnWriteArrayList<Importer.Listener>();

    private Hub() {}

    static synchronized void init(Context c) {
        if (store != null) return;
        final Context app = c.getApplicationContext();
        Library.ctx = app;
        store = new Store(app);
        link = new CameraLink(app);
        thumbs = new ThumbLoader(app, link, store);
        importer = new Importer(app, link, store, new Importer.Listener() {
            public void onProgress(String name, long done, long total, double mbps, int queued, long etaSec) {
                for (Importer.Listener l : listeners) l.onProgress(name, done, total, mbps, queued, etaSec);
            }

            public void onImported(Importer.Job job, Uri uri) {
                // EXIF changes one after the other (each rewrites the file), then the camera's copy goes,
                // only once the phone's copy has been written and reads back whole
                final boolean turn = job.ext.equals("JPG") && store.rotation(job.id) != 0; // the user turned it: the copy shows it that way too
                final boolean geo = store.opt("location"), del = store.opt("deleteAfter");
                if (turn || geo || del) {
                    final Importer.Job j = job;
                    final Uri u = uri;
                    final int deg = turn ? thumbs.rotation(job.id) : 0;
                    new Thread(new Runnable() {
                        public void run() {
                            try { if (turn) thumbs.writeOrientation(u, deg); } catch (Throwable ignored) {}
                            try { if (geo) Geo.tag(app, j, u); } catch (Throwable ignored) {}
                            if (del && intact(app, j, u)) deleteAfter(j);
                        }
                    }, "after-save").start();
                }
                for (Importer.Listener l : listeners) l.onImported(job, uri);
            }

            public void onFailed(Importer.Job job, String reason) {
                for (Importer.Listener l : listeners) l.onFailed(job, reason);
            }

            public void onIdle() {
                for (Importer.Listener l : listeners) l.onIdle();
            }
        });
    }

    /** The saved copy opens and is about the size that came from the camera (EXIF edits change it a little). */
    static boolean intact(Context c, Importer.Job j, Uri u) {
        try {
            android.os.ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(u, "r");
            if (fd == null) return false;
            long size = fd.getStatSize();
            fd.close();
            if (size < j.size - 65536 || size > j.size + 1048576) return false;
            if (!j.ext.equals("JPG")) return true;
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            java.io.InputStream in = c.getContentResolver().openInputStream(u);
            try { android.graphics.BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
            return o.outWidth > 0 && o.outHeight > 0;
        } catch (Exception e) {
            return false;
        }
    }

    static void listen(Importer.Listener l) { listeners.addIfAbsent(l); }
    static void unlisten(Importer.Listener l) { listeners.remove(l); }

    /**
     * "Delete from the camera after saving": once every file of the shot that the chosen format
     * takes is on the phone, the shot goes, through the camera's image database where it can.
     * A file the format leaves behind (the RAW with JPG only) stays on the card.
     */
    static void deleteAfter(Importer.Job job) {
        String other = job.ext.equals("JPG") ? "ARW" : "JPG";
        boolean otherExists = other.equals("ARW") ? job.hasRaw : job.hasJpg;
        String f = store.format();
        boolean formatTakesOther = f.equals(Store.FORMAT_BOTH) || (other.equals("ARW") ? f.equals(Store.FORMAT_RAW) : f.equals(Store.FORMAT_JPG));
        if (!otherExists || (store.isImported(job.id + "." + other) && thumbs.exists(store.importedUri(job.id + "." + other)))) {
            deleteOnCamera(job.cam, "shot=" + job.folder + "/" + job.base);
        } else if (!formatTakesOther) {
            deleteOnCamera(job.cam, "file=" + job.folder + "/" + job.fileName());
        } // else: the other file is still coming; its import deletes the shot
    }

    /**
     * Deletes one file on the camera. Runs only after the importer has saved a checked copy
     * (checksum for fast transfer, full length for HTTP).
     */
    static void deleteOnCamera(final String cam, final String file) {
        final UsbCamera u = usbServes(cam) ? usb : null;
        new Thread(new Runnable() {
            public void run() {
                if (u != null) { // on the cable: delete there, then the card is read again
                    UsbCamera.io.execute(new Runnable() {
                        public void run() {
                            if (u.deleteSpec(file)) { Runnable r = usbCardChanged; if (r != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(r); }
                        }
                    });
                    return;
                }
                // over Wi-Fi only to the camera the shot is from: another can have a file of the same name
                if (!cam.equals(liveCam) && !cam.equals(bgCam)) {
                    android.util.Log.w("AlphaLink", "not deleting " + file + ": " + cam + " isn't the camera connected");
                    return;
                }
                try {
                    link.get("/api/delete?" + file, 10000);
                } catch (Exception e) {
                    android.util.Log.w("AlphaLink", "delete on camera failed for " + file + ": " + e);
                }
            }
        }, "delete").start();
    }
}
