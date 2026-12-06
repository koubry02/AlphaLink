package com.instanttransfer.phone;

import android.content.Context;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The camera on a USB cable (USB-C OTG adapter or cable): its card read straight from the phone,
 * no Wi-Fi. In MTP mode: the card's shots go into the library, thumbnails, import, delete, camera
 * details. In app install mode: AlphaLink is installed or updated on the camera.
 * Everything here blocks: call it on UsbCamera.io.
 */
final class UsbCamera {
    static final String PERMISSION = "com.sony.playmemories.mobile.USB_PERMISSION";

    /** One thread for everything on the cable, in order. */
    static final java.util.concurrent.ExecutorService io = java.util.concurrent.Executors.newSingleThreadExecutor();

    enum Mode { MTP, INSTALL, MASS_STORAGE, OTHER }

    final UsbDevice device;
    final Mode mode;
    final UsbPtp ptp;
    final UsbPtp.DeviceInfo info;

    // from reading the card
    String cam;
    long free = -1, capacity = -1;
    int battery = -1;
    String lens;
    /** "folder/base" to {JPG handle, ARW handle}, 0 when that file isn't there. */
    final Map<String, int[]> handles = new HashMap<String, int[]>();
    final List<Photo> photos = new ArrayList<Photo>();

    private UsbCamera(UsbDevice d, Mode m, UsbPtp p, UsbPtp.DeviceInfo i) {
        device = d;
        mode = m;
        ptp = p;
        info = i;
    }

    void close() {
        if (ptp != null) {
            if (mode == Mode.MTP) ptp.closeSession();
            ptp.close();
        }
    }

    /** A camera (any Sony device, or anything that speaks PTP) on the USB port, or null. */
    static UsbDevice find(UsbManager m) {
        if (m == null) return null;
        UsbDevice other = null;
        for (UsbDevice d : m.getDeviceList().values()) {
            if (d.getVendorId() == SonyUsb.SONY_VENDOR) return d;
            for (int i = 0; i < d.getInterfaceCount(); i++)
                if (d.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_STILL_IMAGE) other = d;
        }
        return other;
    }

    static boolean isSony(UsbDevice d) { return d != null && d.getVendorId() == SonyUsb.SONY_VENDOR; }

    /** Opens the camera and finds out which mode its USB is in. Needs permission already. */
    static UsbCamera open(UsbManager m, UsbDevice d) throws IOException {
        if (UsbPtp.isMassStorage(d)) return new UsbCamera(d, Mode.MASS_STORAGE, null, null);
        UsbPtp p = UsbPtp.open(m, d);
        try {
            UsbPtp.DeviceInfo info = p.deviceInfo();
            Mode mode = SonyUsb.isAppInstall(info) ? Mode.INSTALL : Mode.MTP;
            if (mode == Mode.MTP) p.openSession();
            return new UsbCamera(d, mode, p, info);
        } catch (IOException e) {
            p.close();
            throw e;
        }
    }

    String label() {
        String model = info != null && info.model.length() > 0 ? info.model : device.getProductName();
        return model == null ? "Camera" : model.replace("ILCE-", "α");
    }

    // ---------------------------------------------------------------- reading the card

    interface Progress { void at(String what); }

