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
    /** "folder/base" to {JPG handle, ARW handle}, 0 when that file isn't there. Replaced whole on each read. */
    volatile Map<String, int[]> handles = new HashMap<String, int[]>();
    volatile List<Photo> photos = new ArrayList<Photo>();
    /** Object sizes by handle, for reading parts of files. */
    private volatile Map<Integer, Long> sizes = new HashMap<Integer, Long>();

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
            if (UsbPtp.findInterface(d) == null) continue; // no bulk pipe each way: a game controller, a headset...
            boolean still = false;
            for (int i = 0; i < d.getInterfaceCount(); i++)
                if (d.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_STILL_IMAGE) still = true;
            if (d.getVendorId() == SonyUsb.SONY_VENDOR) return d;
            if (still) other = d;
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
        readClock();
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
        Map<String, int[]> handles = new HashMap<String, int[]>();
        Map<Integer, Long> sizes = new HashMap<Integer, Long>();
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
                sizes.put(o.handle, o.size);
                handles.get(id)[raw ? 1 : 0] = o.handle;
            } catch (Exception ignored) {}
        }
        this.handles = handles;
        this.sizes = sizes;
        embedded.clear();
        cam = matchCamera(store, shots);
        // keep what the phone already knew of each shot (its time from the camera app, and so on)
        Map<String, JSONObject> known = new HashMap<String, JSONObject>();
        byte[] old = Library.read(Library.listFile(cam));
        try {
            JSONArray was = old == null ? null : new JSONObject(new String(old, "UTF-8")).optJSONArray("photos");
            if (was != null) for (int i = 0; i < was.length(); i++) { JSONObject o = was.optJSONObject(i); if (o != null) known.put(o.optString("id"), o); }
        } catch (Exception ignored) {}
        // the card's dates are the camera's wall clock; the camera app's times may count differently:
        // shots both lists know tell the difference, and new shots get the same
        List<Long> deltas = new ArrayList<Long>();
        for (Map.Entry<String, JSONObject> e : shots.entrySet()) {
            JSONObject k = known.get(e.getKey());
            long t = e.getValue().optLong("time");
            if (k != null && k.optLong("time") > 0 && t > 0) deltas.add(k.optLong("time") - t);
            if (deltas.size() >= 15) break;
        }
        long delta = 0;
        if (!deltas.isEmpty()) { java.util.Collections.sort(deltas); delta = deltas.get(deltas.size() / 2); }
        JSONArray arr = new JSONArray();
        for (Map.Entry<String, JSONObject> e : shots.entrySet()) {
            if (delta != 0 && !known.containsKey(e.getKey()) && e.getValue().optLong("time") > 0)
                try { e.getValue().put("time", e.getValue().optLong("time") + delta); } catch (Exception ignored) {}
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
        List<Photo> photos = new ArrayList<Photo>();
        for (int i = 0; i < arr.length(); i++) photos.add(new Photo(arr.optJSONObject(i), cam));
        java.util.Collections.sort(photos, new java.util.Comparator<Photo>() {
            public int compare(Photo x, Photo y) { return Long.compare(y.time, x.time); }
        });
        this.photos = photos; // published sorted: others only read it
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
    private String matchCamera(Store store, Map<String, JSONObject> shots) {
        java.util.Set<String> ids = shots.keySet();
        boolean serial = info.serial.length() > 0;
        String key = "usb:" + (serial ? info.serial : info.model);
        // seen on the cable before, by its serial number: that's it
        String best = serial ? store.str(key) : null;
        if (best != null && Cameras.get(store, best) == null) best = null;
        if (best == null) { // first time: the camera whose list has the same files (same name and same size)
            int most = 0;
            for (Cameras.Cam c : Cameras.all(store)) {
                int n = 0;
                for (Photo p : Library.loadList(c.id)) {
                    JSONObject o = shots.get(p.folder + "/" + p.base);
                    if (o != null && ((p.jpg > 0 && p.jpg == o.optLong("jpg")) || (p.raw > 0 && p.raw == o.optLong("raw")))) n++;
                }
                if (n > most) { most = n; best = c.id; }
            }
        }
        if (best == null && !serial) best = store.str(key);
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
    synchronized void thumbs(Progress progress) {
        int n = 0;
        for (Photo p : photos) {
            if (Library.thumbFile(p).exists()) continue;
            if (handles.get(p.folder + "/" + p.base) == null) continue;
            try {
                int[] orient = { 1 };
                byte[] t = get("/thumb/" + p.folder + "/" + p.base, orient);
                if (t != null && t.length > 100) { Library.saveThumb(p, t); Library.saveOrient(p, orient[0]); }
            } catch (IOException e) {
                return;
            }
            if (progress != null && ++n % 20 == 0) progress.at("Small pictures: " + n);
        }
    }

    // ---------------------------------------------------------------- the camera's files, like its HTTP API

    /** The handle of a file on the card ("JPG" or "ARW"), 0 when it isn't there. */
    int handle(String folder, String base, String ext) {
        int[] h = handles.get(folder + "/" + base);
        return h == null ? 0 : ext.equalsIgnoreCase("ARW") ? h[1] : h[0];
    }

    private boolean partial() { return info.ops.contains(OC_GetPartialObject); }

    private static final int OC_GetPartialObject = 0x101B;

    /** Bytes [at, at+len) of a file, or fewer at its end. */
    byte[] part(int handle, long at, int len) throws IOException {
        UsbPtp.Result r = ptp.read(OC_GetPartialObject, new int[] { handle, (int) at, len }, null, null);
        if (!r.ok() || r.data == null) throw new IOException("The camera didn't send part of the file (0x" + Integer.toHexString(r.code) + ")");
        return r.data;
    }

    /** {embedded JPEG ranges, orientation} per handle, found once. */
    private final Map<Integer, Object[]> embedded = new java.util.concurrent.ConcurrentHashMap<Integer, Object[]>();

    private Object[] embedded(final int handle) {
        Object[] e = embedded.get(handle);
        if (e != null) return e;
        Long size = sizes.get(handle);
        int[] orient = { 1 };
        List<EmbeddedJpeg.Range> ranges = size == null || !partial() ? new ArrayList<EmbeddedJpeg.Range>()
                : EmbeddedJpeg.find(new EmbeddedJpeg.Source() {
                    public int read(byte[] dst, long at) throws IOException {
                        byte[] b = part(handle, at, dst.length);
                        System.arraycopy(b, 0, dst, 0, Math.min(b.length, dst.length));
                        return b.length;
                    }
                }, size, orient);
        e = new Object[] { ranges, orient[0] };
        embedded.put(handle, e);
        return e;
    }

    /**
     * What the camera app's HTTP API gives, read over the cable: "/thumb/F/B" (the small
     * picture), "/preview/F/B" (the big preview inside the file), "/file/F/NAME". The JPG's
     * orientation goes in orient[0] when given.
     */
    @SuppressWarnings("unchecked")
    byte[] get(String path, int[] orient) throws IOException {
        String[] q = path.split("/");
        if (q.length < 4) throw new IOException("Not on the card: " + path);
        String kind = q[1], folder = q[2], name = q[3];
        if (kind.equals("file")) {
            int dot = name.lastIndexOf('.');
            int h = dot < 0 ? 0 : handle(folder, name.substring(0, dot), name.substring(dot + 1));
            if (h == 0) throw new IOException("Not on the card: " + name);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            ptp.object(h, out, null);
            return out.toByteArray();
        }
        int jpg = handle(folder, name, "JPG"), raw = handle(folder, name, "ARW");
        if (jpg == 0 && raw == 0) throw new IOException("Not on the card: " + name);
        boolean thumb = kind.equals("thumb");
        // like the camera app: the JPG's embedded pictures first (quicker to find), else the RAW's
        int h = jpg != 0 ? jpg : raw;
        EmbeddedJpeg.Range pick = pick(h, thumb, orient);
        if (pick == null && raw != 0 && h != raw) { h = raw; pick = pick(raw, thumb, orient); }
        if (thumb) {
            if (pick != null) return part(h, pick.offset, pick.length);
            byte[] t = ptp.thumb(jpg != 0 ? jpg : raw);
            if (t == null) throw new IOException("No small picture for " + name);
            return t;
        }
        if (pick != null && (pick.length >= 64 * 1024 || jpg == 0)) return part(h, pick.offset, pick.length);
        if (jpg != 0) { // no proper preview inside: the whole JPG, scaled down on the phone
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            ptp.object(jpg, out, null);
            return out.toByteArray();
        }
        byte[] t = ptp.thumb(raw);
        if (t == null) throw new IOException("No preview for " + name);
        return t;
    }

    /** The smallest (thumb) or largest embedded JPEG of a file, or null; its orientation into orient. */
    @SuppressWarnings("unchecked")
    private EmbeddedJpeg.Range pick(int h, boolean thumb, int[] orient) {
        Object[] e = embedded(h);
        List<EmbeddedJpeg.Range> ranges = (List<EmbeddedJpeg.Range>) e[0];
        if (orient != null && !ranges.isEmpty()) orient[0] = (Integer) e[1];
        EmbeddedJpeg.Range pick = null;
        for (EmbeddedJpeg.Range r : ranges)
            if (pick == null || (thumb ? r.length < pick.length : r.length > pick.length)) pick = r;
        return pick;
    }

    /** Copies a whole file from the card into out. */
    void copy(String folder, String fileName, OutputStream out, UsbPtp.Progress progress) throws IOException {
        int dot = fileName.lastIndexOf('.');
        int h = dot < 0 ? 0 : handle(folder, fileName.substring(0, dot), fileName.substring(dot + 1));
        if (h == 0) throw new IOException(fileName + " isn't on the card");
        ptp.object(h, out, progress);
    }

    /** Deletes like the camera app's /api/delete: "shot=F/B" (JPG and ARW) or "file=F/NAME". */
    boolean deleteSpec(String spec) {
        try {
            String v = spec.substring(spec.indexOf('=') + 1);
            int slash = v.indexOf('/');
            String folder = v.substring(0, slash), name = v.substring(slash + 1);
            List<Integer> hs = new ArrayList<Integer>();
            if (spec.startsWith("shot=")) {
                int[] h = handles.get(folder + "/" + name);
                if (h != null) { if (h[0] != 0) hs.add(h[0]); if (h[1] != 0) hs.add(h[1]); }
            } else {
                int dot = name.lastIndexOf('.');
                int h = handle(folder, name.substring(0, dot), name.substring(dot + 1));
                if (h != 0) hs.add(h);
            }
            return !hs.isEmpty() && delete(hs) == hs.size();
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- import and delete

    /** Deletes files from the card. Returns how many went. */
    int delete(List<Integer> hs) {
        int n = 0;
        for (int h : hs) {
            try { if (ptp.delete(h)) n++; } catch (IOException e) { break; }
        }
        return n;
    }

    /** Reads the battery again (the camera runs on it while on the cable). */
    void refreshBattery() { battery = battery(); }

    // the camera's clock, through PTP's standard date-and-time property
    private static final int PROP_DATETIME = 0x5011, OC_GetDevicePropDesc = 0x1014, OC_SetDevicePropValue = 0x1016;
    /** Phone wall clock minus the camera's, ms; Long.MIN_VALUE when the camera doesn't say. */
    volatile long clockOff = Long.MIN_VALUE;
    /** The camera takes a new time over the cable. */
    volatile boolean clockSettable;
    volatile String clockText;

    /** Reads the camera's date and time (and whether it can be set this way). */
    void readClock() {
        clockOff = Long.MIN_VALUE;
        if (!info.props.contains(PROP_DATETIME)) return;
        try {
            UsbPtp.Result r = ptp.read(0x1015, new int[] { PROP_DATETIME }, null, null);
            if (!r.ok()) return;
            String v = UsbPtp.readString(r.data);
            if (v.length() < 15) return;
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US);
            long cam = f.parse(v.substring(0, 15)).getTime(); // its wall clock, read as the phone's zone
            clockOff = System.currentTimeMillis() - cam;
            clockText = new java.text.SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.getDefault()).format(new java.util.Date(cam));
            UsbPtp.Result d = ptp.read(OC_GetDevicePropDesc, new int[] { PROP_DATETIME }, null, null);
            clockSettable = d.ok() && d.data != null && d.data.length > 4 && d.data[4] == 1; // GetSet: 1 = can be set
        } catch (Throwable ignored) {}
    }

    /** More than two minutes from the phone's clock (e.g. reset after the battery came out). */
    boolean clockWrong() { return clockOff != Long.MIN_VALUE && Math.abs(clockOff) > 120000; }

    /** Sets the camera's clock to the phone's wall time. True when the camera then shows it. */
    boolean setClock() {
        try {
            String now = new java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).format(new java.util.Date());
            UsbPtp.Result r = ptp.send(OC_SetDevicePropValue, new int[] { PROP_DATETIME }, UsbPtp.ptpString(now));
            readClock();
            return r.ok() && !clockWrong();
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * Battery percent from PTP's BatteryLevel property, or -1. Cameras report it on their own
     * scale (0..100, or a few steps like 0..4): the property's description says which.
     */
    private int battery() {
        try {
            UsbPtp.Result d = ptp.read(0x1014, new int[] { 0x5001 }, null, null);
            if (d.ok() && d.data != null && d.data.length >= 8) {
                java.nio.ByteBuffer b = d.buf();
                int type = b.getShort(2) & 0xFFFF;
                int size = type == 0x0001 || type == 0x0002 ? 1 : type == 0x0003 || type == 0x0004 ? 2 : type == 0x0005 || type == 0x0006 ? 4 : 0;
                if (size > 0 && d.data.length >= 5 + 2 * size + 1) {
                    long cur = val(b, 5 + size, size);
                    int form = d.data[5 + 2 * size] & 0xFF, at = 6 + 2 * size;
                    if (form == 1 && d.data.length >= at + 3 * size) { // range: min, max, step
                        long min = val(b, at, size), max = val(b, at + size, size);
                        if (max > min) return (int) Math.max(0, Math.min(100, (cur - min) * 100 / (max - min)));
                    } else if (form == 2 && d.data.length >= at + 2) { // a list of values
                        int n = b.getShort(at) & 0xFFFF;
                        long max = 0;
                        for (int i = 0; i < n && at + 2 + (i + 1) * size <= d.data.length; i++) max = Math.max(max, val(b, at + 2 + i * size, size));
                        if (max > 0) return (int) Math.max(0, Math.min(100, cur * 100 / max));
                    }
                    if (cur >= 0 && cur <= 100) return (int) cur;
                }
            }
        } catch (Throwable ignored) {}
        return -1; // unknown is safer than a guess: no low-battery stop on a wrong number
    }

    private static long val(java.nio.ByteBuffer b, int at, int size) {
        return size == 1 ? b.get(at) & 0xFF : size == 2 ? b.getShort(at) & 0xFFFF : b.getInt(at) & 0xFFFFFFFFL;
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
