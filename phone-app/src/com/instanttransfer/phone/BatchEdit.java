package com.instanttransfer.phone;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;

import org.json.JSONObject;

import java.io.InputStream;
import java.util.List;

/**
 * Editing many shots at once: Auto edit each, paste the copied edit, apply a preset, or save a
 * copy of every edited one. Saving renders on the GPU without a screen (an off-screen context),
 * one shot at a time, so memory stays flat.
 */
final class BatchEdit {
    private BatchEdit() {}

    static EditParams editOf(MainActivity a, Photo p) {
        EditParams e = Editor.saved(a, p.id);
        if (e != null) return e;
        e = new EditParams();
        e.quarter = Math.round(a.thumbs.rotation(p) / 90f) % 4;
        return e;
    }

    static void keep(MainActivity a, Photo p, EditParams e) {
        try { a.store.setStr("edit:" + p.id, e.json().toString()); } catch (Exception ignored) {}
    }

    /** A small copy for measuring: the kept thumbnail, else the phone's JPG, scaled down. */
    static int[] small(MainActivity a, Photo p, int[] wh) {
        try {
            byte[] t = Library.readThumb(p);
            Bitmap b = t == null ? null : BitmapFactory.decodeByteArray(t, 0, t.length);
            if (b == null) {
                Uri u = p.hasJpg() ? a.thumbs.localJpeg(p) : null;
                if (u == null) return null;
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 16;
                InputStream in = a.getContentResolver().openInputStream(u);
                try { b = BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
            }
            if (b == null) return null;
            int[] px = new int[b.getWidth() * b.getHeight()];
            b.getPixels(px, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
            wh[0] = b.getWidth();
            wh[1] = b.getHeight();
            return px;
        } catch (Exception e) {
            return null;
        }
    }

    /** Auto edit (learned from your edits) on each shot. Returns how many got one. */
    static int autoEach(MainActivity a, List<Photo> shots) {
        int n = 0;
        for (Photo p : shots) {
            int[] wh = new int[2];
            int[] px = small(a, p, wh);
            if (px == null) continue;
            EditParams e = editOf(a, p);
            AutoEdit.apply(e, px);
            AutoEdit.applyLearned(a.store, e, px);
            keep(a, p, e);
            n++;
        }
        return n;
    }

    /** Light, colour, effects and look from one edit onto each shot; their crops stay. */
    static void applyLook(MainActivity a, List<Photo> shots, EditParams from) {
        for (Photo p : shots) {
            EditParams e = editOf(a, p);
            e.copyLookFrom(from);
            keep(a, p, e);
        }
    }

    static void clear(MainActivity a, List<Photo> shots) {
        for (Photo p : shots) a.store.setStr("edit:" + p.id, null);
    }

    interface Progress { void at(int done, int total, String note); }

    /** Saves a copy of each edited shot to Pictures/AlphaLink/Edited. Call off the main thread. */
    static int saveAll(MainActivity a, List<Photo> shots, Progress pr) {
        EGLDisplay dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        EGL14.eglInitialize(dpy, v, 0, v, 1);
        int[] attr = { EGL14.EGL_RENDERABLE_TYPE, 0x40 /* EGL_OPENGL_ES3_BIT */, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE };
        EGLConfig[] cfg = new EGLConfig[1];
        int[] num = new int[1];
        EGL14.eglChooseConfig(dpy, attr, 0, cfg, 0, 1, num, 0);
        EGLContext ctx = EGL14.eglCreateContext(dpy, cfg[0], EGL14.EGL_NO_CONTEXT, new int[] { EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE }, 0);
        EGLSurface surf = EGL14.eglCreatePbufferSurface(dpy, cfg[0], new int[] { EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE }, 0);
        EGL14.eglMakeCurrent(dpy, surf, surf, ctx);
        int saved = 0;
        try {
            EditEngine eng = new EditEngine();
            eng.hdr = a.store.opt("ultraHdr") && UltraHdr.supported();
            if (!eng.initGl()) return 0;
            int i = 0;
            for (Photo p : shots) {
                i++;
                EditParams e = Editor.saved(a, p.id);
                if (e == null) continue;
                pr.at(i, shots.size(), p.base);
                try {
                    Object full;
                    Bitmap analysis, blur;
                    boolean linear;
                    int fw, fh;
                    boolean jpg = p.hasJpg() && (a.thumbs.localJpeg(p) != null || a.thumbs.live(p));
                    if (p.hasRaw() && (e.raw || !jpg)) {
                        RawDeveloper.LinearImage li = RawLoader.linearNow(a, p);
                        full = li; fw = li.width; fh = li.height; linear = true;
                        blur = li.blur;
                        analysis = li.preview.copy(Bitmap.Config.ARGB_8888, false);
                    } else {
                        Bitmap b = jpegNow(a, p);
                        if (b == null) continue;
                        full = b; fw = b.getWidth(); fh = b.getHeight(); linear = false;
                        float kb = 96f / Math.max(fw, fh);
                        blur = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(fw * kb)), Math.max(1, Math.round(fh * kb)), true);
                        float ka = 256f / Math.max(fw, fh);
                        analysis = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(fw * ka)), Math.max(1, Math.round(fh * ka)), true);
                    }
                    eng.useOffscreen(blur, fw, fh, linear);
                    Looks.Look l = Looks.get(a, e.look);
                    eng.setLut(l == null ? null : l.rgba);
                    eng.setCurve(e.hasCurve() ? Curves.rgba(e.curves) : null);
                    if (!e.masks.isEmpty()) {
                        Bitmap s = Bitmap.createScaledBitmap(analysis, Math.max(1, analysis.getWidth() * 256 / Math.max(analysis.getWidth(), analysis.getHeight())),
                                Math.max(1, analysis.getHeight() * 256 / Math.max(analysis.getWidth(), analysis.getHeight())), true);
                        int[] px = new int[s.getWidth() * s.getHeight()];
                        s.getPixels(px, 0, s.getWidth(), 0, 0, s.getWidth(), s.getHeight());
                        int[] side = { 0, 3, 2, 1 };
                        float[] sky = MaskPainter.findSky(px, s.getWidth(), s.getHeight(), side[((e.quarter % 4) + 4) % 4]);
                        boolean wantsSky = false;
                        for (EditParams.Mask m : e.masks) wantsSky |= m.type.equals("Sky");
                        if (wantsSky) { // with the sky model on the phone: clouds too, edges snapped (no download from here)
                            float[] model = null;
                            if (Ai.have(a, Ai.SKY)) try { model = Ai.sky(a, s); } catch (Throwable t) { android.util.Log.w("AlphaLink", "sky model", t); }
                            sky = MaskPainter.combineSky(sky, s.getWidth(), s.getHeight(), model, px, s.getWidth(), s.getHeight());
                        }
                        int[] ms = MaskPainter.size(fw, fh);
                        eng.setMask(MaskPainter.paint(e, ms[0], ms[1], sky, s.getWidth(), s.getHeight()), ms[0], ms[1], -1);
                    } else {
                        eng.setMask(null, 1, 1, -1);
                    }
                    Bitmap out = eng.export(full, e);
                    Editor.saveCopy(a, p, out, eng.takeGain());
                    saved++;
                } catch (Throwable t) {
                    pr.at(i, shots.size(), p.base + ": " + t.getMessage());
                }
            }
        } finally {
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(dpy, surf);
            EGL14.eglDestroyContext(dpy, ctx);
            EGL14.eglTerminate(dpy);
        }
        return saved;
    }

    private static Bitmap jpegNow(MainActivity a, Photo p) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Uri u = a.thumbs.localJpeg(p);
        if (u != null) {
            InputStream in = a.getContentResolver().openInputStream(u);
            try { return BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
        }
        if (a.thumbs.live(p)) {
            byte[] d = a.link.get("/file/" + p.path() + ".JPG", 60000);
            return BitmapFactory.decodeByteArray(d, 0, d.length, o);
        }
        return null;
    }

    /** The editor's copied edit, if any. */
    static EditParams clipboard(MainActivity a) {
        try { return EditParams.of(new JSONObject(a.store.str("clipboardEdit"))); } catch (Exception e) { return null; }
    }
}
