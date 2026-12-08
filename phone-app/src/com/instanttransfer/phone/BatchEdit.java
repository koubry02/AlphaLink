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
                    RawDeveloper.LinearImage li = null;
                    if (p.isDng() || (p.hasRaw() && (e.raw || !jpg))) {
                        try { li = RawLoader.linearNow(a, p); }
                        catch (Exception x) { if (!p.isDng()) throw x; } // a DNG LibRaw can't read: the phone's own rendering
                    }
                    if (li != null) {
                        full = li; fw = li.width; fh = li.height; linear = true;
                        blur = li.blur;
                        analysis = li.preview.copy(Bitmap.Config.ARGB_8888, false);
                    } else {
                        Bitmap b = jpegNow(a, p);
                        if (b == null) continue;
                        full = b; fw = b.getWidth(); fh = b.getHeight(); linear = false;
                        float kb = 96f / Math.max(fw, fh);
                        blur = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(fw * kb)), Math.max(1, Math.round(fh * kb)), true);
                        float ka = 2400f / Math.max(fw, fh); // enough detail for the models too
                        analysis = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(fw * ka)), Math.max(1, Math.round(fh * ka)), true);
                    }
                    eng.useOffscreen(blur, fw, fh, linear);
                    Looks.Look l = Looks.get(a, e.look);
                    eng.setLut(l == null ? null : l.rgba);
                    eng.setCurve(e.hasCurve() ? Curves.rgba(e.curves) : null);
                    // what the models find, when they're on the phone (nothing is downloaded from here)
                    Finder fd = null;
                    boolean wantsDepth = e.lensBlur > 0 || e.fog > 0;
                    for (EditParams.Mask m : e.masks) {
                        wantsDepth |= m.type.equals("Depth");
                        if (Finder.found(m.type) && Finder.ready(a, m.type) && (m.ref == null || LayerStore.get(a, m.ref) == null)) {
                            if (fd == null) fd = finder(a, p, analysis, linear);
                            try {
                                float[] got = fd.map(m.type);
                                m.subject = got != null ? got : new float[fd.w * fd.h];
                                m.subjectW = fd.w;
                                m.subjectH = fd.h;
                            } catch (Throwable t) { android.util.Log.w("AlphaLink", "batch " + m.type, t); }
                        }
                    }
                    int[] ms = MaskPainter.size(fw, fh);
                    float[] depth = null;
                    eng.setDepth(null, 0, 0, null);
                    if (wantsDepth && Ai.have(a, Ai.DEPTH)) try {
                        if (fd == null) fd = finder(a, p, analysis, linear);
                        float[] d518 = fd.depth();
                        Bitmap g = Bitmap.createScaledBitmap(linear ? Editor.display(analysis) : analysis, ms[0], ms[1], true);
                        int[] gp = new int[ms[0] * ms[1]];
                        g.getPixels(gp, 0, ms[0], 0, 0, ms[0], ms[1]);
                        g.recycle();
                        depth = Finder.depthOver(d518, MaskPainter.gray(gp), ms[0], ms[1]);
                        byte[] tex = new byte[depth.length];
                        for (int k = 0; k < depth.length; k++) tex[k] = (byte) Math.round(Math.max(0, Math.min(1, depth[k])) * 255);
                        eng.setDepth(tex, ms[0], ms[1], Finder.fogColour(gp, ms[0], ms[1], d518));
                    } catch (Throwable t) { android.util.Log.w("AlphaLink", "batch depth", t); }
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
                            if (Ai.have(a, Ai.SKY)) try { model = Ai.sky(a, s, Math.round(a.thumbs.rotation(p) / 90f) % 4); } catch (Throwable t) { android.util.Log.w("AlphaLink", "sky model", t); }
                            sky = MaskPainter.combineSky(sky, s.getWidth(), s.getHeight(), model, px, s.getWidth(), s.getHeight());
                        }
                        MaskPainter.Inputs in = MaskPainter.inputs(sky, s.getWidth(), s.getHeight(), depth, ms[0], ms[1]);
                        in.c = a;
                        boolean snap = false;
                        for (EditParams.Mask m : e.masks) snap |= m.snap;
                        if (snap) {
                            Bitmap g = Bitmap.createScaledBitmap(linear ? Editor.display(analysis) : analysis, ms[0], ms[1], true);
                            int[] gp = new int[ms[0] * ms[1]];
                            g.getPixels(gp, 0, ms[0], 0, 0, ms[0], ms[1]);
                            g.recycle();
                            in.guide = MaskPainter.gray(gp);
                        }
                        eng.setMask(MaskPainter.paint(e, ms[0], ms[1], in), ms[0], ms[1], -1);
                    } else {
                        eng.setMask(null, 1, 1, -1);
                    }
                    full = Eraser.applyForExport(a, p, full, e, linear);
                    eng.hdr = Editor.hdrOn(a.store, e); // as chosen in its edit
                    Bitmap out = eng.export(full, e), gain = eng.takeGain();
                    if (e.larger != 0 && out != null && UpscaleService.factor(e.larger, out.getWidth(), out.getHeight(), fw, fh) >= 1.05f) {
                        // made larger afterwards, in the background, one at a time (minutes each with Real-ESRGAN)
                        java.io.File[] kept = UpscaleService.keep(a, out, gain);
                        String name;
                        try { name = Editor.saveCopy(a, p, out, gain, Editor.hdrOn(a.store, e)); }
                        catch (Throwable t) { for (java.io.File f : kept) if (f != null) f.delete(); throw t; }
                        String u = a.store.str("edited:" + p.id);
                        if (u != null && !u.equals("1")) UpscaleService.queue(a, a.store, u, name, kept, e.larger, fw, fh);
                        else for (java.io.File f : kept) if (f != null) f.delete();
                    } else Editor.saveCopy(a, p, out, gain, Editor.hdrOn(a.store, e));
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

    /** The models' view of a shot: a ~640 px copy and the large one, as the eye sees them. */
    private static Finder finder(MainActivity a, Photo p, Bitmap analysis, boolean linear) {
        Bitmap big = linear ? Editor.display(analysis) : analysis;
        float k = Math.min(1f, 640f / Math.max(big.getWidth(), big.getHeight()));
        Bitmap small = Bitmap.createScaledBitmap(big, Math.max(1, Math.round(big.getWidth() * k)), Math.max(1, Math.round(big.getHeight() * k)), true);
        return new Finder(a, small, big, p.id.replaceAll("[^A-Za-z0-9_.-]", "_") + (linear ? "_raw" : "_jpg"), Math.round(a.thumbs.rotation(p) / 90f) % 4);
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
