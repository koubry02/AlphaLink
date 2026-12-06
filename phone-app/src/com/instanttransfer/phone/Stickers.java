package com.instanttransfer.phone;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/**
 * Sticker packs for WhatsApp, made from shots: the subject is cut out on the phone (the same
 * model as the Subject mask), given a white edge and saved as 512 x 512 WebP. WhatsApp reads
 * them through this provider (the way its own sample sticker app works) once the user adds
 * the pack. Packs live in AlphaLink's own storage.
 */
public class Stickers extends ContentProvider {
    static final String AUTHORITY = "com.sony.playmemories.mobile.stickers";

    static File root(Context c) {
        File d = new File(c.getFilesDir(), "stickers");
        d.mkdirs();
        return d;
    }

    interface Done { void done(String packId, String name, int made, String error); }

    /** Makes a pack from 3 to 30 shots. Blocks; call off the main thread. */
    static void make(MainActivity a, List<Photo> shots, Done done) {
        String err = Ai.fetch(a, Ai.SUBJECT);
        if (err != null) { done.done(null, null, 0, err); return; }
        String id = "alphalink_" + Long.toString(System.currentTimeMillis(), 36);
        String name = "AlphaLink · " + new java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(new java.util.Date());
        File dir = new File(root(a), id);
        dir.mkdirs();
        JSONArray files = new JSONArray();
        Bitmap first = null;
        for (Photo p : shots) {
            if (files.length() >= 30) break;
            Bitmap pic = a.thumbs.previewNow(p, 1280);
            if (pic == null) continue;
            try {
                Bitmap s = cutOut(a, pic);
                String f = files.length() + 1 + ".webp";
                write(webp(s), new File(dir, f));
                files.put(f);
                if (first == null) first = s; else s.recycle();
            } catch (Throwable ignored) {}
            pic.recycle();
        }
        if (files.length() < 3) {
            deleteAll(dir);
            done.done(null, null, files.length(), "WhatsApp needs at least 3 stickers in a pack. Choose shots that are on the phone or on the connected camera");
            return;
        }
        try {
            Bitmap tray = Bitmap.createScaledBitmap(first, 96, 96, true);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            tray.compress(Bitmap.CompressFormat.PNG, 100, o);
            write(o.toByteArray(), new File(dir, "tray.png"));
            JSONObject meta = new JSONObject();
            meta.put("name", name);
            meta.put("version", "1");
            meta.put("files", files);
            write(meta.toString().getBytes("UTF-8"), new File(dir, "pack.json"));
            done.done(id, name, files.length(), null);
        } catch (Exception e) {
            deleteAll(dir);
            done.done(null, null, 0, "Couldn't save the pack");
        }
    }

    /** Asks WhatsApp to add the pack. */
    static Intent addIntent(String id, String name) {
        Intent i = new Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK");
        i.putExtra("sticker_pack_id", id);
        i.putExtra("sticker_pack_authority", AUTHORITY);
        i.putExtra("sticker_pack_name", name);
        return i;
    }