    /** Lists the card, matches it to a camera AlphaLink knows (or adds one), saves the list. */
    void readCard(Context c, Store store, Progress progress) throws IOException {
        battery = battery();
        lens = SonyUsb.isExtCmd(info) ? SonyUsb.lens(ptp) : null;
        Map<Integer, String> folders = new HashMap<Integer, String>();
        List<UsbPtp.ObjectInfo> files = new ArrayList<UsbPtp.ObjectInfo>();
        free = 0;
        capacity = 0;
        for (int s : ptp.storages()) {
            long[] space = ptp.storageSpace(s);
            if (space != null) { capacity += space[0]; free += space[1]; }
            List<Integer> todo = new ArrayList<Integer>();
            int before = files.size();
            walk(ptp.handles(s, 0), folders, files, todo, progress);
            // a camera that lists only the top level: go into each folder
            if (files.size() == before)
                for (int i = 0; i < todo.size() && i < 2000; i++) walk(ptp.handles(s, todo.get(i)), folders, files, todo, progress);
        }
        // shots: JPG and ARW of the same name in the same folder are one shot
        Map<String, JSONObject> shots = new HashMap<String, JSONObject>();
        handles.clear();
        java.text.SimpleDateFormat when = new java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US);
        for (UsbPtp.ObjectInfo o : files) {
            int dot = o.name.lastIndexOf('.');
            String ext = o.name.substring(dot + 1).toUpperCase(Locale.ROOT), base = o.name.substring(0, dot);
            String folder = folders.containsKey(o.parent) ? folders.get(o.parent) : "DCIM";
            String id = folder + "/" + base;
            try {
                JSONObject j = shots.get(id);
                if (j == null) {
                    j = new JSONObject();
                    j.put("id", id).put("folder", folder).put("base", base).put("jpg", 0).put("raw", 0);
                    long t = 0;
                    String d = o.captured.length() >= 15 ? o.captured : o.modified;
                    try { if (d.length() >= 15) t = when.parse(d.substring(0, 15)).getTime(); } catch (Exception ignored) {}
                    j.put("time", t);
                    shots.put(id, j);
                    handles.put(id, new int[2]);
                }
                boolean raw = ext.equals("ARW");
                j.put(raw ? "raw" : "jpg", o.size);
                handles.get(id)[raw ? 1 : 0] = o.handle;
            } catch (Exception ignored) {}
        }
        cam = matchCamera(store, shots.keySet());
        // keep what the phone already knew of each shot (its time from the camera app, and so on)
        Map<String, JSONObject> known = new HashMap<String, JSONObject>();
        byte[] old = Library.read(Library.listFile(cam));
        try {
            JSONArray was = old == null ? null : new JSONObject(new String(old, "UTF-8")).optJSONArray("photos");
            if (was != null) for (int i = 0; i < was.length(); i++) { JSONObject o = was.optJSONObject(i); if (o != null) known.put(o.optString("id"), o); }
        } catch (Exception ignored) {}
        JSONArray arr = new JSONArray();
        for (Map.Entry<String, JSONObject> e : shots.entrySet()) {
            JSONObject now = e.getValue(), k = known.get(e.getKey());
            try {
                if (k != null) {
                    k.remove("gone");
                    k.put("jpg", now.optLong("jpg")).put("raw", now.optLong("raw"));
                    if (k.optLong("time") <= 0) k.put("time", now.optLong("time"));
                    now = k;
                }
            } catch (Exception ignored) {}
            arr.put(now);
        }
        try {
            JSONObject root = new JSONObject().put("photos", arr);
            Library.saveList(cam, root.toString().getBytes("UTF-8"));
        } catch (Exception ignored) {}
        photos.clear();
        for (int i = 0; i < arr.length(); i++) photos.add(new Photo(arr.optJSONObject(i), cam));
        java.util.Collections.sort(photos, new java.util.Comparator<Photo>() {
            public int compare(Photo x, Photo y) { return Long.compare(y.time, x.time); }
        });
    }

    private void walk(int[] hs, Map<Integer, String> folders, List<UsbPtp.ObjectInfo> files, List<Integer> todo, Progress progress) throws IOException {
        for (int i = 0; i < hs.length; i++) {
            if (progress != null && i % 25 == 0) progress.at("Reading the card: " + (files.size() + i) + " files");
            if (folders.containsKey(hs[i])) continue;
            UsbPtp.ObjectInfo o = ptp.objectInfo(hs[i]);
            if (o == null) continue;
            if (o.folder()) {
                folders.put(o.handle, o.name);
                todo.add(o.handle);
                continue;
            }
            String n = o.name.toUpperCase(Locale.ROOT);
            if ((n.endsWith(".JPG") || n.endsWith(".JPEG") || n.endsWith(".ARW")) && n.lastIndexOf('.') > 0) files.add(o);
        }
    }

    /**
     * Which known camera this card belongs to: the one whose last list shares the most shots
     * with it, else the one seen on this cable before, else a new camera.
     */
    private String matchCamera(Store store, java.util.Set<String> ids) {
        String key = "usb:" + (info.serial.length() > 0 ? info.serial : info.model);
        String best = null;
        int most = 0;
        for (Cameras.Cam c : Cameras.all(store)) {
            int n = 0;
            for (Photo p : Library.loadList(c.id)) if (ids.contains(p.folder + "/" + p.base)) n++;
            if (n > most) { most = n; best = c.id; }
        }
        if (best == null) best = store.str(key);
        if (best == null && ids.isEmpty() && Cameras.current(store) != null) best = Cameras.current(store).id; // empty card: the usual camera
        if (best == null || Cameras.get(store, best) == null) {
            Cameras.Cam c = new Cameras.Cam();
            c.id = "u" + Integer.toHexString(key.hashCode());
            if (Cameras.get(store, c.id) == null) {
                c.model = info.model;
                c.version = null;
                Cameras.put(store, c);
            }
            best = c.id;
        }
        store.setStr(key, best);
        Cameras.Cam c = Cameras.get(store, best);
        if (c != null) {
            if (c.model == null || c.model.length() == 0) c.model = info.model;
            c.lastSeen = System.currentTimeMillis();
            c.shots = ids.size();
            Cameras.put(store, c);
        }
        return best;
    }

    /** Saves small pictures for shots that have none yet, newest first. */
    void thumbs(Progress progress) {
        int n = 0;
        for (Photo p : photos) {
            if (Library.thumbFile(p).exists()) continue;
            int[] h = handles.get(p.folder + "/" + p.base);
            if (h == null) continue;
            try {
                byte[] t = ptp.thumb(h[0] != 0 ? h[0] : h[1]);
                if (t != null && t.length > 100) Library.saveThumb(p, t);
            } catch (IOException e) {
                return;
            }
            if (progress != null && ++n % 20 == 0) progress.at("Small pictures: " + n);
        }
    }

    // ---------------------------------------------------------------- import and delete

    interface Copied { void at(String name, long done, long total, int file, int files); }

    /** Copies files to the phone (Pictures/AlphaLink, as Settings say). Returns {saved, failed}. */
    int[] importJobs(Context c, Store store, List<Importer.Job> jobs, final Copied progress, java.util.concurrent.atomic.AtomicBoolean stop) {
        int ok = 0, bad = 0;
        File tmpDir = new File(c.getCacheDir(), "usb");
        tmpDir.mkdirs();
        for (int i = 0; i < jobs.size() && !stop.get(); i++) {
            final Importer.Job j = jobs.get(i);
            int[] h = handles.get(j.folder + "/" + j.base);
            int handle = h == null ? 0 : j.ext.equals("ARW") ? h[1] : h[0];
            if (handle == 0) { bad++; continue; }
            File part = new File(tmpDir, j.fileName() + ".part");
            final int index = i, count = jobs.size();
            try {
                OutputStream out = new BufferedOutputStream(new FileOutputStream(part), 256 * 1024);
                try {
                    if (progress != null) progress.at(j.fileName(), 0, j.size, index, count);
                    ptp.object(handle, out, new UsbPtp.Progress() {
                        long last;
                        public void at(long done, long total) {
                            long now = System.currentTimeMillis();
                            if (progress != null && now - last > 200) { last = now; progress.at(j.fileName(), done, total, index, count); }
                        }
                    });
                } finally {
                    out.close();
                }
                if (j.size > 0 && part.length() != j.size) throw new IOException("Got " + part.length() + " of " + j.size + " bytes");
                android.net.Uri u = Importer.save(c, store, j, part);
                store.markImported(j.key(), u);
                ok++;
            } catch (Exception e) {
                bad++;
                android.util.Log.w("AlphaLink", "USB import of " + j.fileName() + ": " + e);
            } finally {
                part.delete();
            }
        }
        return new int[] { ok, bad };
    }

    /** Deletes files from the card. Returns how many went. */
    int delete(List<Integer> hs) {
        int n = 0;
        for (int h : hs) {
            try { if (ptp.delete(h)) n++; } catch (IOException e) { break; }
        }
        return n;
    }

    /** Battery percent from the standard PTP property, or -1. */
    private int battery() {
        try {
            UsbPtp.Result r = ptp.read(0x1015, new int[] { 0x5001 }, null, null);
            if (r.ok() && r.data != null && r.data.length >= 1) return r.data[0] & 0xFF;
        } catch (Throwable ignored) {}
        return -1;
    }

    // ---------------------------------------------------------------- the camera app

    /** The newest AlphaLink camera app the phone has: a downloaded update, else the one built in. */
    static File cameraApk(Context c, Store store) {
        File dl = Updates.cameraApk(c);
        String dlVersion = store.str("update.cameraApk");
        String mine = Updates.installedVersion(c);
        if (dl != null && dlVersion != null && Updates.compare(dlVersion, mine) > 0) return dl;
        File out = new File(new File(c.getCacheDir(), "usb"), "AlphaLink-camera.apk");
        out.getParentFile().mkdirs();
        try {
            java.io.InputStream in = c.getAssets().open("AlphaLink-camera.apk");
            OutputStream o = new FileOutputStream(out);
            try {
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) o.write(b, 0, n);
            } finally {
                in.close();
                o.close();
            }
            return out;
        } catch (IOException e) {
            return dl;
        }
    }

    /** The version of cameraApk(): the phone's own when built in. */
    static String cameraApkVersion(Context c, Store store, File apk) {
        if (apk != null && apk.equals(Updates.cameraApk(c))) return store.str("update.cameraApk");
        return Updates.installedVersion(c);
    }
}
