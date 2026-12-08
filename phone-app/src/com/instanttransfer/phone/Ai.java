package com.instanttransfer.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;

import org.tensorflow.lite.Interpreter;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The on-device models (TensorFlow Lite, Google's MediaPipe models, Apache 2.0). They're
 * downloaded once, on first use, and then everything runs on the phone, offline: nothing about
 * a photo leaves it.
 *
 * - Subject: tap on a thing, get its mask (MediaPipe interactive segmenter, "magic touch").
 * - Faces and eyes: face detector plus face landmarks; eyes count as closed from how open the
 *   lids are (upper to lower lid against the eye's width).
 * - Sky and the scene: DeepLabV3+ (MobileNetEdgeTPUV2-XS) trained on ADE20K, from TensorFlow
 *   Models' EdgeTPU vision project (Apache 2.0), int8, as mirrored by NXP. Labels every pixel with
 *   one of 31 kinds of thing (sky, tree, road, person, water...), or 0 for none of them.
 * - Hair, skin, face and clothes: MediaPipe's multiclass selfie segmenter (Apache 2.0).
 * - Depth: Depth Anything V2 (small, MIT), as exported by Qualcomm AI Hub.
 * - Erase: LaMa with dilated convolutions (Apache 2.0), as exported by Qualcomm AI Hub.
 * - Larger: Real-ESRGAN x4plus (BSD-3) and Qualcomm's QuickSRNet large (BSD-3), from Qualcomm AI Hub.
 *
 * The big ones run on the phone's GPU when it can (LiteRT's GPU delegate), else on the CPU.
 */
final class Ai {
    private Ai() {}

    private static final String BASE = "https://storage.googleapis.com/mediapipe-models/";
    static final String SUBJECT = "magic_touch.tflite";
    static final String FACES = "face_landmarker.task";
    static final String SKY = "sky_ade20k.tflite";
    static final String PARTS = "selfie_multiclass_256x256.tflite";
    static final String DEPTH = "depth_anything_v2.tflite";
    static final String ERASE = "lama_dilated.tflite";
    static final String SR_FAST = "quicksrnetlarge.tflite";
    static final String SR_BEST = "real_esrgan_x4plus.tflite";
    /** Qualcomm AI Hub's exports, a zip per model, pinned to one release. */
    private static final String HUB = "https://qaihub-public-assets.s3.us-west-2.amazonaws.com/qai-hub-models/models/";
    private static final String HUB_RELEASE = "v0.68.0";
    private static final String SKY_URL = "https://huggingface.co/nxp/deeplabv3-ade20k-imx/resolve/d3f9d37a424a7f9da97d4bc14a07165fe82271b3/"
            + "assets/quantized_tflite_model/deeplabv3plus_mobilenet_edgetpuv2_xs_fused_quant.tflite";

    interface Progress { void done(String error); }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "models");
        d.mkdirs();
        return d;
    }

    static boolean have(Context c, String model) {
        if (model.equals(FACES)) return new File(dir(c), "face_detector.tflite").exists() && new File(dir(c), "face_landmarks_detector.tflite").exists();
        return new File(dir(c), model).exists();
    }

    /** Downloads a model (about 6 MB for the subject, 4 MB for faces). Blocks; null when done. */
    static String fetch(Context c, String model) { return fetch(c, model, false); }

    /** Models that come from Qualcomm AI Hub, as a zip. */
    static boolean fromHub(String model) {
        return model.equals(DEPTH) || model.equals(ERASE) || model.equals(SR_FAST) || model.equals(SR_BEST);
    }

    private static String hubId(String model) { return model.replace(".tflite", ""); }

    static String url(String model) {
        if (fromHub(model)) return HUB + hubId(model) + "/releases/" + HUB_RELEASE + "/" + hubId(model) + "-tflite-float.zip";
        if (model.equals(PARTS)) return BASE + "image_segmenter/selfie_multiclass_256x256/float32/latest/selfie_multiclass_256x256.tflite";
        return model.equals(SUBJECT) ? BASE + "interactive_segmenter/magic_touch/float32/latest/magic_touch.tflite"
                : model.equals(SKY) ? SKY_URL
                : BASE + "face_landmarker/face_landmarker/float16/latest/face_landmarker.task";
    }

    /** The files a model is kept as. */
    static File[] files(Context c, String model) {
        if (model.equals(FACES)) return new File[] { new File(dir(c), "face_detector.tflite"), new File(dir(c), "face_landmarks_detector.tflite") };
        return new File[] { new File(dir(c), model) };
    }

    /** Bytes on the phone, 0 if not downloaded. */
    static long size(Context c, String model) {
        long n = 0;
        for (File f : files(c, model)) n += f.length();
        return n;
    }

    /** Removes a model from the phone; it downloads again when a feature needs it. */
    static synchronized void delete(Context c, String model) {
        release();
        for (File f : files(c, model)) f.delete();
        c.getSharedPreferences("alphalink", 0).edit().remove("model:" + model).apply();
    }

    /** release() off the main thread: it waits for a model that's still working. */
    static void releaseLater() {
        new Thread(new Runnable() { public void run() { release(); } }, "ai-release").start();
    }

    /** Lets go of the loaded models (they reload on next use). */
    static synchronized void release() {
        for (Interpreter i : new Interpreter[] { subject, detector, landmarks, skyNet, partsNet }) if (i != null) try { i.close(); } catch (Throwable ignored) {}
        subject = detector = landmarks = skyNet = partsNet = null;
    }

    /** What the download server says the model is now (size and date), or null if it can't be asked. */
    static String remoteVersion(Context c, String model) {
        try {
            HttpURLConnection h = Updates.open(c, url(model));
            h.setRequestMethod("HEAD");
            int code = h.getResponseCode();
            String v = code == 200 ? h.getHeaderField("Content-Length") + "/" + h.getHeaderField("Last-Modified") : null;
            h.disconnect();
            return v;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The version downloaded, as remoteVersion said then, or null if unknown. */
    static String localVersion(Context c, String model) {
        return c.getSharedPreferences("alphalink", 0).getString("model:" + model, null);
    }

    /** Downloads a model; again even if it's there when force (an update). Blocks; null when done. */
    static String fetch(Context c, String model, boolean force) { return fetch(c, model, force, null); }

    /** How a download is going, in bytes (total 0 when the server doesn't say). */
    interface Bytes { void at(long done, long total); }

    static String fetch(Context c, String model, boolean force, Bytes progress) {
        if (!force && have(c, model)) return null;
        String url = url(model);
        File part = new File(dir(c), model + ".part");
        try {
            if (Updates.internet(c) == null)
                return "No internet right now (the camera's Wi-Fi has none). Turn on mobile data or join a Wi-Fi with internet, then check again";
            HttpURLConnection h = Updates.open(c, url); // through mobile data or an internet Wi-Fi, not the camera's
            h.setConnectTimeout(15000);
            h.setReadTimeout(30000);
            if (h.getResponseCode() != 200) throw new java.io.IOException("server said " + h.getResponseCode());
            String version = h.getHeaderField("Content-Length") + "/" + h.getHeaderField("Last-Modified");
            InputStream in = h.getInputStream();
            FileOutputStream o = new FileOutputStream(part);
            long total = h.getContentLength(), done = 0, told = 0;
            try {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) {
                    o.write(b, 0, n);
                    done += n;
                    if (progress != null && done - told > 1 << 20) { told = done; progress.at(done, Math.max(0, total)); }
                }
            } finally {
                o.close();
                in.close();
            }
            synchronized (Ai.class) { release(); } // an update replaces files a loaded model may use
            if (model.equals(FACES)) { // a .task is a zip of the models it uses
                unzip(part, dir(c), "face_detector.tflite", "face_landmarks_detector.tflite");
                part.delete();
            } else if (fromHub(model)) { // the model is one file in the zip, in a folder
                java.util.Map<String, File> m = new java.util.HashMap<String, File>();
                m.put(hubId(model) + "-tflite-float/" + model, new File(dir(c), model));
                unzip(part, m);
                part.delete();
            } else {
                part.renameTo(new File(dir(c), model));
            }
            if (!have(c, model)) return "The download was incomplete";
            c.getSharedPreferences("alphalink", 0).edit().putString("model:" + model, version).apply();
            return null;
        } catch (Throwable t) {
            part.delete();
            android.util.Log.w("AlphaLink", "model download " + model, t);
            return "Couldn't download it (" + t.getClass().getSimpleName() + "). Check the internet connection, then try again";
        }
    }

    /**
     * Takes the named files out of a zip, through its central directory. MediaPipe's .task files
     * have bytes before the first entry, which the stream reader (and Android's ZipFile) refuse.
     */
    static void unzip(File zip, File into, String... names) throws java.io.IOException {
        java.util.Map<String, File> want = new java.util.HashMap<String, File>();
        for (String n : names) want.put(n, new File(into, n));
        unzip(zip, want);
    }

    /** Takes the named entries out of a zip, each to its file. */
    static void unzip(File zip, java.util.Map<String, File> want) throws java.io.IOException {
        final java.io.RandomAccessFile f = new java.io.RandomAccessFile(zip, "r");
        try {
            long len = f.length();
            int tail = (int) Math.min(len, 65557);
            byte[] t = new byte[tail];
            f.seek(len - tail);
            f.readFully(t);
            int eocd = -1;
            for (int i = tail - 22; i >= 0; i--)
                if (t[i] == 'P' && t[i + 1] == 'K' && t[i + 2] == 5 && t[i + 3] == 6) { eocd = i; break; }
            if (eocd < 0) throw new java.io.IOException("not a zip");
            java.nio.ByteBuffer e = java.nio.ByteBuffer.wrap(t, eocd, 22).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            int count = e.getShort(eocd + 10) & 0xFFFF;
            long cdSize = e.getInt(eocd + 12) & 0xFFFFFFFFL;
            long cdStart = (len - tail + eocd) - cdSize; // where the directory really is
            byte[] cd = new byte[(int) cdSize];
            f.seek(cdStart);
            f.readFully(cd);
            java.nio.ByteBuffer d = java.nio.ByteBuffer.wrap(cd).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            int p = 0;
            for (int k = 0; k < count && p + 46 <= cd.length; k++) {
                if (d.getInt(p) != 0x02014b50) break;
                int method = d.getShort(p + 10) & 0xFFFF;
                final long csize = d.getInt(p + 20) & 0xFFFFFFFFL;
                int nl = d.getShort(p + 28) & 0xFFFF, el = d.getShort(p + 30) & 0xFFFF, cl = d.getShort(p + 32) & 0xFFFF;
                long off = d.getInt(p + 42) & 0xFFFFFFFFL;
                String name = new String(cd, p + 46, nl, "UTF-8");
                p += 46 + nl + el + cl;
                File dest = want.get(name);
                if (dest == null) continue;
                byte[] lh = new byte[30];
                f.seek(off);
                f.readFully(lh);
                java.nio.ByteBuffer l = java.nio.ByteBuffer.wrap(lh).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                if (l.getInt(0) != 0x04034b50) throw new java.io.IOException("bad entry " + name);
                long data = off + 30 + (l.getShort(26) & 0xFFFF) + (l.getShort(28) & 0xFFFF);
                File tmp = new File(dest.getPath() + ".tmp");
                FileOutputStream out = new FileOutputStream(tmp);
                try {
                    f.seek(data);
                    InputStream in = new java.io.InputStream() { // exactly csize bytes from the archive
                        long left = csize;
                        public int read() throws java.io.IOException { byte[] one = new byte[1]; return read(one, 0, 1) < 0 ? -1 : one[0] & 255; }
                        public int read(byte[] b, int o, int n) throws java.io.IOException {
                            if (left <= 0) return -1;
                            int r = f.read(b, o, (int) Math.min(n, left));
                            if (r > 0) left -= r;
                            return r;
                        }
                    };
                    if (method == 8) in = new java.util.zip.InflaterInputStream(in, new java.util.zip.Inflater(true), 65536);
                    else if (method != 0) throw new java.io.IOException("unsupported packing in " + name);
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                } finally {
                    out.close();
                }
                if (!tmp.renameTo(dest)) throw new java.io.IOException("couldn't keep " + name);
            }
        } finally {
            f.close();
        }
    }

    private static Interpreter subject, detector, landmarks, skyNet, partsNet;

    private static Interpreter open(Context c, String file) {
        return new Interpreter(new File(dir(c), file), cpu());
    }

    // ---------------------------------------------------------------- gentle on the phone

    /**
     * Two threads, at background priority: the models never take the whole phone, so scrolling,
     * the camera and other apps stay smooth while they work. The model's own worker threads are
     * made by the thread that opens it and keep its priority.
     */
    static int threads() { return saving() ? 1 : Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() - 1)); }

    /** Battery saver on and the phone not charging: the models work on one thread, never the graphics chip. */
    static boolean saving() {
        if (Hub.store == null || !Hub.store.opt("batterySaver") || Library.ctx == null) return false;
        try {
            android.content.Intent b = Library.ctx.registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
            return b == null || b.getIntExtra("plugged", 0) == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Lowers this thread for a model's work; give the result to restore() after. */
    static int lower() {
        int t = android.os.Process.myTid(), was = 0;
        try {
            was = android.os.Process.getThreadPriority(t);
            if (was < android.os.Process.THREAD_PRIORITY_BACKGROUND) android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        } catch (Throwable ignored) {}
        return was;
    }

    static void restore(int was) {
        try { android.os.Process.setThreadPriority(was); } catch (Throwable ignored) {}
    }

    /**
     * Whether a model may use the graphics chip: when Settings asks for it, or for Real-ESRGAN
     * (far too slow on the CPU), and never once it went wrong on this phone.
     */
    static boolean gpuAllowed(Context c, String model) {
        if (c.getSharedPreferences("alphalink", 0).getBoolean("gpuBad:" + model, false)) return false;
        if (model.equals(SR_BEST)) return true; // in the background it waits for the charger with Battery saver anyway
        return !saving() && Hub.store != null && Hub.store.opt("aiGpu");
    }

    /**
     * A model's first run on the graphics chip is written down before it starts and crossed out
     * after. If AlphaLink (or the phone) went down in between, the note is still there next time
     * and that model stays on the CPU from then on.
     */
    private static void trying(Context c, String model) {
        c.getSharedPreferences("alphalink", 0).edit().putBoolean("aiTrying:" + model, true).commit();
    }

    private static void tried(Context c, String model) {
        c.getSharedPreferences("alphalink", 0).edit().remove("aiTrying:" + model).commit();
    }

    private static boolean checkedCrash;

    /**
     * Once when AlphaLink starts (not when a screen is made again): a model that was running on
     * the graphics chip when it last stopped stays off it.
     */
    static synchronized void afterCrash(Context c) {
        if (checkedCrash) return;
        checkedCrash = true;
        android.content.SharedPreferences sp = c.getSharedPreferences("alphalink", 0);
        android.content.SharedPreferences.Editor e = sp.edit();
        boolean any = false;
        for (String k : sp.getAll().keySet())
            if (k.startsWith("aiTrying:")) { e.remove(k).putBoolean("gpuBad:" + k.substring(9), true); any = true; }
        if (any) e.commit();
    }

    /** Runs a model, noting a first run on the graphics chip (see trying()). */
    static void run(Context c, Net net, Object in, Object out) {
        boolean first = net.onGpu() && !net.ran;
        if (first) trying(c, net.model);
        try { net.i.run(in, out); } finally { if (first) { net.ran = true; tried(c, net.model); } }
    }

    /**
     * Taken for each run of a big model (depth, erase, a tile of larger): the editor's work and
     * making copies larger in the background take turns instead of running side by side.
     */
    static final Object TURN = new Object();

    // ---------------------------------------------------------------- subject

    /**
     * The thing under (x, y) (0..1 over the picture): a 512 x 512 map of how sure it is, 0..1.
     * The picture is squeezed to a square, as the model was trained.
     */
    static float[] subject(Context c, Bitmap pic, float x, float y) {
        int pr = lower();
        try { return subject0(c, pic, x, y); } finally { restore(pr); }
    }

    private static synchronized float[] subject0(Context c, Bitmap pic, float x, float y) {
        if (subject == null) subject = open(c, SUBJECT);
        int n = 512;
        Bitmap s = Bitmap.createScaledBitmap(pic, n, n, true);
        int[] px = new int[n * n];
        s.getPixels(px, 0, n, 0, 0, n, n);
        if (s != pic) s.recycle();
        FloatBuffer in = ByteBuffer.allocateDirect(n * n * 4 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        float cx = x * n, cy = y * n;
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            float dx = (i % n) - cx, dy = (i / n) - cy;
            in.put(((p >> 16) & 255) / 255f).put(((p >> 8) & 255) / 255f).put((p & 255) / 255f).put(dx * dx + dy * dy <= 36 ? 1f : 0f);
        }
        in.rewind();
        float[][][][] out = new float[1][n][n][1];
        subject.run(in, out);
        float[] m = new float[n * n];
        for (int yy = 0; yy < n; yy++) for (int xx = 0; xx < n; xx++) m[yy * n + xx] = out[0][yy][xx][0];
        return m;
    }

    // ---------------------------------------------------------------- sky

    /**
     * Where the sky is: a 512 x 512 map over the picture (squeezed to a square, as the model was
     * trained), 1 for sky and clouds, else 0.
     */
    static synchronized float[] sky(Context c, Bitmap pic) { return sky(c, pic, 0); }

    /** The same, for a picture q quarter turns (clockwise) from upright: the model sees it upright. */
    static synchronized float[] sky(Context c, Bitmap pic, int q) {
        byte[] k = scene(c, pic, q);
        float[] m = new float[k.length];
        for (int i = 0; i < k.length; i++) m[i] = k[i] == 3 ? 1f : 0f;
        return m;
    }

    /** Pixels kept by the Select masks: which of the scene model's kinds make each one. */
    static final String[] KINDS = { "People", "Plants", "Water", "Buildings", "Mountains", "Road", "Ground" };
    static int[] classesOf(String kind) {
        // 1 wall, 2 building, 3 sky, 4 floor, 5 tree, 6 ceiling, 7 road, 8 bed, 9 window, 10 grass, 11 cabinet,
        // 12 sidewalk, 13 person, 14 earth, 15 door, 16 table, 17 mountain, 18 plant, 19 curtain, 20 chair,
        // 21 car, 22 water, 23 painting, 24 sofa, 25 shelf, 26 house, 27 sea, 28 mirror, 29 rug, 30 field, 31 armchair
        if (kind.equals("People")) return new int[] { 13 };
        if (kind.equals("Plants")) return new int[] { 5, 10, 18 };
        if (kind.equals("Water")) return new int[] { 22, 27 };
        if (kind.equals("Buildings")) return new int[] { 2, 26 };
        if (kind.equals("Mountains")) return new int[] { 17 };
        if (kind.equals("Road")) return new int[] { 7, 12 };
        if (kind.equals("Ground")) return new int[] { 4, 14, 29, 30 };
        if (kind.equals("Sky")) return new int[] { 3 };
        return new int[0];
    }

    /**
     * What each pixel is: a 512 x 512 map over the picture (squeezed to a square, as the model
     * was trained) of the scene model's kinds, 0 for none of them.
     */
    // ---------------------------------------------------------------- upright
    //
    // The models learned from upright pictures: a person lying on their side is mostly missed.
    // A photo kept sideways (its Exif or the rotation chosen in AlphaLink turns it) is turned
    // upright for them, and what they find turned back.

    /** The picture turned q quarter turns clockwise (q 0: the same bitmap). */
    static Bitmap upright(Bitmap pic, int q) {
        q = ((q % 4) + 4) % 4;
        return q == 0 ? pic : ThumbLoader.turn(pic, q * 90);
    }

    /** An n x n map over the upright picture, back over the picture as kept (q quarter turns from upright). */
    static float[] back(float[] m, int n, int q) {
        q = ((q % 4) + 4) % 4;
        for (int t = 0; t < (4 - q) % 4; t++) m = turnOnce(m, n);
        return m;
    }

    static byte[] back(byte[] m, int n, int q) {
        q = ((q % 4) + 4) % 4;
        for (int t = 0; t < (4 - q) % 4; t++) {
            byte[] o = new byte[n * n];
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) o[y * n + x] = m[(n - 1 - x) * n + y];
            m = o;
        }
        return m;
    }

    private static float[] turnOnce(float[] m, int n) { // a quarter turn clockwise
        float[] o = new float[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) o[y * n + x] = m[(n - 1 - x) * n + y];
        return o;
    }

    /** A point (0..1) of the picture as kept, where it is once turned q quarter turns clockwise. */
    static float[] turnPoint(float x, float y, int q) {
        q = ((q % 4) + 4) % 4;
        for (int t = 0; t < q; t++) { float nx = 1 - y; y = x; x = nx; }
        return new float[] { x, y };
    }

    /** A point in pixels of the upright picture, back in pixels of the picture as kept (w x h). */
    static float[] unturn(float x, float y, int w, int h, int q) {
        q = ((q % 4) + 4) % 4;
        int cw = q % 2 == 0 ? w : h, ch = q % 2 == 0 ? h : w;
        for (int t = 0; t < q; t++) { // undo one clockwise turn: the earlier picture was ch wide, cw high
            float px = y, py = cw - x;
            x = px; y = py;
            int k = cw; cw = ch; ch = k;
        }
        return new float[] { x, y };
    }

    static byte[] scene(Context c, Bitmap pic, int q) {
        Bitmap u = upright(pic, q);
        try { return back(scene(c, u), 512, q); } finally { if (u != pic) u.recycle(); }
    }

    static float[] subject(Context c, Bitmap pic, float x, float y, int q) {
        Bitmap u = upright(pic, q);
        try {
            float[] t = turnPoint(x, y, q);
            return back(subject(c, u, t[0], t[1]), 512, q);
        } finally { if (u != pic) u.recycle(); }
    }

    static float[][] parts(Context c, Bitmap pic256, int q) {
        Bitmap u = upright(pic256, q);
        try {
            float[][] p = parts(c, u);
            for (int k = 0; k < p.length; k++) p[k] = back(p[k], 256, q);
            return p;
        } finally { if (u != pic256) u.recycle(); }
    }

    static float[] depth(Context c, Bitmap pic, int q) {
        Bitmap u = upright(pic, q);
        try { return back(depth(c, u), 518, q); } finally { if (u != pic) u.recycle(); }
    }

    /** Faces in a picture q quarter turns from upright, found upright, in the picture's own pixels. */
    static List<Face> faces(Context c, Bitmap pic, int q) {
        Bitmap u = upright(pic, q);
        try {
            List<Face> fs = faces(c, u);
            if (u == pic) return fs;
            int w = pic.getWidth(), h = pic.getHeight();
            for (Face f : fs) {
                float[] p = unturn(f.cx, f.cy, w, h, q);
                f.cx = p[0]; f.cy = p[1];
                for (float[] e : new float[][] { f.eyeL, f.eyeR }) {
                    if (e == null) continue;
                    for (int i = 0; i + 1 < e.length; i += 2) { float[] r = unturn(e[i], e[i + 1], w, h, q); e[i] = r[0]; e[i + 1] = r[1]; }
                }
            }
            return fs;
        } finally { if (u != pic) u.recycle(); }
    }

    static byte[] scene(Context c, Bitmap pic) {
        int pr = lower();
        try { return scene0(c, pic); } finally { restore(pr); }
    }

    private static synchronized byte[] scene0(Context c, Bitmap pic) {
        if (skyNet == null) skyNet = open(c, SKY);
        int n = 512;
        Bitmap s = Bitmap.createScaledBitmap(pic, n, n, true);
        int[] px = new int[n * n];
        s.getPixels(px, 0, n, 0, 0, n, n);
        if (s != pic) s.recycle();
        ByteBuffer in = ByteBuffer.allocateDirect(n * n * 3).order(ByteOrder.nativeOrder());
        // int8 input: (value / 127.5 - 1) / scale + zero point, scale 1/127.5 and zero point -1
        byte[] q = new byte[256];
        for (int v = 0; v < 256; v++) q[v] = (byte) Math.max(-128, Math.min(127, (int) Math.rint((v / 127.5 - 1) / 0.007843137718737125) - 1));
        for (int p : px) {
            in.put(q[(p >> 16) & 255]);
            in.put(q[(p >> 8) & 255]);
            in.put(q[p & 255]);
        }
        in.rewind();
        float[][][] out = new float[1][n][n];
        skyNet.run(in, out);
        byte[] m = new byte[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) m[y * n + x] = (byte) Math.max(0, Math.min(31, Math.round(out[0][y][x])));
        return m;
    }

    // ---------------------------------------------------------------- hair, skin, face, clothes

    /**
     * The parts of the people in a 256 x 256 picture: for background, hair, body skin, face skin,
     * clothes and other things they wear, how likely each pixel is it (0..1, summing to 1).
     */
    static float[][] parts(Context c, Bitmap pic256) {
        int pr = lower();
        try { return parts0(c, pic256); } finally { restore(pr); }
    }

    private static synchronized float[][] parts0(Context c, Bitmap pic256) {
        if (partsNet == null) partsNet = open(c, PARTS);
        int n = 256;
        FloatBuffer in = rgb(pic256, 0f, 1f);
        float[][][][] out = new float[1][n][n][6];
        partsNet.run(in, out);
        float[][] p = new float[6][n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float[] v = out[0][y][x];
                float mx = v[0];
                for (int k = 1; k < 6; k++) mx = Math.max(mx, v[k]);
                float sum = 0;
                for (int k = 0; k < 6; k++) sum += (float) Math.exp(v[k] - mx);
                for (int k = 0; k < 6; k++) p[k][y * n + x] = (float) Math.exp(v[k] - mx) / sum;
            }
        return p;
    }

    // ---------------------------------------------------------------- the big models: GPU when it can

    /** A model opened for one job, on the GPU when the phone's can run it. Close it after. */
    static final class Net implements java.io.Closeable {
        final Interpreter i;
        final Object gpu; // the GPU delegate, or null on the CPU
        final String model;
        boolean ran;
        Net(Interpreter i, Object gpu, String model) { this.i = i; this.gpu = gpu; this.model = model; }
        public void close() {
            try { i.close(); } catch (Throwable ignored) {}
            if (gpu != null) try { ((org.tensorflow.lite.gpu.GpuDelegate) gpu).close(); } catch (Throwable ignored) {}
        }
        boolean onGpu() { return gpu != null; }
    }

    private static Interpreter.Options cpu() {
        Interpreter.Options o = new Interpreter.Options();
        o.setNumThreads(threads());
        return o;
    }

    /** Opens a downloaded model for a job: GPU first, unless it failed on this phone before; else CPU. */
    static Net openNet(Context c, String model, boolean gpuFirst) {
        File f = new File(dir(c), model);
        android.content.SharedPreferences sp = c.getSharedPreferences("alphalink", 0);
        if (gpuFirst && gpuAllowed(c, model)) {
            org.tensorflow.lite.gpu.CompatibilityList cl = null;
            org.tensorflow.lite.gpu.GpuDelegate g = null;
            try {
                cl = new org.tensorflow.lite.gpu.CompatibilityList();
                if (cl.isDelegateSupportedOnThisDevice()) {
                    org.tensorflow.lite.gpu.GpuDelegate.Options go = cl.getBestOptionsForThisDevice();
                    go.setPrecisionLossAllowed(true);
                    go.setInferencePreference(org.tensorflow.lite.gpu.GpuDelegateFactory.Options.INFERENCE_PREFERENCE_SUSTAINED_SPEED);
                    File cache = new File(c.getCacheDir(), "gpu");
                    cache.mkdirs();
                    go.setSerializationParams(cache.getPath(), model.replace('.', '_') + "_" + f.length());
                    trying(c, model); // making the delegate can bring a phone's graphics down too
                    try {
                        g = new org.tensorflow.lite.gpu.GpuDelegate(go);
                        Interpreter.Options o = new Interpreter.Options();
                        o.addDelegate(g);
                        return new Net(new Interpreter(f, o), g, model);
                    } finally { tried(c, model); }
                }
            } catch (Throwable t) {
                android.util.Log.w("AlphaLink", "GPU for " + model, t);
                if (g != null) try { g.close(); } catch (Throwable ignored) {}
                sp.edit().putBoolean("gpuBad:" + model, true).apply();
            } finally {
                if (cl != null) try { cl.close(); } catch (Throwable ignored) {}
            }
        }
        return new Net(new Interpreter(f, cpu()), null, model);
    }

    /** The GPU gave nonsense for this model: CPU from now on. */
    static void gpuFailed(Context c, String model) {
        c.getSharedPreferences("alphalink", 0).edit().putBoolean("gpuBad:" + model, true).apply();
    }

    private static boolean sane(float[] v) {
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float f : v) { if (f != f || Float.isInfinite(f)) return false; lo = Math.min(lo, f); hi = Math.max(hi, f); }
        return hi - lo > 1e-6f;
    }

    // ---------------------------------------------------------------- depth

    /**
     * How near each part of the picture is: a 518 x 518 map over it (squeezed), 1 nearest and 0
     * farthest, spread by percentiles so most photos use the whole range. Depth Anything V2 gives
     * disparity (1 / distance, up to scale), which is what a lens's blur follows too.
     */
    static float[] depth(Context c, Bitmap pic) {
        int pr = lower();
        try { return depth0(c, pic); } finally { restore(pr); }
    }

    private static float[] depth0(Context c, Bitmap pic) {
        int n = 518;
        Bitmap s = Bitmap.createScaledBitmap(pic, n, n, true);
        FloatBuffer in = rgb(s, 0f, 1f);
        if (s != pic) s.recycle();
        float[] d = null;
        for (int attempt = 0; attempt < 2 && d == null; attempt++) {
            Net net = openNet(c, DEPTH, attempt == 0);
            try {
                float[][][][] out = new float[1][n][n][1];
                in.rewind();
                synchronized (TURN) { run(c, net, in, out); }
                float[] v = new float[n * n];
                for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) v[y * n + x] = out[0][y][x][0];
                if (sane(v)) d = v;
                else if (net.onGpu()) gpuFailed(c, DEPTH);
                else break;
            } finally {
                net.close();
            }
        }
        if (d == null) throw new RuntimeException("the depth model gave nothing usable");
        float[] sorted = d.clone();
        java.util.Arrays.sort(sorted);
        float lo = sorted[(int) (sorted.length * 0.01f)], hi = sorted[(int) (sorted.length * 0.995f)];
        float k = 1f / Math.max(1e-6f, hi - lo);
        for (int i = 0; i < d.length; i++) d[i] = Math.max(0, Math.min(1, (d[i] - lo) * k));
        return d;
    }

    // ---------------------------------------------------------------- erase

    /**
     * Fills in where the mask is set (512 x 512, 1 to fill) from what's around it. The picture is
     * 512 x 512; returns the filled one as ARGB pixels.
     */
    static int[] erase(Context c, int[] px, float[] mask) {
        int pr = lower();
        try { return erase0(c, px, mask); } finally { restore(pr); }
    }

    private static int[] erase0(Context c, int[] px, float[] mask) {
        int n = 512;
        FloatBuffer img = ByteBuffer.allocateDirect(n * n * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        FloatBuffer m = ByteBuffer.allocateDirect(n * n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int i = 0; i < n * n; i++) {
            int p = px[i];
            boolean fill = mask[i] > 0.5f;
            // what's under the mask isn't shown to the model, as it was trained
            img.put(fill ? 0 : ((p >> 16) & 255) / 255f).put(fill ? 0 : ((p >> 8) & 255) / 255f).put(fill ? 0 : (p & 255) / 255f);
            m.put(fill ? 1f : 0f);
        }
        int[] res = null;
        for (int attempt = 0; attempt < 2 && res == null; attempt++) {
            Net net = openNet(c, ERASE, attempt == 0);
            try {
                img.rewind();
                m.rewind();
                float[][][][] out = new float[1][n][n][3];
                java.util.Map<Integer, Object> outs = new java.util.HashMap<Integer, Object>();
                outs.put(0, out);
                boolean first = net.onGpu();
                if (first) trying(c, ERASE);
                try { synchronized (TURN) { net.i.runForMultipleInputsOutputs(new Object[] { img, m }, outs); } } finally { if (first) tried(c, ERASE); }
                float[] probe = new float[n * 3];
                for (int x = 0; x < n; x++) for (int k = 0; k < 3; k++) probe[x * 3 + k] = out[0][n / 2][x][k];
                if (!sane(probe)) { if (net.onGpu()) { gpuFailed(c, ERASE); continue; } throw new RuntimeException("the erase model gave nothing usable"); }
                res = new int[n * n];
                for (int y = 0; y < n; y++)
                    for (int x = 0; x < n; x++) {
                        float[] v = out[0][y][x];
                        res[y * n + x] = 0xFF000000 | c255(v[0]) << 16 | c255(v[1]) << 8 | c255(v[2]);
                    }
            } finally {
                net.close();
            }
        }
        return res;
    }

    private static int c255(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }

    // ---------------------------------------------------------------- larger

    interface Steps { boolean at(int done, int total); } // false stops

    /**
     * The picture made larger by an AI model, in tiles: scale times its size (up to 4). The models
     * make tiles four times larger; for less, each is made smaller again, which keeps the detail.
     * Returns null when stopped.
     */
    static Bitmap upscale(Context c, final Bitmap pic, String model, float scale, Steps steps) {
        return upscale(c, new Rows() {
            public int width() { return pic.getWidth(); }
            public int height() { return pic.getHeight(); }
            public void read(int[] px, int y, int h) { pic.getPixels(px, 0, pic.getWidth(), 0, y, pic.getWidth(), h); }
        }, model, scale, steps);
    }

    /**
     * The same from a JPG on the phone, read a band of rows at a time: only the larger picture is
     * held whole, not the one it's made from as well.
     */
    static Bitmap upscale(Context c, File jpeg, String model, float scale, Steps steps) throws java.io.IOException {
        @SuppressWarnings("deprecation")
        final android.graphics.BitmapRegionDecoder dec = android.graphics.BitmapRegionDecoder.newInstance(jpeg.getPath(), false);
        try {
            final android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return upscale(c, new Rows() {
                public int width() { return dec.getWidth(); }
                public int height() { return dec.getHeight(); }
                public void read(int[] px, int y, int h) {
                    Bitmap b = dec.decodeRegion(new android.graphics.Rect(0, y, dec.getWidth(), y + h), o);
                    b.getPixels(px, 0, dec.getWidth(), 0, 0, dec.getWidth(), h);
                    b.recycle();
                }
            }, model, scale, steps);
        } finally {
            dec.recycle();
        }
    }

    /** A picture read in bands of whole rows. */
    interface Rows {
        int width();
        int height();
        void read(int[] px, int y, int h); // rows y .. y+h-1 into px, width() apart
    }

    static Bitmap upscale(Context c, Rows pic, String model, float scale, Steps steps) {
        int pr = lower();
        try { return upscale0(c, pic, model, scale, steps); } finally { restore(pr); }
    }

    private static Bitmap upscale0(Context c, Rows pic, String model, float scale, Steps steps) {
        int T = 128, O = 12; // tile in, overlap on each side
        int w = pic.width(), h = pic.height();
        int ow = Math.round(w * scale), oh = Math.round(h * scale);
        Bitmap out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
        int step = T - 2 * O;
        int nx = Math.max(1, (int) Math.ceil((w - 2 * O) / (double) step)), ny = Math.max(1, (int) Math.ceil((h - 2 * O) / (double) step));
        int total = nx * ny, done = 0;
        int B = T * 4, bs = Math.round(T * scale);
        FloatBuffer in = ByteBuffer.allocateDirect(T * T * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        ByteBuffer resB = ByteBuffer.allocateDirect(B * B * 3 * 4).order(ByteOrder.nativeOrder());
        FloatBuffer res = resB.asFloatBuffer();
        int[] band = new int[w * Math.min(T, h)];
        int[] big = new int[B * B];
        int[] row = new int[bs * bs];
        // one tile's pictures, made once: the model's, and (for less than four times) made smaller
        Bitmap b4 = Bitmap.createBitmap(B, B, Bitmap.Config.ARGB_8888);
        Bitmap bt = bs == B ? b4 : Bitmap.createBitmap(bs, bs, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas btc = bs == B ? null : new android.graphics.Canvas(bt);
        android.graphics.Paint smooth = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        android.graphics.Rect all = new android.graphics.Rect(0, 0, bs, bs);
        Net net = openNet(c, model, true);
        boolean checked = false;
        try {
            for (int ty = 0; ty < ny; ty++) {
                // the band of rows these tiles come from (clamped inside the picture; small ones repeat their edge)
                int y0 = Math.min(Math.max(0, h - T), ty * step), th = Math.min(T, h - y0);
                pic.read(band, y0, th);
                for (int tx = 0; tx < nx; tx++) {
                    int x0 = Math.min(Math.max(0, w - T), tx * step);
                    int tw = Math.min(T, w - x0);
                    in.rewind();
                    for (int y = 0; y < T; y++) {
                        int r = Math.min(y, th - 1) * w + x0;
                        for (int x = 0; x < T; x++) {
                            int p = band[r + Math.min(x, tw - 1)];
                            in.put(((p >> 16) & 255) / 255f).put(((p >> 8) & 255) / 255f).put((p & 255) / 255f);
                        }
                    }
                    in.rewind();
                    resB.rewind();
                    long t0 = System.nanoTime();
                    synchronized (TURN) { run(c, net, in, resB); }
                    long took = (System.nanoTime() - t0) / 1000000;
                    if (!checked) {
                        float[] probe = new float[B * 3];
                        res.position(B * 3 * (B / 2));
                        res.get(probe);
                        checked = true;
                        if (!sane(probe) && net.onGpu()) { // try once more on the CPU
                            gpuFailed(c, model);
                            net.close();
                            net = openNet(c, model, false);
                            in.rewind();
                            resB.rewind();
                            net.i.run(in, resB);
                        }
                    }
                    res.rewind();
                    for (int k = 0; k < B * B; k++) {
                        float rr = res.get(), gg = res.get(), bb = res.get();
                        big[k] = 0xFF000000 | c255(rr) << 16 | c255(gg) << 8 | c255(bb);
                    }
                    b4.setPixels(big, 0, B, 0, 0, B, B);
                    if (btc != null) {
                        bt.eraseColor(0);
                        btc.drawBitmap(b4, null, all, smooth);
                    }
                    // keep the middle of the tile; the edges of the photo keep the tile's edge
                    int kx0 = tx == 0 ? 0 : O, ky0 = ty == 0 ? 0 : O;
                    int kx1 = Math.min(tw, tx == nx - 1 ? tw : T - O), ky1 = Math.min(th, ty == ny - 1 ? th : T - O);
                    int dx0 = Math.round((x0 + kx0) * scale), dy0 = Math.round((y0 + ky0) * scale);
                    int dx1 = Math.min(ow, Math.round((x0 + kx1) * scale)), dy1 = Math.min(oh, Math.round((y0 + ky1) * scale));
                    int sx0 = Math.round(kx0 * scale), sy0 = Math.round(ky0 * scale);
                    int cw = Math.min(dx1 - dx0, bs - sx0), chh = Math.min(dy1 - dy0, bs - sy0);
                    if (cw > 0 && chh > 0) {
                        bt.getPixels(row, 0, cw, sx0, sy0, cw, chh);
                        out.setPixels(row, 0, cw, dx0, dy0, cw, chh);
                    }
                    done++;
                    if (steps != null && !steps.at(done, total)) { out.recycle(); return null; }
                    // the graphics chip also draws the screen: rest as long as the tile took, so
                    // everything else stays smooth; the CPU threads are already at background priority
                    if (net.onGpu()) try { Thread.sleep(Math.max(8, Math.min(400, took))); } catch (InterruptedException e) { out.recycle(); return null; }
                }
            }
        } finally {
            net.close();
            if (bt != b4) bt.recycle();
            b4.recycle();
        }
        return out;
    }

    // ---------------------------------------------------------------- faces

    static final class Face {
        float cx, cy, size;   // pixels of the picture given
        float score;
        float left, right;    // how open each eye is: about 0.25 open, under 0.12 closed
        float[] eyeL, eyeR;   // each eye's outline as x, y pairs in the picture's pixels
        boolean eyesClosed() { return left < 0.12f && right < 0.12f; }
    }

    private static float[][] anchors;

    private static float[][] anchors() {
        if (anchors != null) return anchors;
        float[][] a = new float[896][2];
        int k = 0;
        int[][] layers = { { 16, 2 }, { 8, 6 } };
        for (int[] l : layers)
            for (int y = 0; y < l[0]; y++)
                for (int x = 0; x < l[0]; x++)
                    for (int r = 0; r < l[1]; r++) { a[k][0] = (x + 0.5f) / l[0]; a[k][1] = (y + 0.5f) / l[0]; k++; }
        return anchors = a;
    }

    /** Faces in a picture (a 1000-odd px copy is plenty), each with how open its eyes are. */
    static List<Face> faces(Context c, Bitmap pic) {
        int pr = lower();
        try { return faces0(c, pic); } finally { restore(pr); }
    }

    private static synchronized List<Face> faces0(Context c, Bitmap pic) {
        if (detector == null) detector = open(c, "face_detector.tflite");
        if (landmarks == null) landmarks = open(c, "face_landmarks_detector.tflite");
        int w = pic.getWidth(), h = pic.getHeight(), side = Math.max(w, h);
        // letterboxed to a square, as the detector expects
        Bitmap sq = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(sq);
        cv.drawColor(Color.BLACK);
        float k = 128f / side;
        int ox = Math.round((side - w) / 2f * k), oy = Math.round((side - h) / 2f * k);
        cv.drawBitmap(pic, null, new Rect(ox, oy, ox + Math.round(w * k), oy + Math.round(h * k)), new Paint(Paint.FILTER_BITMAP_FLAG));
        FloatBuffer in = rgb(sq, -1f, 1f);
        sq.recycle();
        float[][][] reg = new float[1][896][16];
        float[][][] cls = new float[1][896][1];
        java.util.Map<Integer, Object> outs = new java.util.HashMap<Integer, Object>();
        outs.put(0, reg);
        outs.put(1, cls);
        detector.runForMultipleInputsOutputs(new Object[] { in }, outs);

        float[][] an = anchors();
        List<Face> found = new ArrayList<Face>();
        for (int i = 0; i < 896; i++) {
            float sc = (float) (1 / (1 + Math.exp(-cls[0][i][0])));
            if (sc < 0.6f) continue;
            Face f = new Face();
            f.score = sc;
            f.cx = (reg[0][i][0] / 128f + an[i][0]) * side - (side - w) / 2f;
            f.cy = (reg[0][i][1] / 128f + an[i][1]) * side - (side - h) / 2f;
            f.size = reg[0][i][2] / 128f * side;
            boolean dup = false;
            for (Face g : found)
                if (Math.hypot(g.cx - f.cx, g.cy - f.cy) < Math.max(g.size, f.size) * 0.5f) {
                    dup = true;
                    if (f.score > g.score) { g.cx = f.cx; g.cy = f.cy; g.size = f.size; g.score = f.score; }
                }
            if (!dup) found.add(f);
        }
        java.util.Collections.sort(found, new java.util.Comparator<Face>() {
            public int compare(Face a1, Face b1) { return Float.compare(b1.size, a1.size); }
        });
        while (found.size() > 6) found.remove(found.size() - 1);

        for (Face f : found) {
            float s = f.size * 1.5f;
            Bitmap crop = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
            Canvas cc = new Canvas(crop);
            cc.drawColor(Color.BLACK);
            float kk = 256f / s;
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.postTranslate(-(f.cx - s / 2), -(f.cy - s / 2));
            m.postScale(kk, kk);
            cc.drawBitmap(pic, m, new Paint(Paint.FILTER_BITMAP_FLAG));
            FloatBuffer fin = rgb(crop, 0f, 1f);
            crop.recycle();
            float[][][][] lm = new float[1][1][1][1434];
            float[][][][] pres = new float[1][1][1][1];
            float[][] o3 = new float[1][1];
            java.util.Map<Integer, Object> o = new java.util.HashMap<Integer, Object>();
            o.put(0, lm);
            o.put(1, pres);
            o.put(2, o3);
            landmarks.runForMultipleInputsOutputs(new Object[] { fin }, o);
            float[] L = lm[0][0][0];
            float x0 = f.cx - s / 2, y0 = f.cy - s / 2;
            f.eyeL = outline(L, LEFT_EYE, x0, y0, kk);
            f.eyeR = outline(L, RIGHT_EYE, x0, y0, kk);
            f.left = open(L, 159, 145, 33, 133);
            f.right = open(L, 386, 374, 362, 263);
            if (pres[0][0][0][0] < 0) { f.left = f.right = 1; f.score = 0; } // not a face after all
        }
        return found;
    }

    private static final int[] LEFT_EYE = { 33, 7, 163, 144, 145, 153, 154, 155, 133, 173, 157, 158, 159, 160, 161, 246 };
    private static final int[] RIGHT_EYE = { 362, 382, 381, 380, 374, 373, 390, 249, 263, 466, 388, 387, 386, 385, 384, 398 };

    /** Landmarks (crop pixels, 256 square) back to the picture's pixels. */
    private static float[] outline(float[] L, int[] idx, float x0, float y0, float k) {
        float[] o = new float[idx.length * 2];
        for (int i = 0; i < idx.length; i++) { o[i * 2] = x0 + L[idx[i] * 3] / k; o[i * 2 + 1] = y0 + L[idx[i] * 3 + 1] / k; }
        return o;
    }

    private static float open(float[] L, int top, int bottom, int a, int b) {
        float v = (float) Math.hypot(L[top * 3] - L[bottom * 3], L[top * 3 + 1] - L[bottom * 3 + 1]);
        float hz = (float) Math.hypot(L[a * 3] - L[b * 3], L[a * 3 + 1] - L[b * 3 + 1]);
        return hz < 1e-3f ? 1 : v / hz;
    }

    private static FloatBuffer rgb(Bitmap b, float lo, float hi) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        FloatBuffer f = ByteBuffer.allocateDirect(w * h * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        float k = (hi - lo) / 255f;
        for (int p : px) f.put(((p >> 16) & 255) * k + lo).put(((p >> 8) & 255) * k + lo).put((p & 255) * k + lo);
        f.rewind();
        return f;
    }

    // ---------------------------------------------------------------- sharpness

    /**
     * How sharp a picture is: the spread of its edges (variance of the Laplacian) on a copy with
     * the long side 640. Only meaningful against other frames of the same scene.
     */
    static float sharpness(Bitmap pic) {
        float k = 640f / Math.max(pic.getWidth(), pic.getHeight());
        int w = Math.max(3, Math.round(pic.getWidth() * k)), h = Math.max(3, Math.round(pic.getHeight() * k));
        Bitmap s = Bitmap.createScaledBitmap(pic, w, h, true);
        int[] px = new int[w * h];
        s.getPixels(px, 0, w, 0, 0, w, h);
        if (s != pic) s.recycle();
        float[] g = new float[w * h];
        for (int i = 0; i < px.length; i++) { int p = px[i]; g[i] = 0.299f * ((p >> 16) & 255) + 0.587f * ((p >> 8) & 255) + 0.114f * (p & 255); }
        double sum = 0, sq = 0;
        int n = 0;
        for (int y = 1; y < h - 1; y++)
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                float l = g[i - 1] + g[i + 1] + g[i - w] + g[i + w] - 4 * g[i];
                sum += l;
                sq += l * l;
                n++;
            }
        double mean = sum / n;
        return (float) (sq / n - mean * mean);
    }
}