    /** The subject in the middle of the picture, cut out with a white edge, on a 512 square. */
    static Bitmap cutOut(Context c, Bitmap pic) {
        float[] m = Ai.subject(c, pic, 0.5f, 0.5f);
        int n = 512;
        int x0 = n, y0 = n, x1 = -1, y1 = -1, count = 0;
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++)
                if (m[y * n + x] > 0.5f) { count++; x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y); }
        boolean whole = count < n * n * 0.02f; // nothing found: the whole picture, rounded
        int w = pic.getWidth(), h = pic.getHeight();
        float bx0 = whole ? 0 : x0 / (float) n * w, by0 = whole ? 0 : y0 / (float) n * h;
        float bx1 = whole ? w : (x1 + 1) / (float) n * w, by1 = whole ? h : (y1 + 1) / (float) n * h;
        float bw = bx1 - bx0, bh = by1 - by0, k = 480f / Math.max(bw, bh);
        int ox = Math.round((n - bw * k) / 2), oy = Math.round((n - bh * k) / 2);

        // the picture and its alpha at sticker size
        Bitmap out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        android.graphics.Matrix mx = new android.graphics.Matrix();
        mx.postTranslate(-bx0, -by0);
        mx.postScale(k, k);
        mx.postTranslate(ox, oy);
        cv.drawBitmap(pic, mx, new Paint(Paint.FILTER_BITMAP_FLAG));
        int[] px = new int[n * n];
        out.getPixels(px, 0, n, 0, 0, n, n);
        float[] alpha = new float[n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float sx = ((x - ox) / k + bx0) / w, sy = ((y - oy) / k + by0) / h;
                if (sx < 0 || sy < 0 || sx >= 1 || sy >= 1) continue;
                if (whole) {
                    float r = 0.08f, dx = Math.max(0, Math.max(r - sx, sx - (1 - r))) / r, dy = Math.max(0, Math.max(r - sy, sy - (1 - r))) / r;
                    alpha[y * n + x] = dx * dx + dy * dy <= 1 ? 1 : 0;
                } else {
                    float v = m[Math.min(n - 1, (int) (sy * n)) * n + Math.min(n - 1, (int) (sx * n))];
                    alpha[y * n + x] = Math.max(0, Math.min(1, (v - 0.4f) / 0.2f));
                }
            }
        // white edge: the alpha grown by 8 px
        float[] edge = alpha.clone();
        for (int it = 0; it < 8; it++) {
            float[] g = edge.clone();
            for (int y = 1; y < n - 1; y++)
                for (int x = 1; x < n - 1; x++) {
                    int i = y * n + x;
                    float v = Math.max(Math.max(edge[i - 1], edge[i + 1]), Math.max(edge[i - n], edge[i + n]));
                    if (v > g[i]) g[i] = v;
                }
            edge = g;
        }
        for (int i = 0; i < px.length; i++) {
            float a = alpha[i], e = edge[i];
            int p = px[i];
            int r = Math.round(((p >> 16) & 255) * a + 255 * (1 - a));
            int gg = Math.round(((p >> 8) & 255) * a + 255 * (1 - a));
            int b = Math.round((p & 255) * a + 255 * (1 - a));
            int al = Math.round(Math.max(a, e) * 255);
            px[i] = al << 24 | r << 16 | gg << 8 | b;
        }
        out.setPixels(px, 0, n, 0, 0, n, n);
        return out;
    }

    /** WebP no bigger than WhatsApp's 100 KB. */
    private static byte[] webp(Bitmap s) {
        byte[] best = null;
        for (int q = 90; q >= 30; q -= 10) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            s.compress(Bitmap.CompressFormat.WEBP_LOSSY, q, o);
            best = o.toByteArray();
            if (best.length <= 100 * 1024) break;
        }
        return best;
    }

    private static void write(byte[] b, File f) throws java.io.IOException {
        FileOutputStream o = new FileOutputStream(f);
        try { o.write(b); } finally { o.close(); }
    }

    private static void deleteAll(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) f.delete();
        d.delete();
    }

    private static JSONObject meta(File dir) {
        try {
            File f = new File(dir, "pack.json");
            byte[] b = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try { in.read(b); } finally { in.close(); }
            return new JSONObject(new String(b, "UTF-8"));
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- what WhatsApp asks for

    private static final String[] PACK_COLUMNS = { "sticker_pack_identifier", "sticker_pack_name", "sticker_pack_publisher",
            "sticker_pack_icon", "android_play_store_link", "ios_app_download_link", "sticker_pack_publisher_email",
            "sticker_pack_publisher_website", "sticker_pack_privacy_policy_website", "sticker_pack_license_agreement_website",
            "image_data_version", "whatsapp_will_not_cache_stickers", "animated_sticker_pack" };

    @Override
    public boolean onCreate() { return true; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        List<String> seg = uri.getPathSegments();
        if (seg.isEmpty()) return null;
        if (seg.get(0).equals("metadata")) {
            MatrixCursor c = new MatrixCursor(PACK_COLUMNS);
            File[] dirs = root(getContext()).listFiles();
            if (dirs != null) for (File d : dirs) {
                if (seg.size() > 1 && !d.getName().equals(seg.get(1))) continue;
                JSONObject m = meta(d);
                if (m == null) continue;
                c.addRow(new Object[] { d.getName(), m.optString("name"), "AlphaLink", "tray.png", "", "", "", "", "", "",
                        m.optString("version", "1"), 0, 0 });
            }
            return c;
        }
        if (seg.get(0).equals("stickers") && seg.size() > 1) {
            MatrixCursor c = new MatrixCursor(new String[] { "sticker_file_name", "sticker_emoji", "sticker_accessibility_text" });
            JSONObject m = meta(new File(root(getContext()), seg.get(1)));
            JSONArray fs = m == null ? null : m.optJSONArray("files");
            if (fs != null) for (int i = 0; i < fs.length(); i++) c.addRow(new Object[] { fs.optString(i), "📸", "Sticker from a photo" });
            return c;
        }
        return null;
    }

    @Override
    public AssetFileDescriptor openAssetFile(Uri uri, String mode) {
        List<String> seg = uri.getPathSegments();
        if (seg.size() != 3 || !seg.get(0).equals("stickers_asset")) return null;
        String pack = seg.get(1), file = seg.get(2);
        if (pack.contains("..") || file.contains("..") || file.contains("/")) return null;
        File f = new File(new File(root(getContext()), pack), file);
        if (!f.exists()) return null;
        try {
            return new AssetFileDescriptor(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY), 0, f.length());
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        List<String> seg = uri.getPathSegments();
        if (seg.isEmpty()) return null;
        String s = seg.get(0);
        if (s.equals("metadata")) return (seg.size() > 1 ? "vnd.android.cursor.item/vnd." : "vnd.android.cursor.dir/vnd.") + AUTHORITY + ".metadata";
        if (s.equals("stickers")) return "vnd.android.cursor.dir/vnd." + AUTHORITY + ".stickers";
        if (s.equals("stickers_asset")) return seg.size() > 2 && seg.get(2).endsWith(".png") ? "image/png" : "image/webp";
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }

    @Override
    public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
