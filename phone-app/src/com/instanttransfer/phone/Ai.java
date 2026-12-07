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
 * - Sky: DeepLabV3+ (MobileNetEdgeTPUV2-XS) trained on ADE20K, from TensorFlow Models' EdgeTPU
 *   vision project (Apache 2.0), int8, as mirrored by NXP. Labels every pixel; class 3 is sky,
 *   clouds included.
 */
final class Ai {
    private Ai() {}

    private static final String BASE = "https://storage.googleapis.com/mediapipe-models/";
    static final String SUBJECT = "magic_touch.tflite";
    static final String FACES = "face_landmarker.task";
    static final String SKY = "sky_ade20k.tflite";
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

    static String url(String model) {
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

    /** Lets go of the loaded models (they reload on next use). */
    static synchronized void release() {
        for (Interpreter i : new Interpreter[] { subject, detector, landmarks, skyNet }) if (i != null) try { i.close(); } catch (Throwable ignored) {}
        subject = detector = landmarks = skyNet = null;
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
    static String fetch(Context c, String model, boolean force) {
        if (!force && have(c, model)) return null;
        String url = url(model);
        File part = new File(dir(c), model + ".part");
        try {
            if (Updates.internet(c) == null)
                return "No internet right now (the camera's Wi-Fi has none). Turn on mobile data or join a Wi-Fi with internet, then check again";
            HttpURLConnection h = Updates.open(c, url); // through mobile data or an internet Wi-Fi, not the camera's
            h.setConnectTimeout(15000);
            h.setReadTimeout(30000);
            String version = h.getHeaderField("Content-Length") + "/" + h.getHeaderField("Last-Modified");
            InputStream in = h.getInputStream();
            FileOutputStream o = new FileOutputStream(part);
            try {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) o.write(b, 0, n);
            } finally {
                o.close();
                in.close();
            }
            synchronized (Ai.class) { release(); } // an update replaces files a loaded model may use
            if (model.equals(FACES)) { // a .task is a zip of the models it uses
                unzip(part, dir(c), "face_detector.tflite", "face_landmarks_detector.tflite");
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
        java.util.Set<String> want = new java.util.HashSet<String>(java.util.Arrays.asList(names));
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
                if (!want.contains(name)) continue;
                byte[] lh = new byte[30];
                f.seek(off);
                f.readFully(lh);
                java.nio.ByteBuffer l = java.nio.ByteBuffer.wrap(lh).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                if (l.getInt(0) != 0x04034b50) throw new java.io.IOException("bad entry " + name);
                long data = off + 30 + (l.getShort(26) & 0xFFFF) + (l.getShort(28) & 0xFFFF);
                File tmp = new File(into, name + ".tmp");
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
                if (!tmp.renameTo(new File(into, name))) throw new java.io.IOException("couldn't keep " + name);
            }
        } finally {
            f.close();
        }
    }

    private static Interpreter subject, detector, landmarks, skyNet;

    private static Interpreter open(Context c, String file) {
        Interpreter.Options o = new Interpreter.Options();
        o.setNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));
        return new Interpreter(new File(dir(c), file), o);
    }

    // ---------------------------------------------------------------- subject

    /**
     * The thing under (x, y) (0..1 over the picture): a 512 x 512 map of how sure it is, 0..1.
     * The picture is squeezed to a square, as the model was trained.
     */
    static synchronized float[] subject(Context c, Bitmap pic, float x, float y) {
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
    static synchronized float[] sky(Context c, Bitmap pic) {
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
        float[] m = new float[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) m[y * n + x] = Math.round(out[0][y][x]) == 3 ? 1f : 0f;
        return m;
    }

    // ---------------------------------------------------------------- faces

    static final class Face {
        float cx, cy, size;   // pixels of the picture given
        float score;
        float left, right;    // how open each eye is: about 0.25 open, under 0.12 closed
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
    static synchronized List<Face> faces(Context c, Bitmap pic) {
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
            f.left = open(L, 159, 145, 33, 133);
            f.right = open(L, 386, 374, 362, 263);
            if (pres[0][0][0][0] < 0) { f.left = f.right = 1; f.score = 0; } // not a face after all
        }
        return found;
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
