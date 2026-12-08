package com.instanttransfer.phone;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The photo editor. Non-destructive: the original stays as it is, the edit is kept as numbers
 * for the shot, and Save writes a new JPG to Pictures/AlphaLink/Edited. Seven tools along the
 * bottom (Auto, Looks, Light, Colour, Effects, Crop, Masks); each opens with its settings as
 * chips over one slider, and Cancel or Apply. On the photo, as in Snapseed: drag up or down to
 * pick a setting, left or right to change it, double-tap to reset, hold for the original.
 */
final class Editor {
    static final String FOLDER = "Pictures/AlphaLink/Edited/";

    private final MainActivity a;
    private final Photo p;
    private final Dialog d;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final EditEngine engine = new EditEngine();
    private GLSurfaceView gl;
    private EditParams params;
    private EditParams opened; // as it was when the editor opened
    private int baseQuarter;
    private final List<EditParams> history = new ArrayList<EditParams>();
    private int[] small; // ~256 px copy for analysis, tips and look previews
    private Bitmap segSource; // ~640 px copy, as stored, for finding a tapped subject
    private Bitmap aiBig;     // the ~2400 px copy, as stored, for the models that need detail
    private int smallW, smallH;
    private List<Tip> tips = new ArrayList<Tip>();
    private Bitmap thumbBase;

    /** The open editor, for the screen capture. */
    static Editor current;

    interface Chose { void chose(boolean raw); }

    static void open(MainActivity a, Photo p) { open(a, p, true); }

    /** Opens the editor; for a RAW + JPG pair first asks which to edit, unless you said not to. */
    static void open(MainActivity a, Photo p, boolean ask) { open(a, p, ask, CURRENT); }

    /** Which edit to open: the one last worked on, a new one from the original, or one by number. */
    static final int CURRENT = -1, NEW = -2;

    static void open(final MainActivity a, final Photo p, boolean ask, int version) {
        if (!a.store.anyImported(p) && !a.thumbs.live(p)) {
            a.toast("Connect to the camera, or get this shot first");
            return;
        }
        final Editor e = new Editor(a, p, version);
        boolean rawOk = RawLoader.reachable(a, p), jpgOk = p.hasJpg() && (a.store.isImported(p.id + ".JPG") || a.thumbs.live(p));
        if (p.hasRaw() && p.hasJpg() && (!rawOk || !jpgOk)) { // only one of the pair at hand: that one, no question
            if (e.params != null && e.params.raw != rawOk && !e.fresh)
                a.toast(rawOk ? "The JPG isn't on this phone: editing the RAW" : "The RAW isn't on this phone: editing the JPG. Get the RAW, or connect, to edit it");
            e.startFrom(rawOk);
            return;
        }
        if (ask && p.hasRaw() && p.hasJpg() && e.fresh) {
            String pref = a.store.str("editSource");
            if ("raw".equals(pref) || "jpg".equals(pref)) { e.startFrom("raw".equals(pref)); return; }
            whichFile(a, new Chose() { public void chose(boolean raw) { e.startFrom(raw); } }).show();
            return;
        }
        e.load();
    }

    private void startFrom(boolean raw) {
        params.raw = raw;
        opened = params.copy();
        load();
    }

    /** Which file of a RAW + JPG pair to edit, with a way to stop asking. */
    static Sheet whichFile(final MainActivity a, final Chose c) {
        final Sheet s = new Sheet(a);
        final boolean[] keep = { false };
        s.title("Edit which file?", null, null);
        s.note("This shot has both. The RAW / JPG badge at the top of the editor switches later, keeping your changes.");
        s.action(Icon.FILE, "RAW · full range", "More room to bring back bright skies and dark shadows. Takes a few seconds to open", Ui.TEXT, new Runnable() {
            public void run() { chosen(a, s, keep[0], true, c); }
        });
        s.action(Icon.FILE, "JPG · camera colours", "The camera's own colours and sharpening. Opens at once", Ui.TEXT, new Runnable() {
            public void run() { chosen(a, s, keep[0], false, c); }
        });
        s.toggle("Don't ask again", "Change it in Settings, Editing", false, new Page.Flip() { public void set(boolean on) { keep[0] = on; } });
        return s;
    }

    private static void chosen(MainActivity a, Sheet s, boolean keep, boolean raw, Chose c) {
        if (keep) a.store.setStr("editSource", raw ? "raw" : "jpg");
        s.dismiss();
        c.chose(raw);
    }

    /** What Settings shows for RAW + JPG shots. */
    static String sourceSetting(MainActivity a) {
        String s = a.store.str("editSource");
        return "raw".equals(s) ? "The RAW" : "jpg".equals(s) ? "The JPG" : "Ask each time";
    }

    private int ver;        // which of the photo's edits this is
    private boolean fresh;  // a new edit, not one already kept

    private Editor(MainActivity a, Photo p, int version) {
        this.a = a;
        this.p = p;
        // back (button or gesture) closes the open tool first, then asks before leaving
        d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            @Override public void onBackPressed() { back(); }
        };
        d.setCancelable(false);
        baseQuarter = Math.round(a.thumbs.rotation(p) / 90f) % 4;
        org.json.JSONArray vs = Edits.all(a.store, p.id);
        ver = version == NEW || vs.length() == 0 ? vs.length() : version == CURRENT ? Edits.current(a.store, p.id, vs) : Math.min(version, vs.length() - 1);
        params = ver < vs.length() ? Edits.params(vs, ver) : null;
        fresh = params == null;
        if (params == null) {
            params = new EditParams();
            params.quarter = baseQuarter;
            params.hdr = a.store.opt("ultraHdr") ? 1 : 0; // Settings: start new edits with HDR on
        }
        if (params.hdr < 0) params.hdr = a.store.opt("ultraHdr") ? 1 : 0; // an older edit: as it was saved
        opened = params.copy();
    }

    static EditParams saved(MainActivity a, String id) {
        String s = a.store.str("edit:" + id);
        if (s == null) return null;
        try { return EditParams.of(new JSONObject(s)); } catch (Exception e) { return null; }
    }

    private int dp(float v) { return Ui.dp(a, v); }

    // ---------------------------------------------------------------- loading

    private Object full;      // what Save copy renders from: a Bitmap (JPG) or a RAW in full range
    private boolean linear;   // editing the RAW's full range
    private final EditParams autoBase = new EditParams(); // what Auto would do, to learn your style against

    /** The editor on screen, for the screen capture. */
    static Dialog shown;

    private void load() {
        shown = d;
        current = this;
        build();
        status.setText("Opening " + p.base);
        status.setVisibility(View.VISIBLE);
        d.show();
        Ui.bars(d.getWindow(), Ui.light);
        reload();
    }

    /** A phone DNG LibRaw couldn't read: edited from the phone's own rendering of it instead. */
    private boolean dngUnreadable;

    /** Uses the RAW when you chose it, or when there's no JPG to edit. */
    private boolean wantRaw() {
        if (p.isDng()) return !dngUnreadable; // a phone's RAW: developed with its full range
        boolean jpgAvailable = p.hasJpg() && (a.thumbs.localJpeg(p) != null || a.thumbs.live(p));
        return p.hasRaw() && (params.raw || !jpgAvailable);
    }

    private void reload() {
        status.setText(wantRaw() ? (p.isDng() ? "Reading the DNG" : "Reading the RAW") : "Opening " + p.base);
        status.setVisibility(View.VISIBLE);
        if (wantRaw()) {
            RawLoader.loadLinear(a, p, new RawLoader.LinearCallback() {
                public void progress(String text) { status.setText(text); }
                public void done(final RawDeveloper.LinearImage img) {
                    new Thread(new Runnable() {
                        public void run() {
                            try {
                                Bitmap analysis = img.preview.copy(Bitmap.Config.ARGB_8888, false); // to sRGB for measuring
                                prepare(analysis, img.preview, img.blur, img.width, img.height, true, img);
                            } catch (final Throwable t) { fail(t); }
                        }
                    }, "editor-raw").start();
                }
                public void failed(String why) {
                    if (p.isDng() && !dngUnreadable) { // still editable, as the phone shows it, without the RAW's range
                        dngUnreadable = true;
                        a.toast("Can't develop this DNG as a RAW: " + why + ". Editing how the phone shows it instead");
                        reload();
                        return;
                    }
                    fail(new Exception(why));
                }
            });
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    Bitmap b = jpeg();
                    if (b == null) throw new Exception("This shot isn't on the phone and the camera isn't connected");
                    float k = Math.min(1f, 2400f / Math.max(b.getWidth(), b.getHeight()));
                    Bitmap prev = k < 1 ? Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * k), Math.round(b.getHeight() * k), true) : b;
                    float kb = 96f / Math.max(b.getWidth(), b.getHeight());
                    Bitmap blur = Bitmap.createScaledBitmap(prev, Math.max(1, Math.round(b.getWidth() * kb)), Math.max(1, Math.round(b.getHeight() * kb)), true);
                    prepare(prev, prev, blur, b.getWidth(), b.getHeight(), false, b);
                } catch (Throwable t) { fail(t); }
            }
        }, "editor-load").start();
    }

    private void fail(final Throwable t) {
        ui.post(new Runnable() { public void run() { a.toast("Can't edit: " + t.getMessage()); d.dismiss(); } });
    }

    private Bitmap jpeg() throws Exception {
        Uri local = a.thumbs.localJpeg(p);
        if (local != null) {
            InputStream in = a.getContentResolver().openInputStream(local);
            try { return decode(in); } finally { in.close(); }
        }
        if (a.thumbs.live(p)) {
            byte[] data = a.link.get("/file/" + p.path() + ".JPG", 60000);
            return decode(new java.io.ByteArrayInputStream(data));
        }
        return null;
    }

    private static Bitmap decode(InputStream in) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        o.inScaled = false;
        return BitmapFactory.decodeStream(in, null, o);
    }

    /** Everything the editor needs once the photo is read: small copies, tips, the GPU. */
    private void prepare(Bitmap analysis, Bitmap prev, Bitmap blur, int fw, int fh, boolean lin, Object fullSource) {
        full = fullSource;
        linear = lin;
        int side = 256;
        float k = side / (float) Math.max(analysis.getWidth(), analysis.getHeight());
        Bitmap s = Bitmap.createScaledBitmap(analysis, Math.max(1, Math.round(analysis.getWidth() * k)), Math.max(1, Math.round(analysis.getHeight() * k)), true);
        smallW = s.getWidth();
        smallH = s.getHeight();
        small = new int[smallW * smallH];
        s.getPixels(small, 0, smallW, 0, 0, smallW, smallH);
        float ks = 640f / Math.max(analysis.getWidth(), analysis.getHeight());
        aiBig = analysis;
        basePreview = prev;
        synchronized (this) { finder = null; } // a new copy (RAW or JPG): the models look again
        gen++; // what the models are still finding for the old copy is dropped when it arrives
        ui.post(new Runnable() {
            public void run() {
                foundMaps.clear();
                for (EditParams.Mask m : params.masks) if (Finder.found(m.type)) m.subject = null;
            }
        });
        depthMap = null;
        depth518 = null;
        engine.setDepth(null, 0, 0, null);
        suggestions.clear();
        suggestion = 0;
        eraseShown = null; // the strokes go over this copy again
        segSource = ks < 1 ? Bitmap.createScaledBitmap(analysis, Math.max(1, Math.round(analysis.getWidth() * ks)), Math.max(1, Math.round(analysis.getHeight() * ks)), true) : analysis;
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.postRotate(baseQuarter * 90);
        thumbBase = Bitmap.createBitmap(s, 0, 0, smallW, smallH, m, true);
        synchronized (lookThumbs) { lookThumbs.clear(); }
        AutoEdit.apply(autoBase, small, lin);
        tips = tipsFor();
        int[] ms = MaskPainter.size(fw, fh);
        mw = ms[0];
        mh = ms[1];
        engine.setSource(prev, blur, fw, fh, lin, new EditEngine.Ready() {
            public void onReady() { ui.post(new Runnable() { public void run() { status.setVisibility(View.GONE); badge.setText(sourceLabel()); refresh(); } }); }
            public void onFailed(final String why) { ui.post(new Runnable() { public void run() { a.toast("The editor couldn't start: " + why); d.dismiss(); } }); }
        });
        ui.post(new Runnable() {
            public void run() {
                applyLook();
                applyCurve();
                repaintMasks();
                if (params.lensBlur > 0 || params.fog > 0) needDepth();
                push();
                if (history.isEmpty()) remember();
                gl.queueEvent(new Runnable() { public void run() { engine.onSurfaceCreatedLate(); } });
                gl.requestRender();
            }
        });
    }

    // ---------------------------------------------------------------- layout

    private static final String[] TOOLS = { "Auto", "Looks", "Light", "Colour", "Effects", "Crop", "Masks", "Erase" };
    /** A tool's name on screen (Masks grew into layers; the key stays for saved state). */
    static String toolLabel(String t) { return t.equals("Masks") ? "Layers" : t; }

    private static final String[] TOOL_ICONS = { Icon.AUTO, Icon.LOOKS, Icon.LIGHT, Icon.COLOUR, Icon.EFFECTS, Icon.CROP, Icon.MASKS, Icon.ERASE };

    private String tab = "";      // the open tool, "" for none
    private String mode = "";     // inside it: a setting's name, or a part such as Curve or Presets
    private String sub = "";      // the setting a drag changes in parts with several (Mix, Grading)
    private EditParams toolStart; // as it was when the tool opened, for Cancel
    private final List<EditParams> redo = new ArrayList<EditParams>();
    private View undoBtn, redoBtn;
    private TextView badge, tipsChip, status, compare, hud;
    private LinearLayout toolBar, picker;
    private final View[] toolIcons = new View[TOOLS.length];
    private final TextView[] toolLabels = new TextView[TOOLS.length];
    private FrameLayout curveHost;
    private TextView hint;
    private FrameLayout panel;
    private LinearLayout deck;
    private String panelFor = "";
    private final java.util.Map<String, Integer> panelScroll = new java.util.HashMap<String, Integer>();
    private final View[] dots = new View[TOOLS.length];
    private final java.util.Map<String, TextView> chipValues = new java.util.HashMap<String, TextView>();
    private final List<Slider> sliders = new ArrayList<Slider>();
    private boolean original;

    private void build() {
        LinearLayout root = Ui.column(a);
        root.setBackgroundColor(Ui.D.BLACK);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                v.setPadding(0, in.getSystemWindowInsetTop(), 0, 0);
                if (deck != null) deck.setPadding(0, dp(8), 0, in.getSystemWindowInsetBottom()); // the deck runs under the navigation bar
                return in;
            }
        });

        // top: close, which file, undo, redo, Save
        // floating over the canvas: close on its own, the file, then history and Save together
        LinearLayout top = Ui.row(a);
        top.setPadding(dp(8), dp(4), dp(8), dp(4));
        top.setGravity(Gravity.CENTER_VERTICAL);
        View x = Ui.D.roundButton(a, Icon.CLOSE, "Close");
        ((android.view.ViewGroup) x).getChildAt(0).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { leave(); } });
        top.addView(x, Ui.lp(dp(42), dp(42)));
        badge = Ui.text(a, 12, Ui.D.TEXT, true);
        badge.setPadding(dp(12), dp(7), dp(12), dp(7));
        badge.setLetterSpacing(0.08f);
        Ui.D.floating(badge, dp(16));
        badge.setText(p.isDng() ? "DNG" : wantRaw() ? "RAW" : p.pictureType());
        if (p.hasRaw() && p.hasJpg()) {
            badge.setTooltipText("Switch between the RAW and the JPG");
            badge.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { switchSource(); } });
        }
        LinearLayout.LayoutParams bl = Ui.lp(Ui.WRAP, Ui.WRAP);
        bl.leftMargin = dp(6);
        top.addView(badge, bl);
        top.addView(new View(a), Ui.weight(1));
        LinearLayout history = Ui.row(a); // one frosted capsule: edits, undo, redo
        Ui.D.floating(history, dp(22));
        View edits = Ui.iconButton(a, Icon.COPY, Ui.D.TEXT, "Edits of this photo");
        edits.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showEdits(); } });
        history.addView(edits, Ui.lp(dp(40), dp(42)));
        undoBtn = Ui.iconButton(a, Icon.UNDO, Ui.D.TEXT, "Undo");
        undoBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { undo(); } });
        history.addView(undoBtn, Ui.lp(dp(40), dp(42)));
        redoBtn = Ui.iconButton(a, Icon.REDO, Ui.D.TEXT, "Redo");
        redoBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { redo(); } });
        history.addView(redoBtn, Ui.lp(dp(40), dp(42)));
        top.addView(history, Ui.lp(Ui.WRAP, dp(42)));
        if (UltraHdr.supported()) { // HDR photo for this save: bright parts glow on HDR screens
            hdrChip = Ui.text(a, 12.5f, Ui.D.TEXT, true);
            hdrChip.setGravity(Gravity.CENTER);
            hdrChip.setLetterSpacing(0.06f);
            hdrChip.setMinHeight(dp(42));
            hdrChip.setMinimumHeight(dp(42));
            hdrChip.setPadding(dp(10), 0, dp(10), 0);
            Ui.D.floating(hdrChip, dp(22));
            Ui.haptic(hdrChip);
            hdrChip.setTooltipText("Save this edit as an HDR photo");
            hdrChip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    setHdr(!hdrOn());
                }
            });
            LinearLayout.LayoutParams hl = Ui.lp(Ui.WRAP, Ui.WRAP);
            hl.leftMargin = dp(6);
            top.addView(hdrChip, hl);
            showHdr();
        }
        TextView save = Ui.primary(a, "Save");
        save.setTextSize(14);
        save.setMinHeight(dp(42));
        save.setMinimumHeight(dp(42));
        save.setPadding(dp(16), 0, dp(16), 0);
        save.setElevation(dp(3));
        save.setTooltipText("Save an edited copy. The original stays as it is");
        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { save(); } });
        LinearLayout.LayoutParams sl = Ui.lp(Ui.WRAP, Ui.WRAP);
        sl.leftMargin = dp(6);
        top.addView(save, sl);
        root.addView(top, Ui.lp(Ui.MATCH, dp(54)));

        // the photo, as big as it can be
        FrameLayout stage = new FrameLayout(a);
        gl = new GLSurfaceView(a);
        gl.setEGLContextClientVersion(3);
        gl.setPreserveEGLContextOnPause(true);
        gl.setRenderer(engine);
        gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        gl.setOnTouchListener(new StageTouch());
        gl.setOnGenericMotionListener(new View.OnGenericMotionListener() {
            public boolean onGenericMotion(View v, MotionEvent e) { // S Pen side button held over the photo: the original
                if (e.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) return false;
                boolean side = (e.getButtonState() & MotionEvent.BUTTON_STYLUS_PRIMARY) != 0 && e.getActionMasked() != MotionEvent.ACTION_HOVER_EXIT;
                if (side || original) showOriginal(side);
                return side;
            }
        });
        stage.addView(gl, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        hdrView = new ImageView(a); // the HDR photo as it will be saved, laid exactly over the photo
        hdrView.setScaleType(ImageView.ScaleType.FIT_XY);
        hdrView.setVisibility(View.GONE);
        stage.addView(hdrView, new FrameLayout.LayoutParams(1, 1, Gravity.TOP | Gravity.LEFT));
        grid = new GridOverlay(a, engine);
        stage.addView(grid, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        strokeView = new View(a) { // the Erase stroke as it's painted, and the brush's ring under the finger
            final Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                if (stroke.size() >= 3) {
                    sp.setColor(Ui.D.ERASE_STROKE);
                    // kept over the photo, so it stays on what was painted however the view is zoomed
                    for (int i = 0; i + 2 < stroke.size(); i += 3) {
                        float[] q = fromSource(stroke.get(i), stroke.get(i + 1));
                        c.drawCircle(q[0], q[1], stroke.get(i + 2) * q[2], sp);
                    }
                }
                if (ringR > 0) {
                    ring.setStyle(Paint.Style.STROKE);
                    ring.setStrokeWidth(dp(3));
                    ring.setColor(0x66000000);
                    c.drawCircle(ringX, ringY, ringR, ring);
                    ring.setStrokeWidth(dp(1.5f));
                    ring.setColor(0xEEFFFFFF);
                    c.drawCircle(ringX, ringY, ringR, ring);
                }
            }
        };
        stage.addView(strokeView, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        engine.onShown = new Runnable() { public void run() { grid.postInvalidate(); } };
        int gk = 0, gt = 0;
        try { gk = Integer.parseInt(a.store.str("editGrid")); gt = Integer.parseInt(a.store.str("editGridTurn")); } catch (Exception ignored) {}
        grid.set(Math.max(0, Math.min(GridOverlay.KINDS.length - 1, gk)), gt);
        compare = Ui.text(a, 13, Ui.D.TEXT, true);
        compare.setText("Original");
        compare.setPadding(dp(14), dp(6), dp(14), dp(6));
        Ui.D.floating(compare, dp(16));
        compare.setVisibility(View.GONE);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        cl.topMargin = dp(12);
        stage.addView(compare, cl);
        hud = Ui.text(a, 15, Ui.D.TEXT, true);
        hud.setPadding(dp(16), dp(8), dp(16), dp(8));
        Ui.D.floating(hud, dp(20));
        hud.setVisibility(View.GONE);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hl.topMargin = dp(12);
        stage.addView(hud, hl);
        picker = Ui.column(a);
        Ui.D.floating(picker, dp(20));
        picker.setPadding(dp(6), dp(6), dp(6), dp(6));
        picker.setVisibility(View.GONE);
        stage.addView(picker, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));
        tipsChip = Ui.text(a, 13, Ui.D.TEXT, true);
        Icon ti = new Icon(Icon.TIPS, Ui.D.MARKER);
        ti.setBounds(0, 0, dp(18), dp(18));
        tipsChip.setCompoundDrawablesRelative(ti, null, null, null);
        tipsChip.setCompoundDrawablePadding(dp(6));
        tipsChip.setGravity(Gravity.CENTER_VERTICAL);
        tipsChip.setPadding(dp(12), dp(9), dp(16), dp(9));
        Ui.D.floating(tipsChip, dp(20));
        tipsChip.setVisibility(View.GONE);
        tipsChip.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showTips(); } });
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM | Gravity.START);
        tl.setMargins(dp(12), 0, 0, dp(12));
        stage.addView(tipsChip, tl);
        FrameLayout cmpWrap = new FrameLayout(a);
        Ui.D.floating(cmpWrap, dp(24));
        View cmp = Ui.iconButton(a, Icon.COMPARE, Ui.D.TEXT, "Hold to see the original");
        cmp.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                int act = e.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) { v.setPressed(true); showOriginal(true); }
                else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) { v.setPressed(false); showOriginal(false); }
                return true;
            }
        });
        cmpWrap.addView(cmp, new FrameLayout.LayoutParams(dp(48), dp(48)));
        FrameLayout.LayoutParams ml = new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.BOTTOM | Gravity.END);
        ml.setMargins(0, 0, dp(10), dp(10));
        stage.addView(cmpWrap, ml);
        curveHost = new FrameLayout(a); // Light's curve, drawn over the photo itself
        curveHost.setVisibility(View.GONE);
        stage.addView(curveHost, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        hint = Ui.text(a, 13, Ui.D.TEXT, false); // what to do now, over the photo; fades by itself
        hint.setPadding(dp(14), dp(8), dp(14), dp(8));
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(0, 1.2f);
        hint.setMaxWidth(a.getResources().getDisplayMetrics().widthPixels - dp(48));
        Ui.D.floating(hint, dp(16));
        hint.setVisibility(View.GONE);
        hint.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { fadeHint.run(); } });
        FrameLayout.LayoutParams hil = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hil.topMargin = dp(10);
        stage.addView(hint, hil);
        status = Ui.text(a, 14, Ui.D.SECONDARY, false);
        status.setGravity(Gravity.CENTER);
        status.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { askLarger(); } });
        stage.addView(status, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        root.addView(stage, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        // the deck: the open tool's controls over the row of tools, which always shows (tap a tool
        // to switch, tap it again to put its controls away and see more of the photo)
        deck = Ui.column(a);
        android.graphics.drawable.GradientDrawable deckBg = new android.graphics.drawable.GradientDrawable();
        deckBg.setColor(Ui.D.PANEL);
        deckBg.setCornerRadii(new float[] { dp(20), dp(20), dp(20), dp(20), 0, 0, 0, 0 });
        deck.setBackground(deckBg);
        deck.setElevation(dp(Ui.light ? 12 : 0));
        deck.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        deck.setPadding(0, dp(4), 0, 0);
        panel = new FrameLayout(a);
        panel.setVisibility(View.GONE);
        deck.addView(panel, Ui.lp(Ui.MATCH, Ui.WRAP));
        toolBar = Ui.row(a);
        toolBar.setPadding(dp(4), 0, dp(4), 0);
        for (int i = 0; i < TOOLS.length; i++) {
            final String t = TOOLS[i];
            LinearLayout b = Ui.column(a);
            b.setGravity(Gravity.CENTER);
            FrameLayout iconWrap = new FrameLayout(a);
            View ic = new View(a);
            ic.setBackground(new Icon(TOOL_ICONS[i], Ui.D.TEXT));
            toolIcons[i] = ic;
            FrameLayout.LayoutParams il = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER);
            iconWrap.addView(ic, il);
            View dot = new View(a); // the tool has changes
            dot.setBackground(Ui.round(Ui.MARKER_FILL, dp(3)));
            dot.setVisibility(View.GONE);
            FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(dp(6), dp(6), Gravity.TOP | Gravity.END);
            dl.setMargins(0, dp(2), dp(8), 0);
            iconWrap.addView(dot, dl);
            dots[i] = dot;
            b.addView(iconWrap, Ui.lp(Ui.MATCH, dp(26)));
            TextView lab = Ui.text(a, 11f, Ui.D.SECONDARY, true);
            lab.setText(toolLabel(t));
            lab.setSingleLine(true);
            lab.setGravity(Gravity.CENTER);
            lab.setPadding(0, dp(2), 0, 0);
            toolLabels[i] = lab;
            b.addView(lab, Ui.lp(Ui.MATCH, Ui.WRAP));
            b.setContentDescription(toolLabel(t));
            b.setTooltipText(toolLabel(t));
            b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Ui.alpha(Ui.D.TEXT, 0.12f)), null,
                    Ui.round(0xFFFFFFFF, dp(16))));
            b.setClickable(true);
            Ui.haptic(b);
            b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toolTapped(t); } });
            toolBar.addView(b, new LinearLayout.LayoutParams(0, Ui.MATCH, 1));
        }
        deck.addView(toolBar, Ui.lp(Ui.MATCH, dp(56)));
        root.addView(deck, Ui.lp(Ui.MATCH, Ui.WRAP));
        engine.canvas = Ui.D.BLACK;

        d.setContentView(root);
        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface x) { gl.onPause(); if (current == Editor.this) current = null; }
        });
        d.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            public boolean onKey(android.content.DialogInterface x, int code, android.view.KeyEvent e) {
                if (code == android.view.KeyEvent.KEYCODE_BACK) {
                    if (e.getAction() == android.view.KeyEvent.ACTION_UP) back();
                    return true;
                }
                return false;
            }
        });
        refreshTop();
    }

    private void showOriginal(boolean on) {
        if (on == original) return;
        original = on;
        engine.setOriginal(on);
        compare.setVisibility(on ? View.VISIBLE : View.GONE);
        hdrLater();
        gl.requestRender();
    }

    private final Runnable hideHud = new Runnable() {
        public void run() { hud.setVisibility(View.GONE); picker.setVisibility(View.GONE); }
    };

    /** The setting's name and value over the photo while a drag changes it. */
    private void showHud(Knob k) {
        ui.removeCallbacks(hideHud);
        hud.setText(k.name + "   " + Slider.format(k.g.get(), k.min, k.unit));
        hud.setVisibility(View.VISIBLE);
        picker.setVisibility(View.GONE);
    }

    /** The list a vertical drag moves through, the chosen setting lit. */
    private void showPicker(List<Knob> ks, int at) {
        ui.removeCallbacks(hideHud);
        picker.removeAllViews();
        for (int i = 0; i < ks.size(); i++) {
            Knob k = ks.get(i);
            boolean on = i == at;
            LinearLayout r = Ui.row(a);
            r.setMinimumWidth(dp(220));
            r.setPadding(dp(14), dp(7), dp(14), dp(7));
            if (on) r.setBackground(Ui.round(Ui.MARKER_FILL, dp(12)));
            TextView n = Ui.text(a, 15, on ? Ui.D.ON_MARKER : Ui.D.TEXT, on);
            n.setText(k.name);
            r.addView(n, Ui.weight(1));
            TextView v = Ui.text(a, 14, on ? Ui.D.ON_MARKER : Ui.D.SECONDARY, true);
            v.setText(Slider.format(k.g.get(), k.min, k.unit));
            v.setPadding(dp(16), 0, 0, 0);
            r.addView(v);
            picker.addView(r);
        }
        picker.setVisibility(View.VISIBLE);
        hud.setVisibility(View.GONE);
    }

    /**
     * Touches on the photo, as in Snapseed: drag up or down to pick a setting, left or right to
     * change it, double-tap to put it back, hold to see the original. In Crop a drag moves the
     * crop; in Masks it paints or places the mask. With the S Pen a drag changes values in finer
     * steps, and holding its side button shows the original.
     */
    private class StageTouch implements View.OnTouchListener {
        private float sx, sy, lx, ly, startValue, tapX, tapY;
        private int gesture, startIndex; // 0 not known yet, 1 changing, 2 picking, 3 moving the crop, 4 holding, 5 done, 6 nothing to do
        private long lastTap;
        private final Runnable hold = new Runnable() { public void run() { gesture = 4; showOriginal(true); } };

        private float span0, z0, p0x, p0y, f0x, f0y;

        /** Two fingers: pinch to zoom, move to look around. Returns true while they're down. */
        private boolean pinch(MotionEvent e) {
            int act = e.getActionMasked();
            if (e.getPointerCount() < 2) {
                if (gesture == 7 && (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL)) { gesture = 0; return true; }
                return gesture == 7;
            }
            float fx = (e.getX(0) + e.getX(1)) / 2, fy = (e.getY(0) + e.getY(1)) / 2;
            float span = (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
            if (act == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() == 2) {
                ui.removeCallbacks(hold);
                cancelPaint();
                if (gesture == 4) showOriginal(false);
                if (gesture == 1) { changed(current(dragKnobs()), true); refresh(); }
                gesture = 7;
                span0 = Math.max(1, span); z0 = zoom; p0x = panX; p0y = panY; f0x = fx; f0y = fy;
                return true;
            }
            if (act == MotionEvent.ACTION_MOVE && gesture == 7) {
                zoomAround(z0 * span / span0, z0, p0x, p0y, f0x, f0y, fx, fy);
                showZoom();
            }
            return gesture == 7;
        }

        public boolean onTouch(View v, MotionEvent e) {
            int act = e.getActionMasked();
            if (pinch(e)) return true;
            if (e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS && (e.getButtonState() & MotionEvent.BUTTON_STYLUS_PRIMARY) != 0) {
                showOriginal(act != MotionEvent.ACTION_UP && act != MotionEvent.ACTION_CANCEL);
                return true;
            }
            if (maskTouch(e)) return true;
            if (eraseTouch(e)) return true;
            List<Knob> ks = dragKnobs();
            switch (act) {
                case MotionEvent.ACTION_DOWN: {
                    sx = lx = e.getX();
                    sy = ly = e.getY();
                    gesture = 0;
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastTap < 300 && Math.hypot(sx - tapX, sy - tapY) < dp(48)) { // double-tap: back to zero
                        lastTap = 0;
                        gesture = 5;
                        Knob k = current(ks);
                        if (k != null) {
                            k.g.set(k.def);
                            changed(k, true);
                            showHud(k);
                            ui.postDelayed(hideHud, 900);
                        } else { // no setting here: double-tap zooms in on that spot, or back out
                            if (zoom != 1) setZoom(1, 0, 0); else zoomAround(3, 1, 0, 0, sx, sy, sx, sy);
                            showZoom();
                        }
                        return true;
                    }
                    ui.postDelayed(hold, 350);
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - sx, dy = e.getY() - sy;
                    if (gesture == 0 && Math.hypot(dx, dy) > dp(10)) {
                        ui.removeCallbacks(hold);
                        if (tab.equals("Crop")) gesture = 3;
                        else if (ks.isEmpty()) gesture = zoom > 1 ? 8 : 6;
                        else if (Math.abs(dx) > Math.abs(dy)) { gesture = 1; startValue = current(ks).g.get(); sx = e.getX(); }
                        else { gesture = 2; startIndex = ks.indexOf(current(ks)); sy = e.getY(); showPicker(ks, startIndex); }
                    }
                    if (gesture == 1) {
                        Knob k = current(ks);
                        boolean pen = e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS;
                        float range = (k.max - k.min) * (pen ? 0.35f : 1f);
                        float before = k.g.get();
                        float nv = Slider.snap(clamp(startValue + (e.getX() - sx) / Math.max(1, v.getWidth()) * range, k.min, k.max), k.unit);
                        if (Math.round((nv - k.min) / (k.max - k.min) * 10) != Math.round((before - k.min) / (k.max - k.min) * 10) || (nv == k.def && before != k.def))
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                        k.g.set(nv);
                        changed(k, false);
                        showHud(k);
                    } else if (gesture == 2) {
                        int i = Math.max(0, Math.min(ks.size() - 1, startIndex + Math.round((e.getY() - sy) / dp(34))));
                        if (ks.get(i) != current(ks)) {
                            pick(ks.get(i));
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                            showPicker(ks, i);
                        }
                    } else if (gesture == 8) {
                        setZoom(zoom, panX + e.getX() - lx, panY + e.getY() - ly);
                    } else if (gesture == 3) {
                        params.panX = clamp(params.panX - (e.getX() - lx) / (v.getWidth() * 0.25f), -1, 1);
                        params.panY = clamp(params.panY - (e.getY() - ly) / (v.getHeight() * 0.25f), -1, 1);
                        push();
                    }
                    lx = e.getX();
                    ly = e.getY();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    ui.removeCallbacks(hold);
                    if (gesture == 4) showOriginal(false);
                    else if (gesture == 1) {
                        Knob k = current(ks);
                        changed(k, true);
                        if (!sliderShows(k)) refresh();
                        ui.postDelayed(hideHud, 700);
                    } else if (gesture == 2) {
                        refresh();
                        ui.postDelayed(hideHud, 500);
                    } else if (gesture == 3) remember();
                    else if (gesture == 0 && act == MotionEvent.ACTION_UP) {
                        if (tab.equals("Effects") && mode.equals("Depth")) tapFocus(e.getX(), e.getY());
                        lastTap = android.os.SystemClock.uptimeMillis();
                        tapX = e.getX();
                        tapY = e.getY();
                    }
                    gesture = 0;
                    return true;
            }
            return false;
        }
    }

    private static float clamp(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

    // ---------------------------------------------------------------- zoom (on screen only, never saved)

    private float zoom = 1, panX, panY; // pan in screen pixels
    private static final float MIN_ZOOM = 0.5f;

    private void setZoom(float z, float px, float py) {
        z = clamp(z, MIN_ZOOM, 8);
        if (Math.abs(z - 1) < 0.04f) z = 1; // a soft stop at the whole photo
        // zoomed in: look around, no further than the photo's edges; zoomed out (to see and paint
        // the edges with room around): it stays in the middle
        float mx = Math.max(0, z - 1) * gl.getWidth() / 2f, my = Math.max(0, z - 1) * gl.getHeight() / 2f;
        zoom = z;
        panX = z <= 1 ? 0 : clamp(px, -mx, mx);
        panY = z <= 1 ? 0 : clamp(py, -my, my);
        engine.setView(zoom, 2 * panX / Math.max(1, gl.getWidth()), -2 * panY / Math.max(1, gl.getHeight()));
        gl.requestRender();
        if (strokeView != null) strokeView.invalidate(); // the erase marks follow the photo
        hdrLater();
    }

    /** Zooms so the point under (fx, fy) at (z0, p0) lands under (x, y) at z. */
    private void zoomAround(float z, float z0, float p0x, float p0y, float fx, float fy, float x, float y) {
        float cx = gl.getWidth() / 2f, cy = gl.getHeight() / 2f;
        float bx = cx + (fx - cx - p0x) / z0, by = cy + (fy - cy - p0y) / z0;
        z = clamp(z, MIN_ZOOM, 8);
        setZoom(z, x - cx - (bx - cx) * z, y - cy - (by - cy) * z);
    }

    private void showZoom() {
        ui.removeCallbacks(hideHud);
        hud.setText(Math.round(zoom * 100) + "%");
        hud.setVisibility(View.VISIBLE);
        picker.setVisibility(View.GONE);
        ui.postDelayed(hideHud, 800);
    }

    /** A point on screen to where it is on the unzoomed photo. */
    private float[] unzoom(float x, float y) {
        float cx = gl.getWidth() / 2f, cy = gl.getHeight() / 2f;
        return new float[] { cx + (x - cx - panX) / zoom, cy + (y - cy - panY) / zoom };
    }

    /** For the screen capture: opens a tool, and with demo shows what a vertical drag shows. */
    void tool(String t, boolean demo) {
        if (t == null) { closeTool(); return; }
        openTool(t);
        if (demo) { List<Knob> ks = dragKnobs(); if (!ks.isEmpty()) showPicker(ks, 0); }
    }

    // ---------------------------------------------------------------- state

    /** Sends the current numbers to the engine and redraws. */
    /** In Light's HDR part: what will glow. On an HDR screen the glow itself, else orange over the photo. */
    private void showGlow() {
        boolean glow = tab.equals("Light") && mode.equals("HDR") && hdrOn();
        engine.showHdr(glow && (glowAreas || !hdrScreen()), UltraHdr.lowFor(0.92f, params.hdrReach), 0.92f);
        hdrLater();
    }

    private ImageView hdrView;
    private boolean glowAreas; // the HDR part shows orange areas, not the glow itself
    private int hdrGen, colorMode;

    private android.view.Display display() { return d.getWindow() == null ? null : d.getWindow().getDecorView().getDisplay(); }

    private boolean hdrScreen() { return UltraHdr.supported() && UltraHdr.hdrScreen(display()); }

    /** Showing the real HDR photo now: in Light's HDR part, on an HDR screen. */
    private boolean realHdr() {
        return tab.equals("Light") && mode.equals("HDR") && hdrOn() && !glowAreas && hdrScreen();
    }

    /**
     * The editor draws the photo as a normal (SDR) picture: an HDR photo's extra light is only
     * in its gain map. So in the HDR part, a moment after each change, the edit is made into an
     * HDR picture as it will be saved and shown over the photo, with the window in HDR.
     */
    private void hdrLater() {
        if (hdrView == null) return;
        ui.removeCallbacks(renderHdr);
        hdrGen++;
        hdrView.setVisibility(View.GONE);
        boolean on = realHdr();
        int want = on ? 2 : 0; // ActivityInfo.COLOR_MODE_HDR, or the default
        if (want != colorMode && android.os.Build.VERSION.SDK_INT >= 34) {
            colorMode = want;
            try { d.getWindow().setColorMode(want); } catch (Throwable ignored) {}
        }
        if (on && zoom == 1 && !original) ui.postDelayed(renderHdr, 220);
    }

    private final Runnable renderHdr = new Runnable() {
        public void run() {
            if (gl == null || !realHdr()) return;
            final int gen = hdrGen;
            final EditParams p = params.copy();
            final int side = Math.max(gl.getWidth(), gl.getHeight());
            gl.queueEvent(new Runnable() {
                public void run() {
                    Bitmap[] r = null;
                    try { r = engine.previewHdr(p, side); } catch (Throwable t) { android.util.Log.w("AlphaLink", "HDR preview", t); }
                    if (r == null || gen != hdrGen) return;
                    final Bitmap pic = UltraHdr.forScreen(r[0], r[1]);
                    r[1].recycle();
                    if (pic == null) return;
                    ui.post(new Runnable() {
                        public void run() {
                            float[] at = engine.shown;
                            if (gen != hdrGen || !realHdr() || at == null || zoom != 1 || original) return;
                            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) hdrView.getLayoutParams();
                            lp.leftMargin = Math.round(at[0]);
                            lp.topMargin = Math.round(at[1]);
                            lp.width = Math.max(1, Math.round(at[2] - at[0]));
                            lp.height = Math.max(1, Math.round(at[3] - at[1]));
                            hdrView.setLayoutParams(lp);
                            hdrView.setImageBitmap(pic);
                            hdrView.setVisibility(View.VISIBLE);
                            float room = UltraHdr.headroom(display()), want = (float) Math.pow(2, p.hdrStops);
                            if (room > 1 && room < want * 0.9f)
                                showHint(String.format(Locale.US, "This screen shows up to %.1f stops brighter right now: more glows on brighter HDR screens", Math.log(room) / Math.log(2)));
                        }
                    });
                }
            });
        }
    };

    private void push() {
        syncErase();
        showGlow();
        engine.setParams(params.copy());
        if (gl != null) gl.requestRender();
    }

    private static boolean same(EditParams x, EditParams y) {
        try { return x.json().toString().equals(y.json().toString()); } catch (Exception e) { return false; }
    }

    /** Remembers the state after a change, for Undo. A new change clears Redo. */
    private void remember() {
        EditParams now = params.copy();
        if (!history.isEmpty() && same(history.get(history.size() - 1), now)) return;
        history.add(now);
        if (history.size() > 60) history.remove(0);
        redo.clear();
        refreshTop();
        refreshDots();
    }

    private void undo() {
        if (history.size() < 2) return;
        redo.add(history.remove(history.size() - 1));
        params = history.get(history.size() - 1).copy();
        applyAll();
    }

    private void redo() {
        if (redo.isEmpty()) return;
        EditParams n = redo.remove(redo.size() - 1);
        history.add(n);
        params = n.copy();
        applyAll();
    }

    /** After params were replaced as a whole: the look, curve and masks, the file, the panel. */
    private void applyAll() {
        boolean srcChanged = params.raw != linear && p.hasRaw() && p.hasJpg();
        applyLook();
        applyCurve();
        if (activeMask >= params.masks.size()) activeMask = -1;
        repaintMasks();
        push();
        if (srcChanged) reload();
        refresh();
        refreshTop();
    }

    private void revert() {
        Page.ask(a, "Start over from the original?", "Every change on this photo is cleared. Copies you already saved stay. Undo brings the edit back.", "Start over", true, new Runnable() {
            public void run() {
                boolean raw = params.raw;
                int hdr = params.hdr;
                params = new EditParams();
                params.quarter = baseQuarter;
                params.raw = raw; // stay on the file you chose
                params.hdr = hdr; // and on how it's saved
                activeMask = -1;
                applyLook();
                applyCurve();
                repaintMasks();
                push();
                remember();
                refresh();
            }
        }, "Cancel", null);
    }

    private void refreshTop() {
        if (undoBtn == null) return;
        boolean u = history.size() > 1, r = !redo.isEmpty();
        undoBtn.setAlpha(u ? 1 : 0.3f);
        undoBtn.setEnabled(u);
        redoBtn.setAlpha(r ? 1 : 0.3f);
        redoBtn.setEnabled(r);
    }

    private GridOverlay grid;

    /** Which composition grid to show over the photo (on screen only), remembered for next time. */
    private void chooseGrid() {
        String[] labels = new String[GridOverlay.KINDS.length];
        for (int i = 0; i < labels.length; i++) labels[i] = (i == grid.kind() ? "✓ " : "") + GridOverlay.KINDS[i];
        Page.choose(a, "Grid", labels, GridOverlay.NOTES, new Page.Pick() {
            public void picked(int which) {
                int turn = which == 6 && grid.kind() == 6 ? grid.turn() + 1 : grid.turn(); // the spiral again: turn it
                grid.set(which, turn);
                a.store.setStr("editGrid", String.valueOf(which));
                a.store.setStr("editGridTurn", String.valueOf(grid.turn()));
            }
        });
    }

    /** What the editor works from, for its badge: RAW, JPG, or a phone picture's own kind (DNG, HEIC...). */
    private String sourceLabel() {
        return p.isDng() ? "DNG" : linear ? "RAW" : p.pictureType();
    }

    /** The RAW / JPG badge: edits from the other file of the pair, keeping every setting. */
    private void switchSource() {
        if (!(p.hasRaw() && p.hasJpg()) || small == null) return;
        if (!linear && !RawLoader.reachable(a, p)) { a.toast("The RAW isn't on this phone. Get it, or connect to the camera, to edit it"); return; }
        params.raw = !linear;
        remember();
        a.toast(params.raw ? "Editing the RAW: more room in highlights and shadows" : "Editing the JPG: the camera's own colours");
        reload();
    }

    /** A yellow dot under each tool that holds changes. */
    private void refreshDots() {
        if (dots[0] == null) return;
        for (int i = 0; i < TOOLS.length; i++) dots[i].setVisibility(edited(TOOLS[i]) ? View.VISIBLE : View.GONE);
    }

    private boolean edited(String t) {
        EditParams q = params;
        if (t.equals("Looks")) return q.look != null;
        if (t.equals("Light")) return q.exposure != 0 || q.contrast != 0 || q.highlights != 0 || q.shadows != 0 || q.whites != 0 || q.blacks != 0 || q.hasCurve();
        if (t.equals("Colour")) return q.temp != 0 || q.tint != 0 || q.vibrance != 0 || q.saturation != 0 || !EditParams.allZero(q.hsl) || !EditParams.allZero(q.grade) || q.balance != 0;
        if (t.equals("Effects")) return q.clarity != 0 || q.dehaze != 0 || q.vignette != 0 || q.grain != 0 || q.sharpen != 0 || q.nrLum != 0 || q.nrColor != 0 || q.lensBlur != 0 || q.fog != 0 || q.larger != 0;
        if (t.equals("Crop")) return q.angle != 0 || q.zoom != 1 || !"Original".equals(q.aspect) || q.quarter != baseQuarter || q.flip;
        if (t.equals("Masks")) return !q.masks.isEmpty();
        if (t.equals("Erase")) return !q.erase.isEmpty();
        return false;
    }

    private void applyLook() {
        Looks.Look l = Looks.get(a, params.look);
        engine.setLut(l == null ? null : l.rgba);
        if (l != null) { // keep the last few looks used at hand
            String r = a.store.str("recentLooks");
            StringBuilder b = new StringBuilder(l.name);
            int k = 1;
            if (r != null) for (String n : r.split("\\|")) if (!n.equals(l.name) && n.length() > 0 && k++ < 8) b.append('|').append(n);
            a.store.setStr("recentLooks", b.toString());
        }
    }

    /** Keeps the edit for this shot (the numbers only), so it comes back next time. */
    private void keep() {
        try {
            EditParams neutral = new EditParams();
            neutral.quarter = baseQuarter;
            neutral.raw = params.raw;
            neutral.hdr = params.hdr; // how it's saved isn't an edit by itself
            org.json.JSONArray vs = Edits.all(a.store, p.id);
            boolean empty = same(params, neutral);
            if (ver < vs.length()) {
                if (empty && Edits.uri(vs, ver) == null) { Edits.remove(a.store, p.id, ver); ver = Edits.count(a.store, p.id); fresh = true; return; }
                vs.getJSONObject(ver).put("p", params.json().toString());
            } else {
                if (empty) return; // nothing to keep yet
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("p", params.json().toString());
                o.put("t", System.currentTimeMillis());
                vs.put(o);
                ver = vs.length() - 1;
                fresh = false;
            }
            Edits.put(a.store, p.id, vs, ver);
        } catch (Exception ignored) {}
    }

    /** After Save: this edit's copy is the one just written. */
    private void markSaved() {
        try {
            String u = a.store.str("edited:" + p.id);
            org.json.JSONArray vs = Edits.all(a.store, p.id);
            if (u == null || ver >= vs.length()) return;
            vs.getJSONObject(ver).put("uri", u);
            Edits.put(a.store, p.id, vs, ver);
        } catch (Exception ignored) {}
    }

    /** This photo's edits: switch, start a new one, copy this one. */
    private void showEdits() {
        keep();
        final org.json.JSONArray vs = Edits.all(a.store, p.id);
        final Sheet s = new Sheet(a);
        s.title("Edits of this photo", null, null);
        s.note("Each edit is kept on its own and saves its own copy. The original never changes.");
        for (int i = 0; i < vs.length(); i++) {
            final int k = i;
            String sub = (Edits.uri(vs, i) != null ? "Saved" : "Not saved yet") + (i == ver ? " · open now" : "");
            s.action(i == ver ? Icon.CHECK : Icon.EDIT, "Edit " + (i + 1), sub, i == ver ? Ui.MARKER : Ui.TEXT, new Runnable() {
                public void run() { s.dismiss(); if (k != ver) reopen(k); }
            });
        }
        s.action(Icon.PLUS, "New edit from the original", null, Ui.TEXT, new Runnable() { public void run() { s.dismiss(); reopen(NEW); } });
        if (ver < vs.length())
            s.action(Icon.COPY, "Copy this edit", "Start a new edit from this one", Ui.TEXT, new Runnable() {
                public void run() {
                    s.dismiss();
                    try {
                        org.json.JSONArray v2 = Edits.all(a.store, p.id);
                        org.json.JSONObject o = new org.json.JSONObject();
                        o.put("p", params.json().toString());
                        o.put("t", System.currentTimeMillis());
                        v2.put(o);
                        Edits.put(a.store, p.id, v2, v2.length() - 1);
                        reopen(v2.length() - 1);
                    } catch (Exception ignored) {}
                }
            });
        s.show();
    }

    /** Opens another edit of this photo in place of this one; this one is kept as it is. */
    private void reopen(int version) {
        keep();
        d.dismiss();
        a.refreshGrid();
        open(a, p, version == NEW, version);
    }

    private EditParams savedAs; // what the last saved copy was made from
    private boolean closeAfterSave;

    /** Back closes the open tool keeping what you did in it (its ✕ undoes it), then leaves. */
    private void back() {
        if (waitingLarger) { askLarger(); return; }
        if (savingNow) { a.toast("Saving a copy: a moment"); return; }
        if (tab.length() > 0) applyTool();
        else leave();
    }

    /** Leaving: straight out when nothing changed since opening or the last save, otherwise ask. */
    private void leave() {
        EditParams neutral = new EditParams();
        neutral.quarter = baseQuarter;
        neutral.raw = params.raw;
        neutral.hdr = params.hdr;
        boolean savedNow = savedAs != null && same(params, savedAs);
        // ask whenever there's an edit with no copy saved of it: new changes, or an earlier edit never saved
        org.json.JSONArray vsNow = Edits.all(a.store, p.id);
        boolean thisSaved = ver < vsNow.length() && Edits.uri(vsNow, ver) != null;
        if (savedNow || same(params, neutral) || (same(params, opened) && thisSaved)) { close(); return; }
        final Sheet s = new Sheet(a);
        s.title("Save your changes?", null, null);
        s.note("Save writes an edited copy to " + FOLDER.replaceAll("/$", "") + ". The original stays as it is either way.");
        s.primary("Save a copy", new Runnable() { public void run() { s.dismiss(); closeAfterSave = true; save(); } });
        s.secondary("Discard changes", new Runnable() {
            public void run() {
                s.dismiss();
                params = opened.copy();
                close();
                if (fresh) { org.json.JSONArray v = Edits.all(a.store, p.id); if (ver < v.length() && Edits.uri(v, ver) == null) Edits.remove(a.store, p.id, ver); a.refreshGrid(); }
            }
        });
        s.secondary("Keep editing", new Runnable() { public void run() { s.dismiss(); } });
        s.show();
    }

    private void close() {
        keep();
        // learn only from light and colour you set yourself, not from a crop or a look alone
        if (small != null && history.size() > 1 && AutoEdit.toneChanged(opened, params)) AutoEdit.learn(a.store, small, autoBase, params);
        if (small != null && history.size() > 1 && AutoEdit.hasFinish(params) && !same(opened, params)) AutoEdit.learnFinish(a.store, small, params);
        ui.removeCallbacks(renderHdr);
        d.dismiss();
        a.refreshGrid();
        Ai.releaseLater(); // the models' memory back to the phone
        Finder.trimCaches(a);
        final List<String> kept = a.store.strings();
        new Thread(new Runnable() { public void run() { LayerStore.sweep(a, kept); } }, "layers").start();
    }

    // ---------------------------------------------------------------- saving

    private TextView hdrChip;

    /** This edit is saved as an HDR photo (chosen per edit; off unless Settings starts new edits with it). */
    static boolean hdrOn(Store s, EditParams e) {
        return UltraHdr.supported() && (e.hdr >= 0 ? e.hdr == 1 : s.opt("ultraHdr"));
    }

    private boolean hdrOn() { return params != null && hdrOn(a.store, params); }

    /** HDR on or off for this edit: an undoable change, said in plain words. */
    private void setHdr(boolean on) {
        params.hdr = on ? 1 : 0;
        remember();
        showHdr();
        push();
        if (tab.equals("Light")) refresh();
        String jpgNote = "HEIC".equals(plainKind(a.store)) ? ". Saved as JPG, which carries the HDR" : "";
        a.toast(!on ? "HDR off: saved as a standard " + plainKind(a.store)
                : linear ? "HDR from RAW: the RAW's highlight detail glows on HDR screens" + jpgNote
                : "HDR glow: this photo's brightest parts glow on HDR screens. No detail is added" + (p.hasRaw() ? ": for real HDR, edit the RAW" : "") + jpgNote);
    }

    private void showHdr() {
        if (hdrChip == null) return;
        boolean on = hdrOn();
        hdrChip.setText("HDR"); // yellow when on: the top bar has no room for more
        hdrChip.setTextColor(on ? Ui.D.MARKER : Ui.D.SECONDARY);
    }

    private void save() {
        if (erasing > 0) { a.toast("Still filling in what you erased: a moment"); return; }
        if (params.larger != 0 && !Ai.have(a, upscaler(a))) { // the model first, then save
            withModels(new String[] { upscaler(a) }, "Saving a copy", new Runnable() { public void run() { ui.post(new Runnable() { public void run() { if (Ai.have(a, upscaler(a))) save(); } }); } });
            return;
        }
        if (savingNow) return; // a second tap while the first copy is being made
        { // nothing changed since this edit's copy was saved: no second copy of the same
            org.json.JSONArray vs = Edits.all(a.store, p.id);
            boolean thisSaved = ver < vs.length() && Edits.uri(vs, ver) != null;
            if ((savedAs != null && same(params, savedAs)) || (same(params, opened) && thisSaved)) {
                a.toast("Already saved");
                close();
                new EditsPage(a, p).show();
                return;
            }
        }
        savingNow = true;
        keep();
        engine.hdr = hdrOn();
        savedAs = params.copy();
        status.setText("Saving a copy");
        status.setVisibility(View.VISIBLE);
        gl.queueEvent(new Runnable() {
            public void run() {
                final Bitmap out;
                Bitmap o = null;
                Eraser.Applied ap = null;
                try {
                    ap = Eraser.forExport(full, patches(params));
                    o = engine.export(ap.full, params.copy());
                } catch (Throwable t) { android.util.Log.w("AlphaLink", "export", t); }
                finally { if (ap != null) ap.undo.run(); }
                out = o;
                final Bitmap gain = engine.takeGain();
                new Thread(new Runnable() {
                    public void run() { write(out, gain); }
                }, "editor-save").start();
            }
        });
    }

    /** The model Larger uses: Snapdragon (Qualcomm's QuickSRNet) unless Real-ESRGAN was chosen. */
    static String upscaler(MainActivity a) { return UpscaleService.upscaler(a.store); }

    /**
     * The saved copy made larger by AI when the edit asks: twice the size, or a crop back to the
     * whole photo's size; never past about 48 megapixels. The copy as it is otherwise.
     */
    static Bitmap larger(MainActivity a, EditParams e, Bitmap out, int srcW, int srcH, Ai.Steps steps) {
        if (e.larger == 0 || out == null || !Ai.have(a, upscaler(a))) return out;
        float k = UpscaleService.factor(e.larger, out.getWidth(), out.getHeight(), srcW, srcH);
        if (k < 1.05f) return out;
        Bitmap big = Ai.upscale(a, out, upscaler(a), k, steps);
        if (big == null) return out;
        out.recycle();
        return big;
    }

    private void write(Bitmap out, Bitmap gain) {
        String msg;
        try {
            // in the background: saved at its own size now, made larger afterwards (see UpscaleService)
            // Battery saver on the battery: made larger in the background, once the phone charges
            boolean later = savedAs.larger != 0 && out != null && (a.store.opt("upscaleBg") || Ai.saving())
                    && UpscaleService.factor(savedAs.larger, out.getWidth(), out.getHeight(), engine.sourceWidth(), engine.sourceHeight()) >= 1.05f;
            if (later) { finishSave(saveLater(out, gain), true); return; }
            if (savedAs.larger != 0) {
                largerChoice = 0;
                largerPct = 0;
                waitingLarger = true;
                Bitmap big = larger(a, savedAs, out, engine.sourceWidth(), engine.sourceHeight(), new Ai.Steps() {
                    public boolean at(final int done, final int total) {
                        largerPct = done * 100 / Math.max(1, total);
                        ui.post(new Runnable() { public void run() { if (waitingLarger) status.setText("Making it larger with AI: " + largerPct + "%. Tap to stop"); } });
                        return largerChoice == 0;
                    }
                });
                waitingLarger = false;
                if (big == out && largerChoice == 2) { finishSave(saveLater(out, gain), true); return; } // you chose the background
                out = big; // stopped: saved at its own size
            }
            msg = "Saved " + saveCopy(a, p, out, gain, hdrOn(a.store, savedAs)) + " to " + FOLDER.replaceAll("/$", "")
                    + (largerChoice == 1 ? ", at its own size" : "");
            if (hdrOn(a.store, savedAs))
                msg += Edits.hdr(a.store, a.store.str("edited:" + p.id))
                        ? " as an HDR photo. See it in HDR: Edits, then tap it"
                        : ". This phone couldn't make it an HDR photo, so it's a standard JPG";
        } catch (Throwable t) {
            waitingLarger = false;
            finishSave("Couldn't save the copy: " + t.getMessage(), false);
            return;
        }
        finishSave(msg, true);
    }

    /** Saved at its own size now, made larger afterwards by UpscaleService. Returns what to say. */
    private String saveLater(Bitmap out, Bitmap gain) throws Exception {
        File[] kept = UpscaleService.keep(a, out, gain);
        String name;
        try { name = saveCopy(a, p, out, gain, hdrOn(a.store, savedAs)); }
        catch (Exception t) { for (File f : kept) if (f != null) f.delete(); throw t; }
        String u = a.store.str("edited:" + p.id);
        if (u != null && !u.equals("1")) {
            UpscaleService.queue(a, a.store, u, name, kept, savedAs.larger, engine.sourceWidth(), engine.sourceHeight());
            return "Saved " + name + ". Making it larger in the background";
        }
        for (File f : kept) if (f != null) f.delete();
        return "Saved " + name + " to " + FOLDER.replaceAll("/$", "") + ". It couldn't be made larger";
    }

    private boolean savingNow; // on the UI thread only
    // Larger while you wait: 0 carry on, 1 stop (saved at its own size), 2 finish in the background
    private volatile int largerChoice, largerPct;
    private volatile boolean waitingLarger;

    /** Tapped the progress, or back, while AI makes the copy larger: stop, background or wait. */
    private void askLarger() {
        if (!waitingLarger) return;
        final Sheet s = new Sheet(a);
        s.title("Making it larger: " + largerPct + "%", null, null);
        s.note("It can finish in the background, with a notification, or stop now and save at the photo's own size.");
        s.primary("Finish in the background", new Runnable() { public void run() { s.dismiss(); largerChoice = 2; status.setText("Saving a copy"); } });
        s.secondary("Stop: save at its own size", new Runnable() { public void run() { s.dismiss(); largerChoice = 1; status.setText("Saving a copy"); } });
        s.secondary("Keep waiting", new Runnable() { public void run() { s.dismiss(); } });
        s.show();
    }

    /** Saved: the editor closes and the photo's edits show, the new copy first. */
    private void finishSave(String msg, final boolean ok) {
        final String m = msg;
        ui.post(new Runnable() {
            public void run() {
                savingNow = false;
                status.setVisibility(View.GONE);
                a.toast(m);
                a.refreshGrid();
                markSaved();
                closeAfterSave = false;
                if (!ok) return;
                close();
                new EditsPage(a, p).show();
            }
        });
    }

    /** How a standard (not HDR) edit is saved: HEIC when Settings asks and the phone can, else JPG. */
    static String plainKind(Store s) {
        return s.opt("saveHeic") && Heic.supported() ? "HEIC" : "JPG";
    }

    /** Writes an edited picture as a new JPG or HEIC in Pictures/AlphaLink/Edited. Returns its name. */
    static String saveCopy(MainActivity a, Photo p, Bitmap out, Bitmap gain, boolean asHdr) throws Exception {
        {
            if (out == null) throw new Exception("The phone's graphics couldn't render it at full size");
            int n = 1;
            try { n = Integer.parseInt(a.store.str("editCount:" + p.id)) + 1; } catch (Exception ignored) {}
            // HEIC when asked for and the phone can (half the size; HDR photos stay JPG, which carries the gain map)
            boolean heic = !asHdr && "HEIC".equals(plainKind(a.store));
            boolean hdr = false;
            String base = p.base + (n == 1 ? "_edit" : "_edit" + n);
            String name = base + (heic ? ".HEIC" : ".JPG");
            File f = new File(ShareProvider.dir(a), name);
            if (heic) {
                try { Heic.write(out, f, 90); }
                catch (Throwable t) { heic = false; f.delete(); name = base + ".JPG"; f = new File(ShareProvider.dir(a), name); }
            }
            if (!heic) {
                FileOutputStream fo = new FileOutputStream(f);
                try { out.compress(Bitmap.CompressFormat.JPEG, 95, fo); } finally { fo.close(); }
                copyExif(a, p, f);
                if (asHdr) hdr = UltraHdr.write(out, gain, f); // from the RAW's own highlights when there's a map; a normal JPG where it can't
            }
            out.recycle();
            Cameras.Cam c = Cameras.get(a.store, p.cam);
            Uri u = Importer.saveToGallery(a, f, name, heic ? "image/heic" : "image/jpeg", FOLDER, p.time + (c == null ? 0 : c.offset));
            f.delete();
            a.store.setStr("editCount:" + p.id, String.valueOf(n));
            a.store.setStr("edited:" + p.id, u == null ? "1" : u.toString());
            if (hdr && u != null) a.store.setStr("hdr:" + u, "1"); // tagged HDR in the library and the edits
            return name;
        }
    }

    /** The copy keeps when and with what it was taken, and where if that's known. */
    private static void copyExif(MainActivity a, Photo p, File f) {
        try {
            android.media.ExifInterface e = new android.media.ExifInterface(f.getPath());
            Uri local = p.hasJpg() ? a.thumbs.localJpeg(p) : null;
            if (local != null) {
                android.os.ParcelFileDescriptor fd = a.getContentResolver().openFileDescriptor(local, "r");
                try {
                    android.media.ExifInterface src = (android.media.ExifInterface) android.media.ExifInterface.class
                            .getConstructor(java.io.FileDescriptor.class).newInstance(fd.getFileDescriptor());
                    for (String t : new String[] { "DateTime", "DateTimeOriginal", "DateTimeDigitized", "Make", "Model", "FNumber",
                            "ExposureTime", "ISOSpeedRatings", "FocalLength", "LensModel", "GPSLatitude", "GPSLatitudeRef", "GPSLongitude", "GPSLongitudeRef" }) {
                        String v = src.getAttribute(t);
                        if (v != null) e.setAttribute(t, v);
                    }
                } finally {
                    fd.close();
                }
            }
            e.setAttribute("Orientation", "1"); // the pixels are already turned
            e.setAttribute("Software", "AlphaLink");
            e.saveAttributes();
            double[] g = a.store.gps(p.id);
            if (g != null && e.getAttribute("GPSLatitude") == null) {
                e.setAttribute("GPSLatitude", Geo.dmsOf(g[0]));
                e.setAttribute("GPSLatitudeRef", g[0] >= 0 ? "N" : "S");
                e.setAttribute("GPSLongitude", Geo.dmsOf(g[1]));
                e.setAttribute("GPSLongitudeRef", g[1] >= 0 ? "E" : "W");
                e.saveAttributes();
            }
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- tools

    /** One setting a slider and a drag on the photo can change. */
    private static final class Knob {
        final String name, unit;
        final float min, max, def;
        final Get g;
        Knob(String name, float min, float max, float def, String unit, Get g) { this.name = name; this.min = min; this.max = max; this.def = def; this.unit = unit; this.g = g; }
    }

    /** The tool's own settings, shown as chips with their values. */
    private List<Knob> knobs(String t) {
        List<Knob> k = new ArrayList<Knob>();
        if (t.equals("Light")) {
            k.add(new Knob("Exposure", -3, 3, 0, "ev", new Get() { public float get() { return params.exposure; } public void set(float v) { params.exposure = v; } }));
            k.add(new Knob("Contrast", -1, 1, 0, "%", new Get() { public float get() { return params.contrast; } public void set(float v) { params.contrast = v; } }));
            k.add(new Knob("Highlights", -1, 1, 0, "%", new Get() { public float get() { return params.highlights; } public void set(float v) { params.highlights = v; } }));
            k.add(new Knob("Shadows", -1, 1, 0, "%", new Get() { public float get() { return params.shadows; } public void set(float v) { params.shadows = v; } }));
            k.add(new Knob("Whites", -1, 1, 0, "%", new Get() { public float get() { return params.whites; } public void set(float v) { params.whites = v; } }));
            k.add(new Knob("Blacks", -1, 1, 0, "%", new Get() { public float get() { return params.blacks; } public void set(float v) { params.blacks = v; } }));
        } else if (t.equals("Colour")) {
            k.add(new Knob("Temperature", -1, 1, 0, "%", new Get() { public float get() { return params.temp; } public void set(float v) { params.temp = v; } }));
            k.add(new Knob("Tint", -1, 1, 0, "%", new Get() { public float get() { return params.tint; } public void set(float v) { params.tint = v; } }));
            k.add(new Knob("Vibrance", -1, 1, 0, "%", new Get() { public float get() { return params.vibrance; } public void set(float v) { params.vibrance = v; } }));
            k.add(new Knob("Saturation", -1, 1, 0, "%", new Get() { public float get() { return params.saturation; } public void set(float v) { params.saturation = v; } }));
        } else if (t.equals("Effects")) {
            k.add(new Knob("Clarity", -1, 1, 0, "%", new Get() { public float get() { return params.clarity; } public void set(float v) { params.clarity = v; } }));
            k.add(new Knob("Dehaze", -1, 1, 0, "%", new Get() { public float get() { return params.dehaze; } public void set(float v) { params.dehaze = v; } }));
            k.add(new Knob("Vignette", -1, 1, 0, "%", new Get() { public float get() { return params.vignette; } public void set(float v) { params.vignette = v; } }));
            k.add(new Knob("Grain", 0, 1, 0, "%", new Get() { public float get() { return params.grain; } public void set(float v) { params.grain = v; } }));
            k.add(new Knob("Sharpening", 0, 1, 0, "%", new Get() { public float get() { return params.sharpen; } public void set(float v) { params.sharpen = v; } }));
            k.add(new Knob("Noise reduction", 0, 1, 0, "%", new Get() { public float get() { return params.nrLum; } public void set(float v) { params.nrLum = v; } }));
            k.add(new Knob("Colour noise", 0, 1, 0, "%", new Get() { public float get() { return params.nrColor; } public void set(float v) { params.nrColor = v; } }));
        }
        return k;
    }

    /** Parts of a tool that need more than one slider. */
    private static String[] parts(String t) {
        if (t.equals("Light")) return UltraHdr.supported() ? new String[] { "Curve", "HDR" } : new String[] { "Curve" };
        if (t.equals("Colour")) return new String[] { "Mix", "Grading" };
        if (t.equals("Effects")) return new String[] { "Depth", "Larger" };
        return new String[0];
    }

    private List<Knob> mixKnobs() {
        final int b = band;
        String n = EditParams.BANDS[b];
        List<Knob> k = new ArrayList<Knob>();
        k.add(new Knob("Hue", -1, 1, 0, "%", new Get() { public float get() { return params.hsl[b * 3]; } public void set(float v) { params.hsl[b * 3] = v; } }));
        k.add(new Knob("Saturation", -1, 1, 0, "%", new Get() { public float get() { return params.hsl[b * 3 + 1]; } public void set(float v) { params.hsl[b * 3 + 1] = v; } }));
        k.add(new Knob("Luminance", -1, 1, 0, "%", new Get() { public float get() { return params.hsl[b * 3 + 2]; } public void set(float v) { params.hsl[b * 3 + 2] = v; } }));
        return k;
    }

    private List<Knob> gradingKnobs() {
        final int z = zone;
        List<Knob> k = new ArrayList<Knob>();
        k.add(new Knob("Hue", 0, 360, 0, "hue", new Get() { public float get() { return params.grade[z * 2]; } public void set(float v) { params.grade[z * 2] = v; } }));
        k.add(new Knob("Amount", 0, 1, 0, "%", new Get() { public float get() { return params.grade[z * 2 + 1]; } public void set(float v) { params.grade[z * 2 + 1] = v; } }));
        k.add(new Knob("Balance", -1, 1, 0, "%", new Get() { public float get() { return params.balance; } public void set(float v) { params.balance = v; } }));
        return k;
    }

    /** What a drag on the photo changes in the open tool and part. */
    private List<Knob> dragKnobs() {
        if (mode.equals("Mix")) return mixKnobs();
        if (mode.equals("Grading")) return gradingKnobs();
        if (mode.equals("Depth")) return depthKnobs();
        if (mode.equals("Larger")) return new ArrayList<Knob>();
        if (mode.equals("HDR")) return hdrKnobs();
        if (tab.equals("Looks") && params.look != null) {
            List<Knob> k = new ArrayList<Knob>();
            k.add(new Knob("Strength", 0, 1, 1, "%", new Get() { public float get() { return params.lookMix; } public void set(float v) { params.lookMix = v; } }));
            return k;
        }
        if (mode.equals("Curve")) return new ArrayList<Knob>();
        if (tab.equals("Masks") && activeMask >= 0 && activeMask < params.masks.size() && !maskGroup.equals("Area"))
            return maskKnobs(params.masks.get(activeMask), maskGroup);
        return knobs(tab);
    }

    private Knob current(List<Knob> ks) {
        for (Knob k : ks) if (k.name.equals(mode) || k.name.equals(sub)) return k;
        return ks.isEmpty() ? null : ks.get(0);
    }

    private void pick(Knob k) {
        for (Knob o : knobs(tab)) if (o.name.equals(k.name)) { mode = k.name; return; }
        sub = k.name;
    }

    /** After a setting moved: the photo, the chips, the slider; on release, Undo and the dots. */
    private void changed(Knob k, boolean done) {
        push();
        refreshChips();
        for (Slider s : sliders) if (s.label.equals(k.name)) s.setValue(k.g.get());
        if (done) remember();
    }

    private boolean sliderShows(Knob k) {
        for (Slider s : sliders) if (s.label.equals(k.name)) return true;
        return false;
    }

    /** A tool in the bar: opens it, or, when it's the open one, puts its controls away. */
    private void toolTapped(String t) {
        if (t.equals(tab)) { applyTool(); return; }
        if (tab.length() > 0) remember();
        openTool(t);
    }

    private void openTool(String t) {
        if (t.equals("Crop") && zoom != 1) setZoom(1, 0, 0);
        toolStart = params.copy();
        mode = t.equals("Looks") ? "Looks" : "";
        List<Knob> ks = knobs(t);
        if (!ks.isEmpty()) mode = ks.get(0).name;
        sub = "";
        showTool(t);
    }

    /** Cancel: the photo as it was when the tool opened. Undo can still bring the change back. */
    private void cancelTool() {
        if (toolStart != null && !same(toolStart, params)) {
            params = toolStart.copy();
            remember();
            closeTool();
            applyAll();
            return;
        }
        closeTool();
    }

    private void applyTool() {
        remember();
        closeTool();
    }

    private void closeTool() {
        toolStart = null;
        mode = sub = "";
        showTool("");
    }

    /** Builds the open tool's panel again, after a change made elsewhere. */
    private void refresh() {
        showTool(tab);
    }

    private void showTool(String t) {
        boolean wasMasks = "Masks".equals(tab);
        tab = t;
        showGlow();
        if (gl != null) gl.requestRender();
        if (wasMasks != t.equals("Masks") && !params.masks.isEmpty()) { repaintMasks(); push(); }
        boolean open = t.length() > 0;
        boolean opening = open && panel.getVisibility() != View.VISIBLE;
        panel.setVisibility(open ? View.VISIBLE : View.GONE);
        if (opening) { // the controls rise into the deck
            panel.setAlpha(0f);
            panel.setTranslationY(dp(16));
            panel.animate().alpha(1f).translationY(0).setDuration(200).setInterpolator(new android.view.animation.DecelerateInterpolator(2f)).start();
        }
        for (int i = 0; i < TOOLS.length; i++) { // the open tool lit in the bar
            boolean on = TOOLS[i].equals(t);
            toolIcons[i].setBackground(new Icon(TOOL_ICONS[i], on ? Ui.D.MARKER : Ui.D.TEXT));
            toolLabels[i].setTextColor(on ? Ui.D.MARKER : Ui.D.SECONDARY);
        }
        panel.removeAllViews();
        chipValues.clear();
        chipKnobs.clear();
        sliders.clear();
        hideHud.run();
        refreshTips();
        refreshDots();
        hintSaid = false;
        curveHost.setVisibility(View.GONE);
        if (!open) { endHint(); return; }
        LinearLayout col = Ui.column(a);
        col.setPadding(0, dp(4), 0, 0);
        List<Knob> ks = knobs(t);
        final String[] parts = parts(t);
        boolean inPart = false;
        for (String q : parts) inPart |= q.equals(mode);
        if (parts.length > 0) { // the tool's sections as tabs: Basic, then its parts
            String[] names = new String[parts.length + 1];
            names[0] = "Basic";
            System.arraycopy(parts, 0, names, 1, parts.length);
            final List<Knob> basic = ks;
            tabs(col, names, inPart ? mode : "Basic", new PickName() {
                public void pick(String n) { mode = n.equals("Basic") ? (basic.isEmpty() ? "" : basic.get(0).name) : n; sub = ""; refresh(); }
            });
        }
        if (!inPart && !ks.isEmpty() && !t.equals("Looks")) {
            knobs(col, ks, mode, new PickKnob() { public void pick(Knob k) { mode = k.name; } });
            if (!a.store.opt("editDragTold")) { // once: the photo itself is a slider, as in Snapseed
                a.store.setOpt("editDragTold", true);
                note(col, "Tip: drag sideways on the photo to change the setting, up or down to pick another. Hold to see the original.");
            }
            else if (t.equals("Light") && rawLight && !rawLightSaid && !hdrOn() && UltraHdr.supported()) { // once, where light is set
                rawLightSaid = true;
                note(col, "This RAW has more light in its sky and lights than a standard photo shows. To keep it: HDR, then HDR from RAW.");
            }
            if (mode.equals("Sharpening") || mode.startsWith("Noise") || mode.equals("Colour noise"))
                note(col, "Shows best at full size: Save applies it to every pixel.");
        } else if (mode.equals("Curve")) curvePanel(col);
        else if (mode.equals("Mix")) mixPanel(col);
        else if (mode.equals("Grading")) gradingPanel(col);
        else if (mode.equals("Depth")) depthPanel(col);
        else if (mode.equals("Larger")) largerPanel(col);
        else if (mode.equals("HDR")) hdrPanel(col);
        else if (t.equals("Looks")) looksPanel(col);
        else if (t.equals("Auto")) autoPanel(col);
        else if (t.equals("Crop")) cropPanel(col);
        else if (t.equals("Masks")) masksPanel(col);
        else if (t.equals("Erase")) erasePanel(col);
        panel.addView(col, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        if (!hintSaid) endHint();
    }

    /** A setting as a chip: its value over its name, lit when it's the one the slider changes. */
    private interface PickKnob { void pick(Knob k); }
    private PickKnob onPick; // inside a part: a chip picks the slider's setting there, not the tool's

    /** Chips for settings and one slider for the chosen one: how every part shows several settings. */
    private void knobs(LinearLayout col, List<Knob> ks, String chosen, final PickKnob pick) { knobs(col, ks, chosen, pick, null, null); }

    /** More chips on a setting strip: options before the settings, actions after them. */
    interface More { void add(LinearLayout row); }

    private void knobs(LinearLayout col, List<Knob> ks, String chosen, final PickKnob pick, More before, More after) {
        Knob cur = null;
        for (Knob k : ks) if (k.name.equals(chosen)) cur = k;
        if (cur == null && !ks.isEmpty()) cur = ks.get(0);
        if (ks.size() > 1 || before != null || after != null) {
            LinearLayout row = strip(col, "knobs");
            if (before != null) { before.add(row); if (!ks.isEmpty()) divider(row); }
            for (final Knob k : ks) knobChip(row, k, k == cur, new Runnable() { public void run() { pick.pick(k); refresh(); } });
            if (after != null) { if (!ks.isEmpty()) divider(row); after.add(row); }
        }
        if (cur != null) slider(col, cur);
    }

    /** A thin line between kinds of chips on one strip. */
    private void divider(LinearLayout row) {
        View v = new View(a);
        v.setBackgroundColor(Ui.D.LINE);
        LinearLayout.LayoutParams lp = Ui.lp(dp(1), dp(20));
        lp.leftMargin = dp(8);
        row.addView(v, lp);
    }

    /** A setting as a chip: its name, a dot when it's changed, lit when the ruler below is its. */
    private void knobChip(LinearLayout row, final Knob k, boolean on, final Runnable r) {
        TextView c = chipIn(row, k.name, on, r);
        chipValues.put(k.name, c);
        chipKnobs.put(k.name, k);
        refreshChip(k);
    }

    private void refreshChip(Knob k) {
        TextView v = chipValues.get(k.name);
        if (v == null) return;
        float val = k.g.get();
        boolean changed = Math.abs(val - k.def) > 1e-3;
        v.setTooltipText(k.name + " " + Slider.format(val, k.min, k.unit));
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(!changed ? 0 : v.isSelected() ? Ui.ON_MARKER : Ui.D.MARKER); // the space is kept: nothing moves when it shows
        dot.setBounds(0, 0, dp(6), dp(6));
        v.setCompoundDrawablesRelative(null, null, dot, null);
        v.setCompoundDrawablePadding(dp(6));
    }

    private final java.util.Map<String, Knob> chipKnobs = new java.util.HashMap<String, Knob>();

    private void refreshChips() {
        if (chipValues.isEmpty()) return;
        for (Knob k : chipKnobs.values()) refreshChip(k);
    }

    interface Get { float get(); void set(float v); }

    private void slider(LinearLayout col, final Knob k) {
        Slider s = new Slider(a, k.name, k.min, k.max, k.def, k.unit, k.g.get(), new Slider.Change() {
            public void changed(float v, boolean done) {
                k.g.set(v);
                push();
                refreshChips();
                if (done) remember();
            }
        });
        sliders.add(s);
        col.addView(s, Ui.lp(Ui.MATCH, dp(58)));
    }

    private void slider(LinearLayout col, String label, float min, float max, float def, String unit, final Get g) {
        slider(col, new Knob(label, min, max, def, unit, g));
    }

    private LinearLayout actions(LinearLayout col) {
        return strip(col, "actions" + col.getChildCount());
    }

    /** Something to do now, as a chip; the main one in yellow. */
    private TextView button(LinearLayout row, String label, boolean main, final Runnable r) {
        return chipIn(row, label, main, r);
    }

    // ---------------------------------------------------------------- tips

    /** One suggestion for this photo, with what it would change. */
    private boolean rawLight, rawLightSaid; // a RAW with bright parts worth HDR; said once

    private static final class Tip {
        final String text, action;
        final Runnable apply;
        Tip(String text, String action, Runnable apply) { this.text = text; this.action = action; this.apply = apply; }
    }

    /**
     * Looks at this photo's brightness, colour cast, contrast and straight lines, and suggests
     * the few changes that would help most, each one tap away.
     */
    private List<Tip> tipsFor() {
        List<Tip> out = new ArrayList<Tip>();
        if (small == null) return out;
        // measure the photo as it looks now, with this edit, and compare with what Auto would do
        ToneSim now = new ToneSim(small, linear);
        now.render(params);
        float med = now.pct(0.5f), p10 = now.pct(0.1f), spread = now.pct(0.95f) - now.pct(0.05f);
        float blown = linear ? now.blown() : now.blownByEdit();
        rawLight = linear && now.brightShare(0.9f) >= 0.02f; // skies, lights: what HDR from RAW keeps
        if (rawLight && !hdrOn() && UltraHdr.supported())
            out.add(new Tip("This RAW holds more light in its bright parts than a standard photo can show. HDR from RAW keeps it for HDR screens.", "HDR from RAW",
                    new Runnable() { public void run() { params.hdr = 1; showHdr(); } }));
        final EditParams auto = autoBase;
        if (blown > 0.02f && auto.highlights < params.highlights - 0.1f)
            out.add(new Tip("Bright parts are losing detail (" + Math.round(blown * 100) + "% of the photo). Pull the highlights down.",
                    "Highlights " + signed(auto.highlights * 100), new Runnable() { public void run() { params.highlights = auto.highlights; } }));
        if (med < 0.28f && auto.exposure > params.exposure + 0.2f)
            out.add(new Tip("The photo is dark overall.", String.format(Locale.US, "Exposure +%.1f", auto.exposure),
                    new Runnable() { public void run() { params.exposure = auto.exposure; if (auto.highlights < params.highlights) params.highlights = auto.highlights; } }));
        else if (med > 0.72f && auto.exposure < params.exposure - 0.2f)
            out.add(new Tip("The photo is bright overall.", String.format(Locale.US, "Exposure %.1f", auto.exposure),
                    new Runnable() { public void run() { params.exposure = auto.exposure; } }));
        if (p10 < 0.06f && auto.shadows > params.shadows + 0.1f)
            out.add(new Tip("The shadows are deep. Lifting them shows what's in there.", "Shadows " + signed(auto.shadows * 100),
                    new Runnable() { public void run() { params.shadows = auto.shadows; } }));
        if (spread < 0.45f && params.contrast < 0.1f)
            out.add(new Tip("The light is flat, so the photo looks a little grey.", "Contrast +20, Clarity +15",
                    new Runnable() { public void run() { params.contrast = 0.2f; params.clarity = Math.max(params.clarity, 0.15f); } }));
        float dt = auto.temp - params.temp, di = auto.tint - params.tint;
        if (Math.abs(dt) > 0.15f || Math.abs(di) > 0.12f) {
            // Auto warms a photo that is too blue, and takes green out of one that is too green
            String cast = Math.abs(dt) >= Math.abs(di) * 1.4f ? (dt > 0 ? "blue" : "yellow-orange") : (di > 0 ? "green" : "magenta");
            out.add(new Tip("There's a " + cast + " cast. Neutral white balance takes it out (keep it if it's the mood you want).", "Fix white balance",
                    new Runnable() { public void run() { params.temp = auto.temp; params.tint = auto.tint; } }));
        }
        if (now.meanSat() < 0.15f && now.meanSat() > 0.03f && params.vibrance < 0.2f)
            out.add(new Tip("Colours are muted. Vibrance lifts the dull colours and leaves skin alone.", "Vibrance +30",
                    new Runnable() { public void run() { params.vibrance = 0.3f; } }));
        final float tilt = AutoEdit.straighten(rotatedSmall(), thumbBase.getWidth(), thumbBase.getHeight());
        if (Math.abs(tilt) >= 0.5f && Math.abs(params.angle - tilt) > 0.3f)
            out.add(new Tip(String.format(Locale.US, "The horizon leans %.1f°.", Math.abs(tilt)), "Straighten",
                    new Runnable() { public void run() { params.angle = tilt; } }));
        if (params.look == null) {
            final List<Looks.Look> sug = Looks.suggest(a, small, smallW, smallH, 2);
            if (!sug.isEmpty()) {
                final Looks.Look l = sug.get(0);
                Looks.ensure(a, l);
                out.add(new Tip("A look that suits this photo: " + l.name + ". " + l.description, "Try " + l.name,
                        new Runnable() { public void run() { params.look = l.name; params.lookMix = 0.8f; applyLook(); } }));
            }
        }
        return out;
    }

    private static String signed(float v) {
        int i = Math.round(v);
        return i > 0 ? "+" + i : i < 0 ? "\u2212" + (-i) : "0";
    }

    private int[] rotatedSmall() {
        int w = thumbBase.getWidth(), h = thumbBase.getHeight();
        int[] px = new int[w * h];
        thumbBase.getPixels(px, 0, w, 0, 0, w, h);
        return px;
    }

    private void refreshTips() {
        if (tipsChip == null) return;
        int n = tips.size();
        tipsChip.setText(n == 1 ? "1 tip for this photo" : n + " tips for this photo");
        tipsChip.setVisibility(n > 0 && tab.length() == 0 && small != null ? View.VISIBLE : View.GONE);
    }

    /** The tips as a sheet over the photo; each one is a tap away. */
    private void showTips() {
        final Sheet s = new Sheet(a);
        s.title("Tips for this photo", tips.size() > 1 ? "Apply all" : null, new Runnable() {
            public void run() { for (Tip t : tips) t.apply.run(); tipsApplied(); s.dismiss(); }
        });
        for (final Tip t : tips) {
            s.action(Icon.TIPS, t.text, t.action, Ui.TEXT, new Runnable() {
                public void run() { t.apply.run(); tipsApplied(); s.dismiss(); }
            });
        }
        s.show();
    }

    private void tipsApplied() {
        push();
        remember();
        tips = tipsFor();
        refresh();
    }

    // ---------------------------------------------------------------- auto, crop

    private void autoPanel(LinearLayout col) {
        final int n = AutoEdit.learned(a.store);
        note(col, n >= 3 ? "Auto sets light and colour from this photo. Match my style does it the way you edit photos like it (learned from " + n + " of your edits, on this phone)."
                : "Auto sets light and colour from this photo. Match my style learns how you edit: it's ready after a few edits.");
        LinearLayout r = strip(col, "auto");
        button(r, "Auto edit", n < 3, new Runnable() {
            public void run() {
                AutoEdit.apply(params, small, linear);
                AutoEdit.applyLearned(a.store, params, small);
                push(); remember(); refresh();
            }
        });
        if (n >= 3)
            button(r, "Match my style", true, new Runnable() {
                public void run() {
                    int k = AutoEdit.applyStyle(a.store, params, small, linear);
                    applyLook(); push(); remember(); refresh();
                    a.toast(k > 0 ? "Edited the way you edit photos like this one" : "Auto edit applied");
                }
            });
        divider(r);
        button(r, "Straighten", false, new Runnable() {
            public void run() {
                float t = AutoEdit.straighten(rotatedSmall(), thumbBase.getWidth(), thumbBase.getHeight());
                if (t == 0) { a.toast("No clear horizon or verticals to level by"); return; }
                params.angle = t; push(); remember();
                a.toast(String.format(Locale.US, "Turned %.1f\u00b0", t));
            }
        });
        button(r, "Suggest a look", false, new Runnable() {
            public void run() {
                List<Looks.Look> s = Looks.suggest(a, small, smallW, smallH, 1);
                if (s.isEmpty()) return;
                params.look = s.get(0).name; params.lookMix = 0.8f; applyLook(); push(); remember();
                a.toast("Look: " + params.look);
            }
        });
        button(r, "Back to original", false, new Runnable() { public void run() { revert(); } });
    }

    private void cropPanel(LinearLayout col) {
        LinearLayout row = strip(col, "aspect");
        for (final String asp : EditParams.ASPECTS)
            toggle(row, asp, asp.equals(params.aspect), new Runnable() { public void run() { params.aspect = asp; params.panX = params.panY = 0; suggestion = 0; push(); remember(); refresh(); } });
        List<Knob> ks = new ArrayList<Knob>();
        ks.add(new Knob("Straighten", -15, 15, 0, "\u00b0", new Get() { public float get() { return params.angle; } public void set(float v) { params.angle = v; } }));
        ks.add(new Knob("Zoom", 1, 3, 1, "\u00d7", new Get() { public float get() { return params.zoom; } public void set(float v) { params.zoom = v; } }));
        knobs(col, ks, sub, new PickKnob() { public void pick(Knob k) { sub = k.name; } }, null, new More() {
            public void add(LinearLayout r) {
                chipIn(r, "Rotate", false, new Runnable() { public void run() { params.quarter = (params.quarter + 1) % 4; suggestions.clear(); suggestion = 0; push(); remember(); } });
                toggle(r, "Mirror", params.flip, new Runnable() { public void run() { params.flip = !params.flip; push(); remember(); refresh(); } });
                chipIn(r, "Level", false, new Runnable() {
                    public void run() {
                        float t = AutoEdit.straighten(rotatedSmall(), thumbBase.getWidth(), thumbBase.getHeight());
                        if (t == 0) { a.toast("No clear horizon or verticals to level by"); return; }
                        params.angle = t; suggestions.clear(); suggestion = 0; push(); remember(); refresh();
                    }
                });
                chipIn(r, suggestion > 0 ? "Next suggestion" : "Suggest a crop", false, new Runnable() { public void run() { suggestCrop(); } });
                chipIn(r, "Grid", false, new Runnable() { public void run() { chooseGrid(); } });
            }
        });
        note(col, suggestion > 0 ? "Suggestion " + suggestion + " of " + suggestions.size() + ". Drag the photo to move the crop."
                : "Drag the photo to move the crop.");
    }

    private List<Framing.Crop> suggestions = new ArrayList<Framing.Crop>();
    private int suggestion; // which one is on the photo, from 1; 0 none

    /** Suggest: the first time works out the best crops, then each tap shows the next. */
    private void suggestCrop() {
        if (!suggestions.isEmpty()) {
            showSuggestion(suggestion % suggestions.size());
            return;
        }
        status.setText("Looking for the best crops");
        status.setVisibility(View.VISIBLE);
        final EditParams now = params.copy();
        final int sw = engine.sourceWidth(), sh = engine.sourceHeight();
        AI_WORK.execute(new Runnable() {
            public void run() {
                List<Framing.Crop> got = new ArrayList<Framing.Crop>();
                try {
                    // with whichever models are on the phone: none are downloaded for this
                    byte[] scene = null;
                    float[] faces = null;
                    if (Ai.have(a, Ai.SKY)) try { scene = finder().scene(); } catch (Throwable t) { android.util.Log.w("AlphaLink", "framing scene", t); }
                    if (Ai.have(a, Ai.FACES)) try {
                        float[] f = finder().faces();
                        float k = smallW / (float) finder().w;
                        for (int i = 0; i < f.length; i++) f[i] *= k;
                        faces = f;
                    } catch (Throwable t) { android.util.Log.w("AlphaLink", "framing faces", t); }
                    float[] m = Framing.interest(linear ? segPixels(Bitmap.createScaledBitmap(display(segSource), smallW, smallH, true)) : small, smallW, smallH, scene, depth518, faces);
                    got = Framing.suggest(m, smallW, smallH, now, sw, sh);
                } catch (Throwable t) { android.util.Log.w("AlphaLink", "framing", t); }
                final List<Framing.Crop> r = got;
                ui.post(new Runnable() {
                    public void run() {
                        status.setVisibility(View.GONE);
                        if (r.isEmpty()) { a.toast("No crop that's clearly better"); return; }
                        suggestions = r;
                        showSuggestion(0);
                    }
                });
            }
        });
    }

    private void showSuggestion(int i) {
        Framing.Crop c = suggestions.get(i);
        params.aspect = c.aspect; params.zoom = c.zoom; params.panX = c.panX; params.panY = c.panY;
        suggestion = i + 1;
        push(); remember(); refresh();
    }

    // ---------------------------------------------------------------- looks

    private static final String[] LOOK_GROUPS = { "For this photo", "Favourites", "Recent", "Film", "B&W", "Cinematic", "Warm", "Moody", "Presets" };
    private String lookGroup = "For this photo";
    private boolean strengthOpen;

    private List<Looks.Look> lookGroup(String g) {
        if (g.equals("For this photo")) return small == null ? new ArrayList<Looks.Look>() : Looks.suggest(a, small, smallW, smallH, 8);
        if (g.equals("Favourites")) return Looks.listed(a, a.store.str("favLooks"));
        if (g.equals("Recent")) return Looks.listed(a, a.store.str("recentLooks"));
        return Looks.inCategory(a, g.equals("B&W") ? "Black and white" : g);
    }

    /**
     * Looks as previews on this photo, in groups. Tap one to try it; tap it again for its
     * strength. Long-press for a favourite. With the S Pen, hovering a look shows it on the photo.
     */
    private void looksPanel(LinearLayout col) {
        LinearLayout groups = strip(col, "groups");
        chipIn(groups, lookGroup + "  \u25be", false, new Runnable() { // the groups as a list, not a row to scroll
            public void run() {
                Page.choose(a, "Looks", LOOK_GROUPS, null, new Page.Pick() { public void picked(int w) { lookGroup = LOOK_GROUPS[w]; refresh(); } });
            }
        });
        chipIn(groups, "Browse all", false, new Runnable() { public void run() { browseLooks(); } });
        chipIn(groups, "From a picture", false, new Runnable() { public void run() { lookFromPicture(); } });
        if (lookGroup.equals("Presets")) { presetsPanel(col); return; }
        // a carousel, as in Samsung's editor: the look in the middle is on the photo; drag to go
        // through them, tap the middle one to set its strength
        List<Looks.Look> inGroup = lookGroup(lookGroup);
        final List<Looks.Look> items = new ArrayList<Looks.Look>();
        items.add(null);
        items.addAll(inGroup.subList(0, Math.min(60, inGroup.size())));
        Looks.Look cur = Looks.get(a, params.look);
        if (cur != null && !items.contains(cur)) items.add(1, cur); // the one you have stays at hand
        final TextView name = Ui.text(a, 13.5f, Ui.D.TEXT, true);
        name.setGravity(Gravity.CENTER);
        name.setText(cur == null ? "No look" : cur.name);
        name.setPadding(0, dp(4), 0, dp(6));
        col.addView(name, Ui.lp(Ui.MATCH, Ui.WRAP));
        final int itemW = dp(76), step = dp(86);
        final int side = Math.max(0, (a.getResources().getDisplayMetrics().widthPixels - dp(32) - itemW) / 2);
        final int[] centered = { Math.max(0, items.indexOf(cur)) };
        final boolean[] settling = { true };
        final Runnable[] snap = { null };
        final HorizontalScrollView hs = new HorizontalScrollView(a) {
            @Override
            protected void onScrollChanged(int l, int t, int ol, int ot) {
                super.onScrollChanged(l, t, ol, ot);
                if (settling[0]) return;
                int i = Math.max(0, Math.min(items.size() - 1, Math.round(l / (float) step)));
                if (i == centered[0]) return;
                centered[0] = i;
                performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                Looks.Look L = items.get(i);
                name.setText(L == null ? "No look" : L.name);
                params.look = L == null ? null : L.name;
                if (params.lookMix == 0) params.lookMix = 1;
                strengthOpen = false;
                applyLook();
                push();
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                boolean r = super.onTouchEvent(e);
                int act = e.getActionMasked();
                if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) { removeCallbacks(snap[0]); postDelayed(snap[0], 70); }
                return r;
            }
        };
        hs.setHorizontalScrollBarEnabled(false);
        final Runnable settle = new Runnable() { public void run() { remember(); refresh(); } };
        snap[0] = new Runnable() { // once a fling stops: put the nearest look in the middle and keep it
            int last = Integer.MIN_VALUE;
            public void run() {
                int x = hs.getScrollX();
                if (x != last) { last = x; hs.postDelayed(this, 70); return; }
                last = Integer.MIN_VALUE;
                int target = centered[0] * step;
                if (x != target) { hs.smoothScrollTo(target, 0); hs.postDelayed(settle, 260); }
                else settle.run();
            }
        };
        final LinearLayout strip = Ui.row(a);
        strip.setPadding(side, dp(2), side - dp(10), dp(4));
        hs.addView(strip);
        col.addView(hs);
        for (Looks.Look l : items) strip.addView(lookCard(l));
        hs.post(new Runnable() { public void run() { hs.scrollTo(centered[0] * step, 0); settling[0] = false; } });
        if (inGroup.isEmpty())
            note(col, lookGroup.equals("Favourites") ? "Long-press a look to keep it here." : lookGroup.equals("Recent") ? "Looks you use show up here." : "Nothing here yet.");
        if (cur != null && strengthOpen)
            slider(col, "Strength", 0, 1, 1, "%", new Get() { public float get() { return params.lookMix; } public void set(float v) { params.lookMix = v; } });
        else if (cur != null) note(col, "Tap it for its strength, or drag across the photo.");
    }

    private void browseLooks() {
        new LooksPage(a, params.look, new LooksPage.Chosen() {
            public void chose(String name) { params.look = name; if (params.lookMix == 0) params.lookMix = 1; strengthOpen = false; applyLook(); push(); remember(); refresh(); }
        }, thumbBase == null ? null : new LooksPage.Thumbs() {
            public Bitmap thumb(Looks.Look l) { return lookThumb(l); }
        }).show();
    }

    private View lookCard(final Looks.Look l) {
        LinearLayout c = Ui.column(a);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout frame = new FrameLayout(a);
        final ImageView iv = new ImageView(a);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        boolean on = l == null ? params.look == null : l.name.equals(params.look);
        iv.setBackground(Ui.round(on ? Ui.MARKER_FILL : Ui.D.SURFACE_2, dp(12)));
        iv.setPadding(dp(3), dp(3), dp(3), dp(3));
        iv.setClipToOutline(true);
        frame.addView(iv, new FrameLayout.LayoutParams(dp(76), dp(76)));
        final View heart = new View(a);
        heart.setBackground(new Icon(Icon.HEART_FILLED, Ui.D.MARKER));
        heart.setVisibility(l != null && Looks.isFavourite(a.store, l.name) ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP | Gravity.END);
        hl.setMargins(0, dp(6), dp(6), 0);
        frame.addView(heart, hl);
        if (on && l != null) { // the one on the photo: tap it to set its strength
            View adj = new View(a);
            adj.setBackground(new Icon(Icon.ADJUST, 0xFFFFFFFF));
            FrameLayout.LayoutParams al = new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER);
            View dim = new View(a);
            dim.setBackground(Ui.round(0x66000000, dp(12)));
            frame.addView(dim, new FrameLayout.LayoutParams(dp(76), dp(76)));
            frame.addView(adj, al);
        }
        c.addView(frame, Ui.lp(dp(76), dp(76)));
        TextView t = Ui.text(a, 11.5f, on ? Ui.D.MARKER : Ui.D.TEXT, on);
        t.setText(l == null ? "None" : l.name);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setMaxWidth(dp(80));
        t.setPadding(0, dp(4), 0, 0);
        c.addView(t);
        LinearLayout.LayoutParams lp = Ui.lp(Ui.WRAP, Ui.WRAP);
        lp.rightMargin = dp(10);
        c.setLayoutParams(lp);
        c.setTooltipText(l == null ? "No look" : l.name);
        if (thumbBase != null) {
            new Thread(new Runnable() {
                public void run() {
                    final Bitmap b = lookThumb(l);
                    ui.post(new Runnable() { public void run() { iv.setImageBitmap(b); } });
                }
            }).start();
        }
        c.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String name = l == null ? null : l.name;
                boolean again = name != null && name.equals(params.look);
                if (again) { strengthOpen = !strengthOpen; refresh(); return; }
                params.look = name;
                if (params.lookMix == 0) params.lookMix = 1;
                strengthOpen = false;
                applyLook(); push(); remember(); refresh();
            }
        });
        Ui.haptic(c);
        if (l != null) c.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                boolean fav = Looks.toggleFavourite(a.store, l.name);
                heart.setVisibility(fav ? View.VISIBLE : View.GONE);
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                a.toast(fav ? l.name + " is in Favourites" : l.name + " left Favourites");
                return true;
            }
        });
        // S Pen: hovering a look shows it on the photo; moving away puts yours back
        c.setOnHoverListener(new View.OnHoverListener() {
            public boolean onHover(View v, MotionEvent e) {
                if (e.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) return false;
                if (e.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER) previewLook(l);
                else if (e.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) endPreview();
                return false;
            }
        });
        return c;
    }

    private void previewLook(Looks.Look l) {
        EditParams q = params.copy();
        q.look = l == null ? null : l.name;
        if (l != null) {
            Looks.ensure(a, l);
            if (q.lookMix == 0 || !l.name.equals(params.look)) q.lookMix = 1;
        }
        engine.setLut(l == null ? null : l.rgba);
        engine.setParams(q);
        gl.requestRender();
    }

    private void endPreview() {
        Looks.Look cur = Looks.get(a, params.look);
        engine.setLut(cur == null ? null : cur.rgba);
        push();
    }

    private final java.util.Map<String, Bitmap> lookThumbs = new java.util.HashMap<String, Bitmap>();

    private Bitmap lookThumb(Looks.Look l) {
        String k = l == null ? "" : l.name;
        synchronized (lookThumbs) { if (lookThumbs.containsKey(k)) return lookThumbs.get(k); }
        int w = thumbBase.getWidth(), h = thumbBase.getHeight();
        float sc = 128f / Math.min(w, h);
        Bitmap s = Bitmap.createScaledBitmap(thumbBase, Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc)), true);
        if (l != null) {
            Looks.ensure(a, l);
            int[] px = new int[s.getWidth() * s.getHeight()];
            s.getPixels(px, 0, s.getWidth(), 0, 0, s.getWidth(), s.getHeight());
            px = Looks.preview(l, px);
            s = Bitmap.createBitmap(px, s.getWidth(), s.getHeight(), Bitmap.Config.ARGB_8888);
        }
        synchronized (lookThumbs) { lookThumbs.put(k, s); }
        return s;
    }

    // ---------------------------------------------------------------- presets

    static final String[][] BUILT_IN = {
            { "Natural", "{\"contrast\":0.1,\"vibrance\":0.15,\"clarity\":0.05}" },
            { "Punchy", "{\"contrast\":0.35,\"vibrance\":0.3,\"clarity\":0.25,\"blacks\":0.1}" },
            { "Soft", "{\"contrast\":-0.15,\"highlights\":-0.3,\"shadows\":0.3,\"clarity\":-0.2}" },
            { "Moody", "{\"exposure\":-0.3,\"contrast\":0.25,\"saturation\":-0.25,\"vignette\":-0.35,\"look\":\"Moody\",\"lookMix\":0.7}" },
            { "Bright and airy", "{\"exposure\":0.4,\"shadows\":0.4,\"contrast\":-0.15,\"look\":\"Airy\",\"lookMix\":0.7}" },
            { "Classic B&W", "{\"contrast\":0.3,\"clarity\":0.2,\"look\":\"Mono Contrast\",\"lookMix\":1}" },
    };

    private void presetsPanel(LinearLayout col) {
        note(col, "Presets set light, colour, effects and the look. Crop stays as it is.");
        final LinearLayout row = strip(col, "presets");
        final List<String[]> all = new ArrayList<String[]>();
        for (String[] b : BUILT_IN) all.add(new String[] { b[0], b[1], "" });
        try {
            JSONArray u = new JSONArray(a.store.str("presets") == null ? "[]" : a.store.str("presets"));
            for (int i = 0; i < u.length(); i++) all.add(new String[] { u.getJSONObject(i).getString("name"), u.getJSONObject(i).getString("params"), "mine" });
        } catch (Exception ignored) {}
        int shown = all.size() <= 12 ? all.size() : 11; // the rest in a list
        for (int i = 0; i < shown; i++) presetChip(row, all.get(i)[0], all.get(i)[1], all.get(i)[2].length() > 0);
        if (shown < all.size())
            chipIn(row, "More \u2026", false, new Runnable() {
                public void run() {
                    String[] names = new String[all.size()];
                    for (int i = 0; i < names.length; i++) names[i] = all.get(i)[0];
                    Page.choose(a, "Presets", names, null, new Page.Pick() {
                        public void picked(int w) {
                            try { EditParams pr = EditParams.of(new JSONObject(all.get(w)[1])); params.copyLookFrom(pr); applyLook(); push(); remember(); refresh(); } catch (Exception ignored) {}
                        }
                    });
                }
            });
        LinearLayout r = actions(col);
        button(r, "Save as preset", false, new Runnable() { public void run() { savePreset(); } });
        button(r, "Copy edits", false, new Runnable() {
            public void run() {
                try { a.store.setStr("clipboardEdit", params.json().toString()); a.toast("Copied. Paste them in another photo's editor"); } catch (Exception ignored) {}
            }
        });
        if (a.store.str("clipboardEdit") != null)
            button(r, "Paste", false, new Runnable() {
                public void run() {
                    try { params.copyLookFrom(EditParams.of(new JSONObject(a.store.str("clipboardEdit")))); applyLook(); push(); remember(); } catch (Exception ignored) {}
                }
            });
    }

    private void presetChip(android.view.ViewGroup row, final String name, final String json, final boolean mine) {
        TextView c = chipIn(row, name, false, new Runnable() { public void run() {} });
        c.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    EditParams p2 = EditParams.of(new JSONObject(json));
                    params.copyLookFrom(p2);
                    applyLook(); push(); remember();
                } catch (Exception ignored) {}
            }
        });
        if (mine) c.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                Page.ask(a, "Delete the preset " + name + "?", null, "Delete", true, new Runnable() {
                    public void run() { removePreset(name); refresh(); }
                }, "Cancel", null);
                return true;
            }
        });
    }

    private void savePreset() {
        Page.choose(a, "Save as preset", new String[] { "Name it after this photo (" + p.base + ")", "Name it by date" }, null, new Page.Pick() {
            public void picked(int w) {
                String name = w == 0 ? p.base : new java.text.SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(new java.util.Date());
                try {
                    JSONArray u = new JSONArray(a.store.str("presets") == null ? "[]" : a.store.str("presets"));
                    JSONObject o = new JSONObject();
                    EditParams only = new EditParams();
                    only.copyLookFrom(params);
                    o.put("name", name);
                    o.put("params", only.json().toString());
                    u.put(o);
                    a.store.setStr("presets", u.toString());
                    a.toast("Saved the preset " + name + ". Long-press it to delete");
                    refresh();
                } catch (Exception ignored) {}
            }
        });
    }

    private void removePreset(String name) {
        try {
            JSONArray u = new JSONArray(a.store.str("presets")), out = new JSONArray();
            for (int i = 0; i < u.length(); i++) if (!u.getJSONObject(i).getString("name").equals(name)) out.put(u.get(i));
            a.store.setStr("presets", out.toString());
        } catch (Exception ignored) {}
    }

    /** What to do next, in a line over the photo (the deck stays small). */
    private void note(LinearLayout col, String text) {
        showHint(text);
    }

    // ---------------------------------------------------------------- the deck's parts
    //
    // A tool's controls, top to bottom: its sections as tabs (when it has some), a strip of chips
    // that slides sideways (its settings, or choices), and the ruler for the chosen setting. One
    // thing lit in yellow at a time; either/or options are a light pill. What to do next shows
    // over the photo for a moment, not in the deck.

    /** A compact chip: yellow when it's the chosen one. */
    private TextView chipIn(android.view.ViewGroup row, String label, boolean on, final Runnable r) {
        TextView c = Ui.text(a, 13.5f, on ? Ui.D.ON_MARKER : Ui.D.TEXT, true);
        c.setText(label);
        c.setMaxLines(1); // not setSingleLine: in a sliding strip that draws the text off to the side
        c.setGravity(Gravity.CENTER);
        c.setMinHeight(dp(36));
        c.setMinimumHeight(dp(36));
        c.setPadding(dp(14), 0, dp(14), 0);
        c.setSelected(on);
        Ui.press(c, Ui.round(on ? Ui.MARKER_FILL : Ui.D.SURFACE_2, dp(18)), on ? 0x33000000 : Ui.alpha(Ui.D.TEXT, 0.12f));
        c.setClickable(true);
        c.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        Ui.haptic(c);
        addChip(row, c);
        return c;
    }

    /** An on/off or either/or option: a light pill when on, so the yellow stays for the setting being changed. */
    private TextView toggle(android.view.ViewGroup row, String label, boolean on, final Runnable r) {
        TextView c = chipIn(row, label, false, r);
        c.setTag(on);
        if (on) {
            c.setTextColor(Ui.D.PANEL);
            Ui.press(c, Ui.round(Ui.D.TEXT, dp(18)), 0x33000000);
        }
        return c;
    }

    private void addChip(android.view.ViewGroup row, View c) {
        if (row instanceof Ui.Chips) { row.addView(c); return; }
        LinearLayout.LayoutParams lp = Ui.lp(Ui.WRAP, dp(36));
        if (row.getChildCount() > 0) lp.leftMargin = dp(8);
        row.addView(c, lp);
    }

    private final java.util.Map<String, Integer> stripScroll = new java.util.HashMap<String, Integer>();

    /**
     * A row of chips that slides sideways when they don't fit, as in the big editors. It keeps
     * where it was slid to when the panel is built again, and brings the chosen chip into view.
     */
    private LinearLayout strip(LinearLayout col, String key) {
        final HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setHorizontalFadingEdgeEnabled(true);
        hs.setFadingEdgeLength(dp(20));
        final LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(4), dp(12), dp(4));
        hs.addView(row);
        col.addView(hs, Ui.lp(Ui.MATCH, Ui.WRAP));
        final String k = tab + "/" + mode + "/" + key;
        final Integer at = stripScroll.get(k);
        hs.post(new Runnable() {
            public void run() {
                int x = at == null ? 0 : at;
                View chosen = null; // the chosen one in view: the yellow one first, else a lit option
                for (int i = 0; i < row.getChildCount() && chosen == null; i++) if (row.getChildAt(i).isSelected()) chosen = row.getChildAt(i);
                for (int i = 0; i < row.getChildCount() && chosen == null; i++) if (Boolean.TRUE.equals(row.getChildAt(i).getTag())) chosen = row.getChildAt(i);
                for (View c = chosen; c != null; c = null) {
                    if (c.getRight() + dp(12) > x + hs.getWidth()) x = c.getRight() + dp(12) - hs.getWidth();
                    if (c.getLeft() - dp(12) < x) x = Math.max(0, c.getLeft() - dp(12));
                    break;
                }
                hs.scrollTo(x, 0);
                hs.setOnScrollChangeListener(new View.OnScrollChangeListener() {
                    public void onScrollChange(View v, int sx, int sy, int ox, int oy) { stripScroll.put(k, sx); }
                });
            }
        });
        return row;
    }

    interface PickName { void pick(String n); }

    /** A tool's sections as text tabs, the open one underlined in yellow. */
    private void tabs(LinearLayout col, String[] names, String on, final PickName p) {
        LinearLayout row = Ui.row(a);
        row.setPadding(dp(8), 0, dp(8), 0);
        for (final String n : names) {
            boolean sel = n.equals(on);
            TextView t = Ui.text(a, 13.5f, sel ? Ui.D.TEXT : Ui.D.SECONDARY, true);
            t.setText(n);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(12), 0, dp(12), 0);
            if (sel) t.setBackground(new android.graphics.drawable.Drawable() {
                final Paint u = new Paint(Paint.ANTI_ALIAS_FLAG);
                public void draw(Canvas c) {
                    android.graphics.Rect b = getBounds();
                    u.setColor(Ui.MARKER_FILL);
                    float w = Math.min(dp(22), b.width() - dp(16)), cx = b.exactCenterX();
                    c.drawRoundRect(new android.graphics.RectF(cx - w / 2, b.bottom - dp(4), cx + w / 2, b.bottom - dp(1)), dp(2), dp(2), u);
                }
                public void setAlpha(int x) {}
                public void setColorFilter(android.graphics.ColorFilter f) {}
                public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
            });
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { p.pick(n); } });
            Ui.haptic(t);
            row.addView(t, Ui.lp(Ui.WRAP, dp(38)));
        }
        col.addView(row, Ui.lp(Ui.MATCH, dp(38)));
    }

    // what to do next, over the photo: shown when it changes, gone after a few seconds or a tap

    private String hintText;
    private boolean hintSaid;
    private final Runnable fadeHint = new Runnable() {
        public void run() { hint.animate().alpha(0f).setDuration(250).withEndAction(new Runnable() { public void run() { hint.setVisibility(View.GONE); } }).start(); }
    };

    private void showHint(String text) {
        hintSaid = true;
        if (text.equals(hintText)) return; // said already: not again on every rebuild
        hintText = text;
        ui.removeCallbacks(fadeHint);
        hint.animate().cancel();
        hint.setText(text);
        hint.setAlpha(0f);
        hint.setVisibility(View.VISIBLE);
        hint.animate().alpha(1f).setDuration(180).start();
        ui.postDelayed(fadeHint, Math.max(3500, Math.min(8000, text.length() * 60)));
    }

    /** Nothing to say in this panel: an earlier hint goes. */
    private void endHint() {
        hintText = null;
        ui.removeCallbacks(fadeHint);
        if (hint.getVisibility() == View.VISIBLE) fadeHint.run();
    }

    /** Chips that wrap onto more lines when they don't fit: nothing in the editor's panel scrolls. */
    private android.view.ViewGroup chipRow(LinearLayout col) {
        Ui.Chips row = new Ui.Chips(a, dp(8));
        row.setPadding(0, dp(2), 0, dp(8));
        col.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP));
        return row;
    }

    // ---------------------------------------------------------------- curve

    private int curveChannel;

    private void applyCurve() {
        engine.setCurve(params.hasCurve() ? Curves.rgba(params.curves) : null);
    }

    private void curvePanel(LinearLayout col) {
        LinearLayout row = strip(col, "channels");
        String[] names = { "All", "Red", "Green", "Blue" };
        for (int i = 0; i < 4; i++) {
            final int k = i;
            toggle(row, names[i], curveChannel == i, new Runnable() { public void run() { curveChannel = k; refresh(); } });
        }
        divider(row);
        chipIn(row, "Reset", false, new Runnable() {
            public void run() { params.curves[curveChannel] = new float[0]; applyCurve(); push(); remember(); refresh(); }
        });
        // the curve over the photo itself, as large as fits: the deck stays small
        curveHost.removeAllViews();
        int side = Math.min(curveHost.getWidth(), curveHost.getHeight()) - dp(40);
        if (side < dp(120)) side = Math.min(a.getResources().getDisplayMetrics().widthPixels - dp(40), dp(320));
        curveHost.addView(new CurveView(), new FrameLayout.LayoutParams(side, side, Gravity.CENTER));
        curveHost.setVisibility(View.VISIBLE);
        note(col, "Drag the curve. Tap it to add a point, double-tap a point to remove it.");
    }

    /** The curve: tap to add a point, drag to move it, double-tap a point to remove it. */
    private final class CurveView extends View {
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG), hist = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int dragging = -1;
        private long lastTap;
        private final float[] histo = new float[64];

        CurveView() {
            super(a);
            grid.setColor(0x40FFFFFF);
            grid.setStrokeWidth(1);
            setBackground(Ui.round(0x99000000, dp(16)));
            int[] colors = { 0xFFFFFFFF, 0xFFFF6A5C, 0xFF4FD16A, 0xFF5C9DFF };
            line.setColor(colors[curveChannel]);
            line.setStrokeWidth(dp(2));
            line.setStyle(Paint.Style.STROKE);
            dot.setColor(Ui.MARKER_FILL);
            hist.setColor(0x33FFFFFF);
            if (small != null) {
                for (int q : small) {
                    int r = q >> 16 & 0xFF, g = q >> 8 & 0xFF, b = q & 0xFF;
                    int v = curveChannel == 1 ? r : curveChannel == 2 ? g : curveChannel == 3 ? b : (int) (0.2126f * r + 0.7152f * g + 0.0722f * b);
                    histo[Math.min(63, v / 4)]++;
                }
                float mx = 1;
                for (float h : histo) mx = Math.max(mx, h);
                for (int i = 0; i < 64; i++) histo[i] /= mx;
            }
        }

        private float pad() { return dp(12); }
        private float px(float x) { return pad() + x * (getWidth() - 2 * pad()); }
        private float py(float y) { return getHeight() - pad() - y * (getHeight() - 2 * pad()); }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth() - 2 * pad(), h = getHeight() - 2 * pad();
            for (int i = 0; i < 64; i++) c.drawRect(px(i / 64f), py(histo[i] * 0.9f), px((i + 1) / 64f), py(0), hist);
            for (int i = 0; i <= 4; i++) {
                c.drawLine(px(i / 4f), py(0), px(i / 4f), py(1), grid);
                c.drawLine(px(0), py(i / 4f), px(1), py(i / 4f), grid);
            }
            float[] t = Curves.table(params.curves[curveChannel]);
            android.graphics.Path path = new android.graphics.Path();
            for (int i = 0; i < 256; i++) {
                float x = px(i / 255f), y = py(t[i]);
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            c.drawPath(path, line);
            float[] pts = params.curves[curveChannel];
            for (int i = 0; i + 1 < pts.length; i += 2) c.drawCircle(px(pts[i]), py(pts[i + 1]), dp(i / 2 == dragging ? 8 : 6), dot);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = Math.max(0, Math.min(1, (e.getX() - pad()) / (getWidth() - 2 * pad())));
            float y = Math.max(0, Math.min(1, (getHeight() - pad() - e.getY()) / (getHeight() - 2 * pad())));
            float[] pts = params.curves[curveChannel];
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    getParent().requestDisallowInterceptTouchEvent(true);
                    int near = -1;
                    float best = dp(24);
                    for (int i = 0; i + 1 < pts.length; i += 2) {
                        float d = (float) Math.hypot(px(pts[i]) - e.getX(), py(pts[i + 1]) - e.getY());
                        if (d < best) { best = d; near = i / 2; }
                    }
                    long now = System.currentTimeMillis();
                    if (near >= 0 && now - lastTap < 300) { // double-tap: remove the point
                        float[] n = new float[pts.length - 2];
                        for (int i = 0, j = 0; i < pts.length; i += 2) if (i / 2 != near) { n[j++] = pts[i]; n[j++] = pts[i + 1]; }
                        params.curves[curveChannel] = n;
                        dragging = -1;
                        applyCurve(); push(); invalidate();
                        return true;
                    }
                    lastTap = now;
                    if (near < 0) { // a new point on the curve where you touched
                        float[] n = java.util.Arrays.copyOf(pts, pts.length + 2);
                        n[pts.length] = x;
                        n[pts.length + 1] = y;
                        params.curves[curveChannel] = n;
                        near = pts.length / 2;
                    }
                    dragging = near;
                    applyCurve(); push(); invalidate();
                    return true;
                }
                case MotionEvent.ACTION_MOVE:
                    if (dragging >= 0 && dragging * 2 + 1 < pts.length) {
                        pts[dragging * 2] = x;
                        pts[dragging * 2 + 1] = y;
                        applyCurve(); push(); invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = -1;
                    remember();
                    invalidate();
                    return true;
            }
            return false;
        }
    }

    // ---------------------------------------------------------------- mix (HSL) and grading

    private int band = 0, zone = 0;

    private void mixPanel(LinearLayout col) {
        // the eight colours as dots, the chosen one ringed
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(12), dp(4), dp(12), dp(2));
        int[] hues = { 0xFFE5483B, 0xFFF08A24, 0xFFF2D13A, 0xFF4CC15A, 0xFF3CC8C8, 0xFF3E7BF0, 0xFF8C5CF0, 0xFFE05CC0 };
        for (int i = 0; i < 8; i++) {
            final int k = i;
            FrameLayout f = new FrameLayout(a);
            View dot = new View(a);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(hues[i]);
            if (band == i) g.setStroke(dp(3), Ui.D.TEXT);
            dot.setBackground(g);
            f.addView(dot, new FrameLayout.LayoutParams(dp(band == i ? 30 : 24), dp(band == i ? 30 : 24), Gravity.CENTER));
            boolean changed = params.hsl[i * 3] != 0 || params.hsl[i * 3 + 1] != 0 || params.hsl[i * 3 + 2] != 0;
            if (changed) { // a small mark under a colour that's been changed
                View m = new View(a);
                m.setBackground(Ui.round(Ui.D.MARKER, dp(2)));
                f.addView(m, new FrameLayout.LayoutParams(dp(4), dp(4), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            }
            f.setContentDescription(EditParams.BANDS[i]);
            f.setTooltipText(EditParams.BANDS[i]);
            f.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { band = k; sub = ""; refresh(); } });
            Ui.haptic(f);
            row.addView(f, new LinearLayout.LayoutParams(0, dp(40), 1));
        }
        col.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP));
        knobs(col, mixKnobs(), sub, new PickKnob() { public void pick(Knob k) { sub = k.name; } });
    }

    private void gradingPanel(LinearLayout col) {
        final String[] z = { "Shadows", "Midtones", "Highlights" };
        List<Knob> ks = gradingKnobs();
        LinearLayout row = strip(col, "zones");
        for (int i = 0; i < 3; i++) {
            final int k = i;
            toggle(row, z[i], zone == i, new Runnable() { public void run() { zone = k; sub = ""; refresh(); } });
        }
        knobs(col, ks, sub, new PickKnob() { public void pick(Knob k) { sub = k.name; } });
    }

    // ---------------------------------------------------------------- erase

    private View strokeView;
    private final List<Float> stroke = new ArrayList<Float>(); // screen x, y, radius of the stroke being painted
    private final List<Float> strokeSrc = new ArrayList<Float>(); // the same over the photo: x, y (0..1), radius (of the long side)
    private Bitmap basePreview; // the screen copy as read, before erased parts are filled in
    private String eraseShown;  // which strokes the screen copy has, to see when it must change
    private int erasing;        // strokes being filled in
    private float eraseSize = 0.03f;

    private void erasePanel(LinearLayout col) {
        note(col, erasing > 0 ? "Filling in what you painted over\u2026"
                : params.erase.isEmpty() ? "Paint over what to remove: a person, a wire, a spot of dust. Pinch to zoom in for small things."
                : params.erase.size() + (params.erase.size() == 1 ? " thing" : " things") + " erased. Paint over another, or undo.");
        List<Knob> ks = new ArrayList<Knob>();
        ks.add(new Knob("Brush size", 0.005f, 0.12f, 0.03f, "%", new Get() { public float get() { return eraseSize; } public void set(float v) { eraseSize = v; } }));
        knobs(col, ks, "Brush size", new PickKnob() { public void pick(Knob k) {} }, null, new More() {
            public void add(LinearLayout r) {
                chipIn(r, "Undo last", false, new Runnable() {
                    public void run() { if (params.erase.isEmpty()) return; params.erase.remove(params.erase.size() - 1); push(); remember(); refresh(); }
                });
                chipIn(r, "Bring all back", false, new Runnable() {
                    public void run() { if (params.erase.isEmpty()) return; params.erase.clear(); push(); remember(); refresh(); }
                });
            }
        });
    }

    /** Painting in Erase: the stroke shows as it's drawn, and is filled in when the finger lifts. */
    private boolean eraseTouch(MotionEvent e) {
        if (!tab.equals("Erase") || basePreview == null) return false;
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) erasePinched = false;
        // a second finger makes it a pinch: nothing of this touch paints, even after one finger lifts
        if (e.getPointerCount() > 1 || act == MotionEvent.ACTION_POINTER_DOWN) erasePinched = true;
        if (erasePinched) { cancelPaint(); return false; }
        if (act == MotionEvent.ACTION_DOWN) { strokeSrc.clear(); strokeStart = stroke.size(); }
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
            // the brush is the same size on screen at any zoom: zoomed in, it paints finer
            float r = eraseSize / zoom;
            int n = e.getHistorySize();
            for (int i = 0; i <= n; i++) {
                float x = i < n ? e.getHistoricalX(i) : e.getX(), y = i < n ? e.getHistoricalY(i) : e.getY();
                float[] q = toSource(x, y);
                if (q[0] < 0 || q[0] > 1 || q[1] < 0 || q[1] > 1) continue;
                // a dab every third of the brush: smooth enough, and few to keep
                int last = strokeSrc.size() - 3;
                if (last >= 0 && Math.hypot((q[0] - strokeSrc.get(last)) * engine.sourceWidth(), (q[1] - strokeSrc.get(last + 1)) * engine.sourceHeight())
                        < r * Math.max(engine.sourceWidth(), engine.sourceHeight()) / 3) continue;
                stroke.add(q[0]); stroke.add(q[1]); stroke.add(r);
                strokeSrc.add(q[0]); strokeSrc.add(q[1]); strokeSrc.add(r);
            }
            showRing(e.getX(), e.getY(), r);
            return true;
        }
        hideRing();
        if (act == MotionEvent.ACTION_UP && !strokeSrc.isEmpty()) {
            float[] st = new float[strokeSrc.size()];
            for (int i = 0; i < st.length; i++) st[i] = strokeSrc.get(i);
            params.erase.add(st);
            push();
            remember();
            refresh();
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            // the red stays until the fill is ready, so it's clear what's happening
            ui.postDelayed(new Runnable() { public void run() { if (erasing == 0) { stroke.clear(); strokeView.invalidate(); } } }, 400);
            strokeSrc.clear();
        }
        return true;
    }

    private boolean erasePinched;
    private int strokeStart; // where this touch's dabs start in stroke (earlier strokes may still show, being filled in)
    private float ringX, ringY, ringR; // the brush's ring on screen, while painting

    /** The ring under the finger: r is the brush's radius as a part of the photo's long side. */
    private void showRing(float x, float y, float r) {
        float[] q = toSource(x, y);
        ringX = x; ringY = y;
        ringR = r * Math.max(engine.sourceWidth(), engine.sourceHeight()) * q[2] * zoom;
        strokeView.invalidate();
    }

    private void hideRing() { if (ringR != 0) { ringR = 0; strokeView.invalidate(); } }

    /**
     * A second finger came down: it's a pinch, so what this touch painted goes (one finger lands
     * first and would otherwise leave a mark wherever the pinch started).
     */
    private void cancelPaint() {
        hideRing();
        if (tab.equals("Erase")) {
            while (stroke.size() > strokeStart) stroke.remove(stroke.size() - 1);
            strokeSrc.clear();
            strokeView.invalidate();
        }
        if (tab.equals("Masks") && touchBefore != null && activeMask >= 0 && activeMask < params.masks.size()) {
            EditParams.Mask m = params.masks.get(activeMask);
            m.dabs = touchBefore.dabs;
            m.x0 = touchBefore.x0; m.y0 = touchBefore.y0; m.x1 = touchBefore.x1; m.y1 = touchBefore.y1;
            downAt = null;
            repaintMasks();
            push();
        }
        touchBefore = null;
    }

    private EditParams.Mask touchBefore; // the mask as it was when this touch began, to put back on a pinch
    private String eraseKey(float[] st) { return Eraser.key(p.id, linear, st); }

    /** The patches of an edit's strokes that are ready. */
    private List<Eraser.Patch> patches(EditParams e) {
        List<Eraser.Patch> ps = new ArrayList<Eraser.Patch>();
        for (float[] st : e.erase) { Eraser.Patch pt = Eraser.known(a, eraseKey(st)); if (pt != null) ps.add(pt); }
        return ps;
    }

    /** After any change: fill in strokes that are new, and show the screen copy with what's erased. */
    private void syncErase() {
        if (basePreview == null || engine.sourceWidth() == 0) return;
        StringBuilder sig = new StringBuilder();
        for (float[] st : params.erase) sig.append(eraseKey(st)).append(';');
        final String want = sig.toString();
        if (want.equals(eraseShown)) return;
        eraseShown = want;
        final List<float[]> strokes = new ArrayList<float[]>(params.erase);
        final boolean need = !strokes.isEmpty() && patches(params).size() < strokes.size();
        Runnable work = new Runnable() {
            public void run() {
                Eraser.Source src = Eraser.of(full);
                final List<Eraser.Patch> ps = new ArrayList<Eraser.Patch>();
                for (float[] st : strokes) {
                    try { ps.add(Eraser.make(a, src, st, eraseKey(st))); }
                    catch (Throwable t) { android.util.Log.w("AlphaLink", "erase", t); }
                }
                Bitmap made = null;
                try { made = Eraser.preview(basePreview, engine.sourceWidth(), engine.sourceHeight(), ps); }
                catch (Throwable t) { android.util.Log.w("AlphaLink", "erase preview", t); }
                final Bitmap shown = made;
                ui.post(new Runnable() {
                    public void run() {
                        erasing = Math.max(0, erasing - 1);
                        if (shown == null) { a.toast("Couldn't show what's erased"); return; }
                        if (ps.size() < strokes.size()) a.toast("Couldn't fill in all of it. Undo last and try a smaller stroke");
                        if (!want.equals(eraseShown)) return; // changed again meanwhile: that run shows it
                        engine.replacePreview(shown);
                        stroke.clear();
                        strokeView.invalidate();
                        if (gl != null) gl.requestRender();
                        if (tab.equals("Erase")) refresh();
                    }
                });
            }
        };
        erasing++;
        if (need) {
            final Runnable w = work;
            withModels(new String[] { Ai.ERASE }, "Filling in what you painted over", w, new Runnable() {
                public void run() { // not now: the strokes that weren't filled in go
                    erasing = Math.max(0, erasing - 1);
                    List<float[]> keep = new ArrayList<float[]>();
                    for (float[] st : params.erase) if (Eraser.known(a, eraseKey(st)) != null) keep.add(st);
                    params.erase = keep;
                    eraseShown = null;
                    stroke.clear();
                    strokeView.invalidate();
                    push();
                }
            });
        } else AI_WORK.execute(work);
    }

    // ---------------------------------------------------------------- depth: lens blur and fog

    // ---------------------------------------------------------------- HDR

    private List<Knob> hdrKnobs() {
        List<Knob> k = new ArrayList<Knob>();
        k.add(new Knob("HDR intensity", 0.5f, 3, 2, "stops", new Get() { public float get() { return params.hdrStops; } public void set(float v) { params.hdrStops = v; } }));
        k.add(new Knob("HDR reach", 0, 1, 0.5f, "%", new Get() { public float get() { return params.hdrReach; } public void set(float v) { params.hdrReach = v; } }));
        return k;
    }

    /** How the HDR photo glows: how much brighter its lights get, and how far down the glow reaches. */
    private void hdrPanel(LinearLayout col) {
        final boolean on = hdrOn();
        // named for where the light comes from: a RAW's own highlights, or a JPG's bright parts made to glow
        More sw = new More() {
            public void add(LinearLayout row) {
                toggle(row, linear ? "HDR from RAW" : "HDR glow", on, new Runnable() { public void run() { setHdr(!on); } });
            }
        };
        if (!on) {
            knobs(col, new ArrayList<Knob>(), "", null, sw, null);
            String off = "Off: saved as a standard " + plainKind(a.store) + ". ";
            note(col, linear ? off + "HDR from RAW keeps the RAW's highlight detail and shows it brighter on HDR screens."
                    : off + "HDR glow makes this photo's brightest parts glow on HDR screens, without adding detail." + (p.hasRaw() ? " For real HDR, edit the RAW." : ""));
            return;
        }
        final boolean real = hdrScreen();
        note(col, !real ? "This screen can't show HDR: orange is what will glow on HDR screens. Intensity: how much brighter the brightest parts get. Reach: how far into the midtones."
                : glowAreas ? "Orange: what glows. Intensity: how much brighter the brightest parts get. Reach: how far into the midtones."
                : "Shown as it will glow when saved. Intensity: how much brighter the brightest parts get. Reach: how far into the midtones.");
        knobs(col, hdrKnobs(), sub, new PickKnob() { public void pick(Knob k) { sub = k.name; push(); } }, sw, !real ? null : new More() {
            public void add(LinearLayout row) {
                toggle(row, "Glow areas", glowAreas, new Runnable() { public void run() { glowAreas = !glowAreas; push(); refresh(); } });
            }
        });
    }

    private List<Knob> depthKnobs() {
        List<Knob> k = new ArrayList<Knob>();
        k.add(new Knob("Lens blur", 0, 1, 0, "%", new Get() { public float get() { return params.lensBlur; } public void set(float v) { params.lensBlur = v; } }));
        k.add(new Knob("Focus", 0, 1, 0.8f, "%", new Get() { public float get() { return params.focus; } public void set(float v) { params.focus = v; } }));
        k.add(new Knob("Fog", 0, 1, 0, "%", new Get() { public float get() { return params.fog; } public void set(float v) { params.fog = v; } }));
        return k;
    }

    private void depthPanel(LinearLayout col) {
        needDepth();
        final boolean ask = depthMap == null && !depthFinding && declined(new String[] { Ai.DEPTH });
        note(col, depthFinding ? "Working out what's near and far in the photo\u2026" : depthMap == null ? "Lens blur and fog need to know what's near and far: the depth model works it out."
                : "Tap the photo to choose what stays sharp.");
        knobs(col, depthKnobs(), sub, new PickKnob() { public void pick(Knob k) { sub = k.name; } }, null, !ask ? null : new More() {
            public void add(LinearLayout row) {
                chipIn(row, "Find near and far", false, new Runnable() { public void run() { declined.remove(Ai.DEPTH); needDepth(); refresh(); } });
            }
        });
    }

    /** Focus where the photo was tapped: the depth there stays sharp. */
    private void tapFocus(float x, float y) {
        if (depthMap == null) return;
        float[] s = toSource(x, y);
        if (s[0] < 0 || s[0] > 1 || s[1] < 0 || s[1] > 1) return;
        // the nearest thing around the tap, so a tap on a thin edge doesn't focus on what's behind it
        float best = 0;
        for (int j = -2; j <= 2; j++)
            for (int i = -2; i <= 2; i++) {
                int px = Math.max(0, Math.min(mw - 1, Math.round(s[0] * mw) + i * 2)), py = Math.max(0, Math.min(mh - 1, Math.round(s[1] * mh) + j * 2));
                best = Math.max(best, depthMap[py * mw + px]);
            }
        params.focus = best;
        if (params.lensBlur == 0) params.lensBlur = 0.5f;
        push(); remember(); refresh();
        a.toast("Focused there");
    }

    // ---------------------------------------------------------------- larger, when saved

    private void largerPanel(LinearLayout col) {
        boolean cropped = params.zoom > 1.05f || !"Original".equals(params.aspect);
        LinearLayout row = strip(col, "size");
        toggle(row, "Original size", params.larger == 0, new Runnable() { public void run() { params.larger = 0; push(); remember(); refresh(); } });
        toggle(row, "2\u00d7 larger", params.larger == 2, new Runnable() { public void run() { params.larger = 2; push(); remember(); refresh(); } });
        if (cropped || params.larger == 1)
            toggle(row, "Crop to full size", params.larger == 1, new Runnable() { public void run() { params.larger = 1; push(); remember(); refresh(); } });
        final boolean best = "best".equals(a.store.str("upscaler"));
        final boolean bg = a.store.opt("upscaleBg");
        if (params.larger != 0) {
            LinearLayout r2 = strip(col, "how");
            toggle(r2, "Fast", !best, new Runnable() { public void run() { a.store.setStr("upscaler", "fast"); refresh(); } });
            toggle(r2, "Cleanest", best, new Runnable() { public void run() { a.store.setStr("upscaler", "best"); refresh(); } });
            divider(r2);
            toggle(r2, "In the background", bg, new Runnable() { public void run() { a.store.setOpt("upscaleBg", true); refresh(); } });
            toggle(r2, "Wait for it", !bg, new Runnable() { public void run() { a.store.setOpt("upscaleBg", false); refresh(); } });
        }
        note(col, (params.larger == 0 ? "Saved at the photo's own size."
                : (params.larger == 2 ? "Saved twice as wide and tall, detail drawn in by AI (up to 48 MP). " : "The crop saved as large as the whole photo, detail drawn in by AI. ")
                + (best ? "Cleanest: Real-ESRGAN, takes minutes. " : "Fast: Qualcomm's QuickSRNet, keeps texture. ")
                + (bg ? "Saved at once, made larger while you carry on." : "Saving waits until it's done.")));
    }

    // ---------------------------------------------------------------- masks

    private int mw, mh, activeMask = -1;
    private boolean showMaskOverlay = true;
    private int touchUp; // how a touch changes where the layer applies: 1 paint in, -1 paint out, 2 tap to add, -2 tap to remove, 0 off
    private float brushSize = 0.05f;
    private float[] sky;
    private int skyW, skyH;
    private boolean skyFinding, skyRefined;

    private void repaintMasks() {
        if (params.masks.isEmpty()) { engine.setMask(null, 1, 1, -1); return; }
        for (EditParams.Mask m : params.masks) if (m.type.equals("Sky") && sky == null && small != null) {
            int[] sideOfTop = { 0, 3, 2, 1 };
            sky = MaskPainter.findSky(small, smallW, smallH, sideOfTop[((params.quarter % 4) + 4) % 4]);
            skyW = smallW;
            skyH = smallH;
        }
        for (EditParams.Mask m : params.masks) if (m.type.equals("Sky") && sky != null && !skyRefined && segSource != null) { findSky(); break; }
        for (final EditParams.Mask m : params.masks)
            if (m.type.equals("Subject") && (m.ref == null || LayerStore.get(a, m.ref) == null) && m.x0 >= 0 && (m.subject == null || m.subjectX != m.x0 || m.subjectY != m.y0) && segSource != null)
                findSubject(m);
        boolean depthMask = false;
        for (EditParams.Mask m : params.masks) {
            if (Finder.found(m.type) && m.subject == null && segSource != null && (m.ref == null || LayerStore.get(a, m.ref) == null)) {
                float[] got = foundMaps.get(m.type);
                if (got != null && got.length == segSource.getWidth() * segSource.getHeight()) { m.subject = got; m.subjectW = segSource.getWidth(); m.subjectH = segSource.getHeight(); }
                else findMap(m.type);
            }
            depthMask |= m.type.equals("Depth");
        }
        if (depthMask) needDepth();
        MaskPainter.Inputs in = painterInputs();
        if (strokeOnly) { in.prev = lastMasks; in.only = activeMask; } // painting one layer: the others as they were
        byte[] img = MaskPainter.paint(params, mw, mh, in);
        lastMasks = img;
        engine.setMask(img, mw, mh, tab.equals("Masks") && showMaskOverlay ? activeMask : -1);
    }

    private byte[] lastMasks; // the layers as last painted
    private boolean strokeOnly;

    private float[] maskGuide; // the photo's brightness at the mask's size, for edges that follow it

    private MaskPainter.Inputs painterInputs() {
        float[] dm = depthMap != null && depthMap.length == mw * mh ? depthMap : null;
        MaskPainter.Inputs in = MaskPainter.inputs(sky, skyW, skyH, dm, mw, mh);
        in.c = a;
        boolean snap = false;
        for (EditParams.Mask m : params.masks) snap |= m.snap;
        if (snap && (maskGuide == null || maskGuide.length != mw * mh) && aiBig != null) {
            Bitmap g = Bitmap.createScaledBitmap(linear ? display(aiBig) : aiBig, mw, mh, true);
            maskGuide = MaskPainter.gray(segPixels(g));
            g.recycle();
        }
        in.guide = maskGuide != null && maskGuide.length == mw * mh ? maskGuide : null;
        return in;
    }

    // ---------------------------------------------------------------- found by the models

    private Finder finder;
    private final java.util.Map<String, float[]> foundMaps = new java.util.HashMap<String, float[]>();
    private final java.util.Set<String> finding2 = new java.util.HashSet<String>();
    private float[] depthMap; // over mw x mh, 1 nearest, edges snapped; null until found
    private float[] depth518;
    private boolean depthFinding;
    private volatile int gen; // which copy of the photo (RAW or JPG) the models are looking at

    /** The models' view of this photo, made once (off the main thread). */
    private synchronized Finder finder() {
        if (finder == null) {
            Bitmap s = linear ? display(segSource) : segSource, b = linear ? display(aiBig) : aiBig;
            finder = new Finder(a, s, b, p.id.replaceAll("[^A-Za-z0-9_.-]", "_") + (linear ? "_raw" : "_jpg"), baseQuarter);
        }
        return finder;
    }

    /** What a model is called when asking to download it. */
    private static String modelName(String m) {
        return m.equals(Ai.DEPTH) ? "depth" : m.equals(Ai.ERASE) ? "erase" : m.equals(Ai.SR_BEST) ? "Real-ESRGAN" : m.equals(Ai.SR_FAST) ? "Snapdragon larger"
                : m.equals(Ai.PARTS) ? "hair, skin and clothes" : m.equals(Ai.SKY) ? "scene" : m.equals(Ai.FACES) ? "faces" : "subject";
    }

    private boolean asking;

    /**
     * The models' work, one job at a time: two models side by side would need their memory at
     * once, and the phone slows for everything else. Downloads run beside it.
     */
    static final java.util.concurrent.ExecutorService AI_WORK = java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
        public Thread newThread(Runnable r) {
            final Runnable job = r;
            return new Thread(new Runnable() {
                public void run() {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    job.run();
                }
            }, "ai");
        }
    });

    /**
     * Makes sure the models are on the phone, then runs then on a background thread. Small ones
     * download straight away; a big one (tens of MB) asks first. Download progress shows in the status.
     */
    private void withModels(String[] models, String what, Runnable then) { withModels(models, what, then, null); }

    /** Big models said no to this time (Not now, or Back): not asked for again until you ask for that thing again. */
    private final java.util.Set<String> declined = new java.util.HashSet<String>();

    private boolean declined(String[] models) {
        for (String m : models) if (declined.contains(m) && !Ai.have(a, m)) return true;
        return false;
    }

    private void withModels(final String[] models, final String what, final Runnable then, final Runnable onNo) {
        long big = 0;
        final List<String> missing = new ArrayList<String>();
        for (String m : models) if (!Ai.have(a, m)) {
            missing.add(m);
            if (m.equals(Ai.DEPTH) || m.equals(Ai.ERASE) || m.equals(Ai.SR_BEST)) big++;
        }
        final Runnable go = new Runnable() {
            public void run() {
                new Thread(new Runnable() {
                    public void run() {
                        for (final String m : missing) {
                            final String name = modelName(m);
                            ui.post(new Runnable() { public void run() { status.setText("Downloading the " + name + " model"); status.setVisibility(View.VISIBLE); } });
                            String err = Ai.fetch(a, m, false, new Ai.Bytes() {
                                public void at(final long done, final long total) {
                                    ui.post(new Runnable() {
                                        public void run() {
                                            status.setText("Downloading the " + name + " model: " + MainActivity.mb(done) + (total > 0 ? " of " + MainActivity.mb(total) : ""));
                                        }
                                    });
                                }
                            });
                            if (err != null) {
                                final String e = err;
                                ui.post(new Runnable() { public void run() { status.setVisibility(View.GONE); a.toast(e); if (onNo != null) onNo.run(); refresh(); } });
                                return;
                            }
                        }
                        AI_WORK.execute(new Runnable() {
                            public void run() {
                                ui.post(new Runnable() { public void run() { status.setText(what); status.setVisibility(View.VISIBLE); } });
                                try { then.run(); }
                                catch (final Throwable t) {
                                    android.util.Log.w("AlphaLink", what, t);
                                    ui.post(new Runnable() { public void run() { a.toast("Couldn't do it: " + t.getMessage()); } });
                                }
                                ui.post(new Runnable() { public void run() { if (!busyAi()) status.setVisibility(View.GONE); } });
                            }
                        });
                    }
                }, "ai-download").start();
            }
        };
        if (big == 0) { go.run(); return; }
        if (asking) { if (onNo != null) onNo.run(); return; } // one question at a time; this waits for its own
        StringBuilder names = new StringBuilder();
        for (String m : missing) names.append(names.length() > 0 ? " and " : "").append("the ").append(modelName(m)).append(" model (about ").append(DownloadsPage.sizeOf(m)).append(")");
        asking = true;
        final Runnable no = new Runnable() {
            public void run() {
                if (!asking) return;
                asking = false;
                declined.addAll(missing);
                if (onNo != null) onNo.run();
                refresh();
            }
        };
        Dialog q = Page.ask(a, "Download " + (missing.size() == 1 ? "a model" : "models") + "?", "This needs " + names + ", downloaded once and then used offline. A Wi-Fi with internet is best. Settings, Downloads removes it again.",
                "Download", false, new Runnable() { public void run() { asking = false; go.run(); } },
                "Not now", no);
        q.setOnCancelListener(new android.content.DialogInterface.OnCancelListener() { public void onCancel(android.content.DialogInterface x) { no.run(); } });
    }

    private boolean busyAi() { return !finding2.isEmpty() || depthFinding || erasing > 0; }

    private static String findingText(String type) {
        return type.equals("Eyes") ? "Finding the eyes" : type.equals("Hair") || type.equals("Skin") || type.equals("Face") || type.equals("Clothes")
                ? "Finding " + type.toLowerCase(Locale.US) + (type.equals("Face") ? "s" : "") : "Finding " + label(type).toLowerCase(Locale.US);
    }

    /** A found mask's map: the models look once, then every mask of that kind uses it. */
    private void findMap(final String type) {
        if (segSource == null || finding2.contains(type) || declined(Finder.needs(type))) return;
        finding2.add(type);
        final int g = gen;
        withModels(Finder.needs(type), findingText(type), new Runnable() {
            public void run() {
                float[] got = null;
                try { got = finder().map(type); } catch (Throwable t) { android.util.Log.w("AlphaLink", "find " + type, t); }
                final float[] r = got != null ? got : new float[segSource.getWidth() * segSource.getHeight()];
                final boolean none = got == null;
                ui.post(new Runnable() {
                    public void run() {
                        finding2.remove(type);
                        if (g != gen) { repaintMasks(); return; } // found on a copy no longer shown: look again on this one
                        foundMaps.put(type, r);
                        if (none) a.toast("No " + label(type).toLowerCase(Locale.US) + " found in this photo. Brush: add paints it in");
                        if (d == null || !d.isShowing()) return;
                        repaintMasks(); push(); refresh();
                    }
                });
            }
        }, new Runnable() { public void run() { finding2.remove(type); } });
    }

    /** The depth map, found once (downloads the model the first time, asking), for masks and lens blur. */
    private void needDepth() {
        if (depthMap != null || depthFinding || segSource == null || declined(new String[] { Ai.DEPTH })) return;
        depthFinding = true;
        final int g = gen;
        withModels(new String[] { Ai.DEPTH }, "Working out what's near and far", new Runnable() {
            public void run() {
                float[] d518 = null, dm = null;
                byte[] tex = null;
                float[] fog = null;
                try {
                    d518 = finder().depth();
                    Bitmap g = Bitmap.createScaledBitmap(linear ? display(aiBig) : aiBig, mw, mh, true);
                    int[] gp = segPixels(g);
                    g.recycle();
                    dm = Finder.depthOver(d518, MaskPainter.gray(gp), mw, mh);
                    tex = new byte[dm.length];
                    for (int i = 0; i < dm.length; i++) tex[i] = (byte) Math.round(Math.max(0, Math.min(1, dm[i])) * 255);
                    fog = Finder.fogColour(gp, mw, mh, d518);
                } catch (Throwable t) { android.util.Log.w("AlphaLink", "depth", t); }
                final float[] r518 = d518, rm = dm, rf = fog;
                final byte[] rt = tex;
                ui.post(new Runnable() {
                    public void run() {
                        depthFinding = false;
                        if (g != gen) { if (d != null && d.isShowing()) refresh(); return; } // for a copy no longer shown
                        if (rm == null) { a.toast("Couldn't work out the depth of this photo"); return; }
                        depth518 = r518;
                        depthMap = rm;
                        engine.setDepth(rt, mw, mh, rf);
                        if (d == null || !d.isShowing()) return;
                        repaintMasks(); push(); refresh();
                    }
                });
            }
        }, new Runnable() { public void run() { depthFinding = false; } });
    }

    /** The photo's ~640 px copy as display pixels, for the models and for snapping masks to edges. */
    private int[] segPixels(Bitmap pic) {
        int[] px = new int[pic.getWidth() * pic.getHeight()];
        pic.getPixels(px, 0, pic.getWidth(), 0, 0, pic.getWidth(), pic.getHeight());
        return px;
    }

    /**
     * The sky, better: the sky model (downloaded the first time; it also takes in clouds) added to
     * the colour-based guess shown meanwhile, then snapped to the photo's edges. Without the model
     * (no internet yet) the guess is snapped on its own.
     */
    private void findSky() {
        if (skyFinding) return;
        skyFinding = true;
        final float[] guess = sky;
        final int gw = skyW, gh = skyH;
        final Bitmap src = segSource;
        final boolean lin = linear;
        AI_WORK.execute(new Runnable() {
            public void run() {
                float[] got = null;
                int w = src.getWidth(), h = src.getHeight();
                try {
                    Bitmap pic = lin ? display(src) : src;
                    float[] model = null;
                    if (Ai.fetch(a, Ai.SKY) == null) try { model = Ai.sky(a, pic, baseQuarter); } catch (Throwable t) { android.util.Log.w("AlphaLink", "sky model", t); }
                    got = MaskPainter.combineSky(guess, gw, gh, model, segPixels(pic), w, h);
                    if (pic != src) pic.recycle();
                } catch (Throwable t) {
                    android.util.Log.w("AlphaLink", "sky", t);
                }
                final float[] result = got;
                final int rw = w, rh = h;
                ui.post(new Runnable() {
                    public void run() {
                        skyFinding = false;
                        skyRefined = true; // once: no retrying in a loop if it failed
                        if (result == null || d == null || !d.isShowing()) return;
                        sky = result;
                        skyW = rw;
                        skyH = rh;
                        repaintMasks();
                        push();
                    }
                });
            }
        });
    }

    private boolean finding;

    /** Runs the subject model for a Subject mask's tap, then repaints. Downloads it the first time. */
    private void findSubject(final EditParams.Mask m) {
        if (finding) return;
        finding = true;
        final float x = m.x0, y = m.y0;
        final Bitmap src = segSource;
        final boolean lin = linear;
        AI_WORK.execute(new Runnable() {
            public void run() {
                String err = Ai.fetch(a, Ai.SUBJECT);
                float[] map = null;
                if (err == null) try {
                    Bitmap pic = src;
                    if (lin) pic = display(src);
                    map = MaskPainter.snapSubject(Ai.subject(a, pic, x, y, baseQuarter), segPixels(pic), pic.getWidth(), pic.getHeight()); // edges follow the photo's
                    if (pic != src) pic.recycle();
                } catch (Throwable t) { err = "Couldn't find it: " + t.getMessage(); }
                final float[] got = map;
                final int gw = src.getWidth(), gh = src.getHeight();
                final String e = err;
                ui.post(new Runnable() {
                    public void run() {
                        finding = false;
                        if (e != null) { a.toast(e); return; }
                        m.subject = got;
                        m.subjectW = gw;
                        m.subjectH = gh;
                        m.subjectX = x;
                        m.subjectY = y;
                        repaintMasks();
                        push();
                    }
                });
            }
        });
    }

    /** A linear copy brightened to look about right, for the models. */
    static Bitmap display(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int[] lut = new int[256];
        for (int i = 0; i < 256; i++) lut[i] = Math.round((float) Math.pow(i / 255f, 1 / 2.2f) * 255);
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            px[i] = 0xFF000000 | lut[(p >> 16) & 255] << 16 | lut[(p >> 8) & 255] << 8 | lut[p & 255];
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    private String maskGroup = "Light"; // which of the layer's settings show: Light, Colour, Effects or Area (where it applies)

    /** A layer's name on its chip and in lists. */
    private static String layerName(EditParams.Mask m) {
        return m.name != null ? m.name : label(m.type);
    }

    private void masksPanel(LinearLayout col) {
        // the layers on a strip that slides, with the overlay and the layer's menu fixed at its end
        LinearLayout top = Ui.row(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout inner = Ui.column(a);
        top.addView(inner, Ui.weight(1));
        LinearLayout row = strip(inner, "layers");
        for (int i = 0; i < params.masks.size(); i++) {
            final int k = i;
            EditParams.Mask q = params.masks.get(i);
            TextView c = chipIn(row, layerName(q), activeMask == i, new Runnable() {
                public void run() {
                    if (activeMask == k) { layerMenu(); return; } // tapped again: what to do with it
                    activeMask = k;
                    touchUp = params.masks.get(k).type.equals("Brush") && params.masks.get(k).ref == null ? 1 : 0;
                    if (touchUp == 0 && maskGroup.equals("Area")) maskGroup = "Light";
                    repaintMasks(); push(); refresh();
                }
            });
            if (q.hidden) c.setAlpha(0.45f);
        }
        if (params.masks.size() < EditParams.MAX_LAYERS) {
            chipIn(row, params.masks.isEmpty() ? "+ Add a layer" : "+", params.masks.isEmpty(), new Runnable() { public void run() { chooseMask(); } }).setContentDescription("Add a layer");
            if (!findingLayers) chipIn(row, "Find layers", false, new Runnable() { public void run() { findLayers(); } });
        }
        boolean chosen = activeMask >= 0 && activeMask < params.masks.size();
        if (chosen) {
            View eye = Ui.iconButton(a, showMaskOverlay ? Icon.EYE : Icon.EYE_OFF, showMaskOverlay ? Ui.D.MARKER : Ui.D.TEXT, "Show where the layer applies");
            eye.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showMaskOverlay = !showMaskOverlay; repaintMasks(); push(); refresh(); } });
            top.addView(eye, Ui.lp(dp(40), dp(40)));
            View more = Ui.iconButton(a, Icon.MORE, Ui.D.TEXT, "Rename, merge, hide, erase, delete");
            more.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { layerMenu(); } });
            LinearLayout.LayoutParams ml = Ui.lp(dp(40), dp(40));
            ml.rightMargin = dp(6);
            top.addView(more, ml);
        }
        col.addView(top, Ui.lp(Ui.MATCH, Ui.WRAP));
        if (!chosen) {
            note(col, findingLayers ? "Finding the people, sky and other parts of the photo\u2026"
                    : params.masks.isEmpty() ? "Layers change one part of the photo: a person, the sky, the background. Find layers splits the photo for you."
                    : "Choose a layer to change it.");
            return;
        }
        final EditParams.Mask m = params.masks.get(activeMask);
        boolean looking = finding2.contains(m.type) || (m.type.equals("Depth") && depthFinding);
        if (tapping) note(col, "Finding what you tapped\u2026");
        else if (looking) note(col, findingText(m.type) + "\u2026");
        else if (touchUp == 1) note(col, "Paint over parts to add." + (m.snap ? " Edges follow the photo." : ""));
        else if (touchUp == -1) note(col, "Paint over parts to take away." + (m.snap ? " Edges follow the photo." : ""));
        else if (touchUp == 2) note(col, "Tap a part to add it: a shirt, a bag, someone else.");
        else if (touchUp == -2) note(col, "Tap a part to take it away.");
        else if (m.type.equals("Subject") && m.x0 < 0 && m.ref == null) note(col, "Tap the person, animal or thing to change.");
        else if (m.type.equals("Linear") && m.ref == null) note(col, "Drag on the photo from where it's full to where it ends.");
        else if (m.type.equals("Radial") && m.ref == null) note(col, "Drag from the centre of the oval outwards.");
        else if (m.type.equals("Sky") && skyFinding) note(col, "Finding the sky and its clouds\u2026");
        // how it changes the photo, or where (Area)
        final List<String> groups = java.util.Arrays.asList("Light", "Colour", "Effects", "Area");
        if (!groups.contains(maskGroup)) maskGroup = "Light";
        tabs(col, groups.toArray(new String[0]), maskGroup, new PickName() {
            public void pick(String g) {
                maskGroup = g; sub = "";
                if (!g.equals("Area") && touchUp != 0 && !(m.type.equals("Brush") && m.ref == null)) touchUp = 0; // painting is in Area
                repaintMasks(); push(); refresh();
            }
        });
        if (!maskGroup.equals("Area")) {
            knobs(col, maskKnobs(m, maskGroup), sub, new PickKnob() { public void pick(Knob k) { sub = k.name; } });
            return;
        }
        LinearLayout tools = strip(col, "tools");
        tool(tools, "Paint in", 1);
        tool(tools, "Paint out", -1);
        tool(tools, "Tap in", 2);
        tool(tools, "Tap out", -2);
        knobs(col, layerKnobs(m), sub, new PickKnob() { public void pick(Knob k) { sub = k.name; } }, null, new More() {
            public void add(LinearLayout r) {
                toggle(r, "Follow edges", m.snap, new Runnable() { public void run() { m.snap = !m.snap; repaintMasks(); push(); remember(); refresh(); } });
            }
        });
    }

    /** A chip for one way of changing where the layer applies: on, or off again. */
    private void tool(android.view.ViewGroup row, String name, final int t) {
        toggle(row, name, touchUp == t, new Runnable() {
            public void run() {
                touchUp = touchUp == t ? 0 : t;
                showMaskOverlay = true;
                if (touchUp == 1 || touchUp == -1) sub = "Brush size";
                repaintMasks(); push(); refresh();
            }
        });
    }

    /** The layer itself: how much of it, its edges, its brush. */
    private List<Knob> layerKnobs(final EditParams.Mask m) {
        List<Knob> k = new ArrayList<Knob>();
        k.add(new Knob("Opacity", 0, 1, 1, "%", new Get() { public float get() { return m.opacity; } public void set(float v) { m.opacity = v; repaintMasks(); } }));
        k.add(new Knob("Brush size", 0.005f, 0.2f, 0.05f, "%", new Get() { public float get() { return brushSize; } public void set(float v) { brushSize = v; } }));
        if (m.type.equals("Depth"))
            k.add(new Knob("Reach", 0, 1, 0.35f, "%", new Get() { public float get() { return m.x0; } public void set(float v) { m.x0 = v; repaintMasks(); } }));
        if ((m.type.equals("Radial") || m.type.equals("Linear") || m.type.equals("Depth")) && m.ref == null)
            k.add(new Knob("Feather", 0.05f, 1, 0.5f, "%", new Get() { public float get() { return m.feather; } public void set(float v) { m.feather = v; repaintMasks(); } }));
        return k;
    }

    /** A layer's settings in one group (also what a drag on the photo changes). */
    private List<Knob> maskKnobs(final EditParams.Mask m, String group) {
        List<Knob> k = new ArrayList<Knob>();
        if (group.equals("Light")) {
            k.add(new Knob("Exposure", -2, 2, 0, "ev", new Get() { public float get() { return m.exposure; } public void set(float v) { m.exposure = v; } }));
            k.add(new Knob("Contrast", -1, 1, 0, "%", new Get() { public float get() { return m.contrast; } public void set(float v) { m.contrast = v; } }));
            k.add(new Knob("Highlights", -1, 1, 0, "%", new Get() { public float get() { return m.highlights; } public void set(float v) { m.highlights = v; } }));
            k.add(new Knob("Shadows", -1, 1, 0, "%", new Get() { public float get() { return m.shadows; } public void set(float v) { m.shadows = v; } }));
            k.add(new Knob("Whites", -1, 1, 0, "%", new Get() { public float get() { return m.whites; } public void set(float v) { m.whites = v; } }));
            k.add(new Knob("Blacks", -1, 1, 0, "%", new Get() { public float get() { return m.blacks; } public void set(float v) { m.blacks = v; } }));
            if (UltraHdr.supported())
                k.add(new Knob("HDR glow", -1, 1, 0, "%", new Get() { public float get() { return m.hdr; } public void set(float v) { m.hdr = v; } }));
        } else if (group.equals("Colour")) {
            k.add(new Knob("Temperature", -1, 1, 0, "%", new Get() { public float get() { return m.temp; } public void set(float v) { m.temp = v; } }));
            k.add(new Knob("Tint", -1, 1, 0, "%", new Get() { public float get() { return m.tint; } public void set(float v) { m.tint = v; } }));
            k.add(new Knob("Hue", -1, 1, 0, "%", new Get() { public float get() { return m.hue; } public void set(float v) { m.hue = v; } }));
            k.add(new Knob("Vibrance", -1, 1, 0, "%", new Get() { public float get() { return m.vibrance; } public void set(float v) { m.vibrance = v; } }));
            k.add(new Knob("Saturation", -1, 1, 0, "%", new Get() { public float get() { return m.saturation; } public void set(float v) { m.saturation = v; } }));
            k.add(new Knob("Black & white", 0, 1, 0, "%", new Get() { public float get() { return m.mono; } public void set(float v) { m.mono = v; } }));
        } else {
            k.add(new Knob("Clarity", -1, 1, 0, "%", new Get() { public float get() { return m.clarity; } public void set(float v) { m.clarity = v; } }));
            k.add(new Knob("Dehaze", -1, 1, 0, "%", new Get() { public float get() { return m.dehaze; } public void set(float v) { m.dehaze = v; } }));
            k.add(new Knob("Sharpen", -1, 1, 0, "%", new Get() { public float get() { return m.sharpen; } public void set(float v) { m.sharpen = v; } }));
            k.add(new Knob("Blur", 0, 1, 0, "%", new Get() { public float get() { return m.blur; } public void set(float v) { m.blur = v; } }));
            k.add(new Knob("Noise reduction", 0, 1, 0, "%", new Get() { public float get() { return m.noise; } public void set(float v) { m.noise = v; } }));
            k.add(new Knob("Smooth skin", 0, 1, 0, "%", new Get() { public float get() { return m.smooth; } public void set(float v) { m.smooth = v; } }));
        }
        return k;
    }

    // ---------------------------------------------------------------- layer actions

    /** What to do with the chosen layer, as a list. */
    private void layerMenu() {
        if (activeMask < 0 || activeMask >= params.masks.size()) return;
        final EditParams.Mask m = params.masks.get(activeMask);
        final List<String> labels = new ArrayList<String>(), subs = new ArrayList<String>();
        final List<Runnable> acts = new ArrayList<Runnable>();
        labels.add("Rename"); subs.add("Now: " + layerName(m));
        acts.add(new Runnable() { public void run() { renameLayer(m); } });
        if (params.masks.size() < EditParams.MAX_LAYERS) {
            labels.add("Duplicate"); subs.add("The same part, to change it another way");
            acts.add(new Runnable() { public void run() { duplicateLayer(m); } });
        }
        if (params.masks.size() > 1) {
            labels.add("Merge into another layer"); subs.add("Their parts join; the other layer's settings stay");
            acts.add(new Runnable() { public void run() { mergeLayer(m); } });
        }
        labels.add(m.hidden ? "Show" : "Hide"); subs.add(m.hidden ? "Its changes apply again" : "Its changes stop applying, kept for later");
        acts.add(new Runnable() { public void run() { m.hidden = !m.hidden; repaintMasks(); push(); remember(); refresh(); } });
        labels.add("Invert"); subs.add("Everything but this part");
        acts.add(new Runnable() { public void run() { m.invert = !m.invert; repaintMasks(); push(); remember(); refresh(); } });
        labels.add(m.snap ? "Brush edges: free" : "Brush edges: follow the photo"); subs.add(m.snap ? "Strokes are soft and round" : "Strokes stick to the edges of what you paint over");
        acts.add(new Runnable() { public void run() { m.snap = !m.snap; repaintMasks(); push(); remember(); refresh(); } });
        if (m.dabs.length > 0) {
            labels.add("Clear brush strokes"); subs.add("Back to what was found or tapped");
            acts.add(new Runnable() { public void run() { m.dabs = new float[0]; repaintMasks(); push(); remember(); refresh(); } });
        }
        labels.add("Erase what it covers"); subs.add("Removes it from the photo, filled in by AI (Erase)");
        acts.add(new Runnable() { public void run() { eraseLayer(m); } });
        labels.add("Delete"); subs.add("The layer and its changes");
        acts.add(new Runnable() { public void run() { params.masks.remove(m); activeMask = -1; touchUp = 0; repaintMasks(); push(); remember(); refresh(); } });
        Page.choose(a, (activeMask + 1) + ". " + layerName(m), labels.toArray(new String[0]), subs.toArray(new String[0]), new Page.Pick() {
            public void picked(int w) { acts.get(w).run(); }
        });
    }

    private void renameLayer(final EditParams.Mask m) {
        a.askText("Rename layer", layerName(m), "Rename", null, new Page.Text() {
            public void done(String v) { m.name = v.length() > 24 ? v.substring(0, 24) : v; remember(); refresh(); }
        });
    }

    private void duplicateLayer(EditParams.Mask m) {
        if (params.masks.size() >= EditParams.MAX_LAYERS) return;
        EditParams.Mask c = m.copy();
        c.name = layerName(m) + " copy";
        params.masks.add(params.masks.indexOf(m) + 1, c);
        activeMask = params.masks.indexOf(c);
        repaintMasks(); push(); remember(); refresh();
    }

    /** Where a layer applies now, as one map over the mask's size. */
    private float[] areaOf(EditParams.Mask m) {
        return MaskPainter.area(m, mw, mh, painterInputs());
    }

    /** The layer applies to this map from now on: kept, and the strokes and invert that made it are in it. */
    private void bake(EditParams.Mask m, float[] area) {
        m.ref = LayerStore.put(a, area, mw, mh);
        m.dabs = new float[0];
        m.invert = false;
    }

    private void mergeLayer(final EditParams.Mask m) {
        final List<EditParams.Mask> others = new ArrayList<EditParams.Mask>();
        List<String> names = new ArrayList<String>();
        for (EditParams.Mask o : params.masks) if (o != m) { others.add(o); names.add((params.masks.indexOf(o) + 1) + ". " + layerName(o)); }
        Page.choose(a, "Merge " + layerName(m) + " into", names.toArray(new String[0]), null, new Page.Pick() {
            public void picked(int w) {
                EditParams.Mask into = others.get(w);
                float[] x = areaOf(m), y = areaOf(into);
                for (int i = 0; i < y.length; i++) y[i] = Math.max(y[i], x[i]);
                bake(into, y);
                params.masks.remove(m);
                activeMask = params.masks.indexOf(into);
                repaintMasks(); push(); remember(); refresh();
                a.toast("Merged into " + layerName(into));
            }
        });
    }

    /** Erase strokes over where the layer applies, one for each separate part of it. */
    private void eraseLayer(EditParams.Mask m) {
        float[] ar = areaOf(m);
        if (m.hidden || m.opacity <= 0) { a.toast("Show the layer first"); return; }
        List<float[]> strokes = Layers.strokes(ar, mw, mh);
        if (strokes.isEmpty()) { a.toast("The layer doesn't cover anything yet"); return; }
        params.erase.addAll(strokes);
        push(); remember();
        a.toast(strokes.size() == 1 ? "Erasing it: see Erase" : "Erasing its " + strokes.size() + " parts: see Erase");
        showTool("Erase");
    }

    // ---------------------------------------------------------------- tap to add or take away

    private boolean tapping;

    /** A tap with Tap to add or Tap to remove: the part there joins the layer, or leaves it. */
    private void tapSelect(final EditParams.Mask m, final float x, final float y, final boolean add) {
        if (tapping || segSource == null) return;
        String[] models = { Ai.SUBJECT, Ai.SKY, Ai.PARTS };
        boolean any = false;
        for (String q : models) any |= Ai.have(a, q);
        final float[] now = areaOf(m);
        final Runnable work = new Runnable() {
            public void run() {
                float[] g = null;
                try {
                    Finder f = finder();
                    g = Layers.pick(f.at(x, y), f.colourAt(x, y), f.w, f.h, now, mw, mh, add);
                } catch (Throwable t) { android.util.Log.w("AlphaLink", "tap", t); }
                final float[] got = g;
                ui.post(new Runnable() {
                    public void run() {
                        tapping = false;
                        status.setVisibility(busyAi() ? View.VISIBLE : View.GONE);
                        if (got == null || d == null || !d.isShowing() || !params.masks.contains(m)) { if (got == null) a.toast(add ? "Nothing new there" : "Nothing of the layer there"); refresh(); return; }
                        bake(m, got);
                        repaintMasks(); push(); remember(); refresh();
                    }
                });
            }
        };
        tapping = true;
        refresh();
        if (any || declined(models)) {
            AI_WORK.execute(work);
        } else // the first time: the subject model makes taps find whole things
            withModels(new String[] { Ai.SUBJECT, Ai.SKY }, "Finding what you tapped", work, new Runnable() {
                public void run() { tapping = false; for (String q : new String[] { Ai.SUBJECT, Ai.SKY }) declined.add(q); refresh(); }
            });
    }

    // ---------------------------------------------------------------- layers found for you

    private boolean findingLayers;

    /** People one by one, the background, the sky and the scene's large parts, each a layer to change on its own. */
    private void findLayers() {
        if (findingLayers || segSource == null) return;
        findingLayers = true;
        refresh();
        final java.util.Set<String> have = new java.util.HashSet<String>();
        for (EditParams.Mask q : params.masks) have.add(layerName(q));
        final int room = EditParams.MAX_LAYERS - params.masks.size();
        withModels(new String[] { Ai.SKY, Ai.SUBJECT }, "Finding the parts of the photo", new Runnable() {
            public void run() {
                final List<EditParams.Mask> found = new ArrayList<EditParams.Mask>();
                try {
                    Finder f = finder();
                    for (Layers.Found l : Layers.find(f, mw, mh)) {
                        if (found.size() >= room || have.contains(l.name)) continue;
                        EditParams.Mask m = new EditParams.Mask();
                        m.type = l.type;
                        m.name = l.name.equals(label(l.type)) ? null : l.name;
                        m.invert = l.invert;
                        if (l.map != null) m.ref = LayerStore.put(a, l.map, mw, mh);
                        found.add(m);
                    }
                } catch (Throwable t) { android.util.Log.w("AlphaLink", "find layers", t); }
                ui.post(new Runnable() {
                    public void run() {
                        findingLayers = false;
                        if (d == null || !d.isShowing()) return;
                        if (found.isEmpty()) { a.toast("No more parts found"); refresh(); return; }
                        params.masks.addAll(found);
                        activeMask = params.masks.size() - found.size();
                        touchUp = 0;
                        showMaskOverlay = true;
                        maskGroup = "Light";
                        repaintMasks(); push(); remember(); refresh();
                        a.toast("Found " + found.size() + (found.size() == 1 ? " layer" : " layers"));
                    }
                });
            }
        }, new Runnable() { public void run() { findingLayers = false; refresh(); } });
    }

    private void addMask(String type) {
        declined.removeAll(java.util.Arrays.asList(Finder.needs(type))); // asked for again: ask about its model again
        EditParams.Mask m = new EditParams.Mask();
        m.type = type;
        if (m.type.equals("Radial")) { m.x0 = 0.5f; m.y0 = 0.5f; m.x1 = 0.25f; m.y1 = 0.25f * mw / Math.max(1f, mh); }
        if (m.type.equals("Subject")) { m.x0 = -1; m.y0 = -1; }
        // a start that shows what each is for; every setting stays adjustable
        if (m.type.equals("Skin")) m.smooth = 0.5f;
        if (m.type.equals("Eyes")) { m.exposure = 0.3f; m.saturation = -0.3f; m.clarity = 0.15f; }
        if (m.type.equals("Face")) m.exposure = 0.25f;
        if (m.type.equals("Depth")) { m.x0 = 0.35f; m.feather = 0.4f; }
        maskGroup = m.type.equals("Skin") ? "Effects" : m.type.equals("Brush") ? "Area" : "Light";
        sub = m.type.equals("Skin") ? "Smooth skin" : m.type.equals("Brush") ? "Brush size" : "";
        params.masks.add(m);
        activeMask = params.masks.size() - 1;
        touchUp = m.type.equals("Brush") ? 1 : 0;
        showMaskOverlay = true;
        repaintMasks(); push(); remember(); refresh();
    }

    private static final String[] MASK_TYPES = { "Subject", "Sky", "People", "Face", "Skin", "Eyes", "Hair", "Clothes",
            "Plants", "Water", "Buildings", "Mountains", "Road", "Ground", "Depth", "Brush", "Linear", "Radial" };
    private static final String[] MASK_SUBS = { "Tap a person, animal or thing: it's found for you", "The sky and its clouds", "Everyone in the photo",
            "Faces only, to light them", "Skin of faces and bodies. Starts smoothed", "Eyes. Start brighter and whiter", "Everyone's hair", "What people wear",
            "Trees, grass and plants", "Sea, lakes and rivers", "Buildings and houses", "Mountains and hills", "Roads and pavements", "Earth, fields and floors",
            "What's near, as far out as you choose. Invert for what's far", "Paint where it applies. The S Pen's pressure sets the strength",
            "Fades across the photo: drag on it to place", "An oval: drag from its centre outwards" };

    /** Every kind of mask, as a list to pick from. */
    private void chooseMask() {
        String[] labels = new String[MASK_TYPES.length];
        for (int i = 0; i < labels.length; i++) labels[i] = MASK_TYPES[i].equals("Linear") ? "Linear gradient" : label(MASK_TYPES[i]);
        Page.choose(a, "Add a layer", labels, MASK_SUBS, new Page.Pick() { public void picked(int w) { addMask(MASK_TYPES[w]); } });
    }

    /** The photo's own surface, for the screen capture. */
    View surface() { return gl; }

    private static String label(String type) {
        return type.equals("Linear") ? "Linear" : type.equals("Depth") ? "Near or far" : type;
    }

    /** A point on screen to the photo as stored (0..1), through crop and turns. */
    private float[] toSource(float x, float y) {
        float[] u0 = unzoom(x, y);
        x = u0[0];
        y = u0[1];
        int sw = engine.sourceWidth(), sh = engine.sourceHeight();
        float[] g = params.geometry(sw, sh);
        float vw = gl.getWidth(), vh = gl.getHeight();
        float aspect = g[0] / g[1], viewAspect = vw / Math.max(1f, vh);
        float sx = aspect > viewAspect ? 1 : aspect / viewAspect, sy = aspect > viewAspect ? viewAspect / aspect : 1;
        float qw = vw * sx, qh = vh * sy;
        float ux = (x - (vw - qw) / 2) / qw, uy = (y - (vh - qh) / 2) / qh;
        float ox = (ux - 0.5f) * g[0], oy = (uy - 0.5f) * g[1];
        float spx = g[2] * ox + g[3] * oy + g[6], spy = g[4] * ox + g[5] * oy + g[7];
        return new float[] { spx / sw, spy / sh, qw / g[0] }; // [2]: screen pixels per source pixel
    }

    /**
     * The other way: a point of the photo as stored (0..1) to the screen, and [2] screen pixels per
     * part of the photo's long side (for a radius).
     */
    private float[] fromSource(float px, float py) {
        int sw = engine.sourceWidth(), sh = engine.sourceHeight();
        float[] g = params.geometry(sw, sh);
        float vw = gl.getWidth(), vh = gl.getHeight();
        float aspect = g[0] / g[1], viewAspect = vw / Math.max(1f, vh);
        float sx = aspect > viewAspect ? 1 : aspect / viewAspect, sy = aspect > viewAspect ? viewAspect / aspect : 1;
        float qw = vw * sx, qh = vh * sy;
        float dx = px * sw - g[6], dy = py * sh - g[7];
        float det = g[2] * g[5] - g[3] * g[4];
        if (Math.abs(det) < 1e-9f) det = 1e-9f;
        float ox = (g[5] * dx - g[3] * dy) / det, oy = (-g[4] * dx + g[2] * dy) / det;
        float x = (ox / g[0] + 0.5f) * qw + (vw - qw) / 2, y = (oy / g[1] + 0.5f) * qh + (vh - qh) / 2;
        float cx = vw / 2f, cy = vh / 2f;
        return new float[] { cx + (x - cx) * zoom + panX, cy + (y - cy) * zoom + panY, Math.max(sw, sh) * qw / g[0] * zoom };
    }

    private float[] downAt, tapAt;
    private boolean penPaints;

    /** Brush, gradient or oval from a touch on the photo, in Masks. */
    private boolean maskTouch(MotionEvent e) {
        if (!tab.equals("Masks") || activeMask < 0 || activeMask >= params.masks.size()) return false;
        EditParams.Mask m = params.masks.get(activeMask);
        float[] s = toSource(e.getX(), e.getY());
        int act = e.getActionMasked();
        if (touchUp == 2 || touchUp == -2) { // a tap: the part there joins or leaves; a drag still looks around
            if (act == MotionEvent.ACTION_DOWN) tapAt = new float[] { e.getX(), e.getY() };
            if (act == MotionEvent.ACTION_UP && tapAt != null && Math.hypot(e.getX() - tapAt[0], e.getY() - tapAt[1]) < dp(12)
                    && s[0] >= 0 && s[0] <= 1 && s[1] >= 0 && s[1] <= 1)
                tapSelect(m, s[0], s[1], touchUp > 0);
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) tapAt = null;
            return true;
        }
        boolean painting = touchUp == 1 || touchUp == -1 || (m.type.equals("Brush") && m.ref == null && touchUp == 0);
        if ((m.type.equals("Sky") || m.type.equals("Depth") || Finder.found(m.type)) && !painting) return false;
        if (m.ref != null && !painting && !m.type.equals("Subject")) return false; // kept as a map: gradients don't move it
        if (act == MotionEvent.ACTION_DOWN) {
            touchBefore = new EditParams.Mask();
            touchBefore.dabs = m.dabs; touchBefore.x0 = m.x0; touchBefore.y0 = m.y0; touchBefore.x1 = m.x1; touchBefore.y1 = m.y1;
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) { touchBefore = null; hideRing(); }
        if (m.type.equals("Subject") && !painting) {
            if (act == MotionEvent.ACTION_UP && s[0] >= 0 && s[0] <= 1 && s[1] >= 0 && s[1] <= 1) {
                m.x0 = s[0];
                m.y0 = s[1];
                m.subject = null;
                m.ref = null; // a new thing: what was tapped in or out was for the last one
                m.dabs = new float[0]; // touch-ups were for the last thing chosen
                a.toast("Finding it");
                repaintMasks();
                remember();
                refresh();
            }
            return true;
        }
        if (painting) {
            boolean out = touchUp < 0;
            // once the S Pen has painted, only the pen paints: a finger or palm doesn't
            if (e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) penPaints = true;
            else if (penPaints) return false;
            if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
                boolean pen = e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS;
                float pressure = pen ? Math.max(0.15f, Math.min(1f, e.getPressure())) : 0.8f;
                int n = e.getHistorySize();
                float[] add = new float[(n + 1) * 4];
                for (int i = 0; i <= n; i++) {
                    float[] q = i < n ? toSource(e.getHistoricalX(i), e.getHistoricalY(i)) : s;
                    add[i * 4] = q[0]; add[i * 4 + 1] = q[1];
                    add[i * 4 + 2] = brushSize / zoom * (pen ? 0.5f + 0.5f * pressure : 1f); // same size on screen at any zoom
                    add[i * 4 + 3] = (out ? -1 : 1) * (0.35f + 0.65f * pressure);
                }
                float[] d = java.util.Arrays.copyOf(m.dabs, m.dabs.length + add.length);
                System.arraycopy(add, 0, d, m.dabs.length, add.length);
                m.dabs = d;
                strokeOnly = act == MotionEvent.ACTION_MOVE;
                repaintMasks();
                strokeOnly = false;
                push();
                showRing(e.getX(), e.getY(), brushSize / zoom);
            } else if (act == MotionEvent.ACTION_UP) {
                remember();
            }
            return true;
        }
        if (act == MotionEvent.ACTION_DOWN) { downAt = s; return true; }
        if (downAt == null) return true;
        if (act == MotionEvent.ACTION_MOVE || act == MotionEvent.ACTION_UP) {
            if (m.type.equals("Linear")) { m.x0 = downAt[0]; m.y0 = downAt[1]; m.x1 = s[0]; m.y1 = s[1]; }
            else {
                float dxp = (s[0] - downAt[0]) * engine.sourceWidth(), dyp = (s[1] - downAt[1]) * engine.sourceHeight();
                float r = (float) Math.hypot(dxp, dyp);
                m.x0 = downAt[0]; m.y0 = downAt[1];
                m.x1 = Math.max(0.02f, r / engine.sourceWidth()); m.y1 = Math.max(0.02f, r / engine.sourceHeight());
            }
            repaintMasks();
            push();
            if (act == MotionEvent.ACTION_UP) { downAt = null; remember(); }
        }
        return true;
    }

    // ---------------------------------------------------------------- a look from a picture

    private void lookFromPicture() {
        a.pickFile(new MainActivity.Picked() {
            public void picked(final Uri u, final String name) {
                status.setText("Making a look from " + (name == null ? "the picture" : name));
                status.setVisibility(View.VISIBLE);
                new Thread(new Runnable() {
                    public void run() {
                        try {
                            BitmapFactory.Options o = new BitmapFactory.Options();
                            o.inJustDecodeBounds = true;
                            InputStream in = a.getContentResolver().openInputStream(u);
                            try { BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
                            int sample = 1;
                            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 256) sample *= 2;
                            BitmapFactory.Options d2 = new BitmapFactory.Options();
                            d2.inSampleSize = sample;
                            in = a.getContentResolver().openInputStream(u);
                            Bitmap ref;
                            try { ref = BitmapFactory.decodeStream(in, null, d2); } finally { in.close(); }
                            if (ref == null) throw new Exception("That file isn't a picture AlphaLink can read");
                            int[] rp = new int[ref.getWidth() * ref.getHeight()];
                            ref.getPixels(rp, 0, ref.getWidth(), 0, 0, ref.getWidth(), ref.getHeight());
                            byte[] table = Looks.fromPicture(small, rp);
                            String base = name == null ? "picture" : name.replaceAll("\\.[A-Za-z0-9]+$", "");
                            final Looks.Look l = Looks.addMade(a, "Look from " + base, table);
                            ui.post(new Runnable() {
                                public void run() {
                                    status.setVisibility(View.GONE);
                                    params.look = l.name;
                                    params.lookMix = 0.8f;
                                    applyLook(); push(); remember(); refresh();
                                    Page.tell(a, "Made " + l.name, l.description + " It's in your looks now, for any photo. Strength is at 80%.");
                                }
                            });
                        } catch (final Exception e) {
                            ui.post(new Runnable() { public void run() { status.setVisibility(View.GONE); Page.tell(a, "Couldn't make a look", String.valueOf(e.getMessage())); } });
                        }
                    }
                }, "look-from-picture").start();
            }
        });
    }

    // ---------------------------------------------------------------- slider

    /** A slider in AlphaLink's look: name and value above, a track with the centre marked. Double-tap resets. */
    static final class Slider extends View {
        interface Change { void changed(float v, boolean done); }

        private final String label, unit;
        private final float min, max, def;
        private float value;
        private final Change cb;
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), val = new Paint(Paint.ANTI_ALIAS_FLAG), track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                knob = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG), pill = new Paint(Paint.ANTI_ALIAS_FLAG), tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF box = new android.graphics.RectF();
        private final android.view.GestureDetector taps;
        private boolean dragging, pen;
        private float downX, downValue;

        Slider(android.content.Context c, String label, float min, float max, float def, String unit, float value, Change cb) {
            super(c);
            this.label = label; this.min = min; this.max = max; this.def = def; this.unit = unit; this.value = value; this.cb = cb;
            float d = c.getResources().getDisplayMetrics().density;
            text.setColor(Ui.D.TEXT); text.setTextSize(14 * d); text.setTypeface(Ui.MEDIUM);
            val.setTextSize(13 * d); val.setTextAlign(Paint.Align.CENTER); val.setTypeface(Ui.MEDIUM);
            track.setColor(Ui.D.TRACK); track.setStrokeWidth(6 * d); track.setStrokeCap(Paint.Cap.ROUND);
            fill.setColor(Ui.MARKER_FILL); fill.setStrokeWidth(6 * d); fill.setStrokeCap(Paint.Cap.ROUND);
            knob.setColor(0xFFFFFFFF);
            knob.setShadowLayer(3 * d, 0, 1 * d, 0x55000000);
            ring.setColor(Ui.MARKER_FILL); ring.setStyle(Paint.Style.STROKE); ring.setStrokeWidth(3 * d);
            pill.setColor(Ui.D.SURFACE_2);
            tick.setColor(Ui.D.SECONDARY);
            taps = new android.view.GestureDetector(c, new android.view.GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDoubleTap(MotionEvent e) { set(Slider.this.def, true); return true; }
            });
            setContentDescription(label);
            setTooltipText(label + " " + shown());
        }

        private String shown() { return format(value, min, unit); }

        /** A value as people read it: +0.4 for exposure, +12 for most, 210° for a hue. */
        static String format(float value, float min, String unit) {
            if (unit.equals("ev")) return String.format(Locale.US, "%+.1f", value);
            if (unit.equals("°")) return String.format(Locale.US, "%+.1f°", value);
            if (unit.equals("×")) return String.format(Locale.US, "%.1f×", value);
            if (unit.equals("stops")) return String.format(Locale.US, "%.1f stops", value);
            if (unit.equals("hue")) return Math.round(value) + "°";
            int pct = Math.round(value * 100);
            return min < 0 ? String.format(Locale.US, "%+d", pct) : String.valueOf(pct);
        }

        /** Rounds to the setting's step. */
        static float snap(float v, String unit) {
            float step = unit.equals("ev") || unit.equals("stops") ? 0.05f : unit.equals("°") ? 0.1f : unit.equals("hue") ? 1f : 0.01f;
            return Math.round(v / step) * step;
        }

        /** Moves the knob without telling anyone: the value changed elsewhere. */
        void setValue(float v) {
            value = v;
            invalidate();
        }

        /** How far a finger moves the ruler for the whole range: one and a half widths, for fine steps. */
        private float span() { return Math.max(1, getWidth() * 1.5f); }

        /**
         * A ruler, as in Google Photos and Lightroom: ticks slide under a fixed yellow mark, so a
         * drag nudges the value from where it is (nothing jumps to the finger). The name and the
         * value sit above the mark; a yellow bar runs from zero to it. Double-tap: back to zero.
         */
        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight(), cx = w / 2;
            boolean changed = Math.abs(value - def) > 1e-3;
            float range = max - min, k = span() / range;
            float y0 = h - 24 * d, y1 = h - 8 * d; // the ticks' band
            // the name, quiet, and the value, bright, centred over the mark
            String v = shown();
            text.setTextSize(12.5f * d); text.setColor(Ui.D.SECONDARY); text.setTypeface(Ui.MEDIUM);
            val.setTextSize(14 * d); val.setColor(dragging ? Ui.D.MARKER : changed ? Ui.D.MARKER : Ui.D.TEXT); val.setTextAlign(Paint.Align.LEFT);
            float lw = text.measureText(label), gap = 8 * d, vw = val.measureText(v), tx = cx - (lw + gap + vw) / 2;
            c.drawText(label, tx, 17 * d, text);
            c.drawText(v, tx + lw + gap, 17.5f * d, val);
            float xMin = cx + (min - value) * k, xMax = cx + (max - value) * k;
            if (unit.equals("hue")) { // the colours themselves slide under the mark
                int[] cols = new int[13];
                for (int i = 0; i <= 12; i++) cols[i] = android.graphics.Color.HSVToColor(new float[] { i * 30f, 0.75f, 0.95f });
                Paint rb = new Paint(Paint.ANTI_ALIAS_FLAG);
                rb.setShader(new android.graphics.LinearGradient(xMin, 0, xMax, 0, cols, null, android.graphics.Shader.TileMode.CLAMP));
                c.drawRoundRect(new android.graphics.RectF(xMin, y1 - 4 * d, xMax, y1), 2 * d, 2 * d, rb);
            }
            int n = 40;
            for (int i = 0; i <= n; i++) {
                float t = min + range * i / n, x = cx + (t - value) * k;
                if (x < -4 * d || x > w + 4 * d) continue;
                boolean major = i % 5 == 0;
                float edge = Math.min(1f, Math.min(x, w - x) / (w * 0.22f)); // fades out towards the sides
                tick.setColor(Ui.D.SECONDARY);
                tick.setAlpha((int) (255 * Math.max(0, edge) * (major ? 0.9f : 0.45f)));
                tick.setStrokeWidth((major ? 1.6f : 1.1f) * d);
                c.drawLine(x, major ? y0 : y0 + 5 * d, x, unit.equals("hue") ? y1 - 6 * d : y1, tick);
            }
            // zero: a dot, and the bar from it to the mark
            float zx = cx + (def - value) * k;
            if (Math.abs(zx - cx) > 1) {
                fill.setStrokeWidth(3 * d);
                c.drawLine(Math.max(0, Math.min(zx, cx)), y1 + 4 * d, Math.min(w, Math.max(zx, cx)), y1 + 4 * d, fill);
            }
            tick.setAlpha(255);
            tick.setColor(Ui.D.TEXT);
            if (zx > 0 && zx < w) c.drawCircle(zx, y0 - 5 * d, 2 * d, tick);
            // the mark
            ring.setStyle(Paint.Style.FILL);
            c.drawRoundRect(new android.graphics.RectF(cx - 1.5f * d, y0 - 4 * d, cx + 1.5f * d, y1 + 6 * d), 1.5f * d, 1.5f * d, ring);
        }

        private void set(float v, boolean done) {
            v = snap(v, unit);
            v = v < min ? min : v > max ? max : v;
            if (Math.round((v - min) / (max - min) * 8) != Math.round((value - min) / (max - min) * 8))
                performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); // a light tick at each big tick
            float near = (max - min) * 0.015f; // a gentle stop at zero
            if (Math.abs(v - def) < near && Math.abs(value - def) >= near) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            if (Math.abs(v - def) < near * 0.5f) v = def;
            value = v;
            setTooltipText(label + " " + shown());
            invalidate();
            cb.changed(v, done);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (taps.onTouchEvent(e)) return true;
            // dragging the ticks left raises the value, as on a dial; the S Pen in finer steps
            float v = downValue - (max - min) * (pen ? 0.3f : 1f) * (e.getX() - downX) / span();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    dragging = true;
                    pen = e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS;
                    downX = e.getX();
                    downValue = value;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(e.getX() - downX) > 2) set(v, false);
                    return true;
                case MotionEvent.ACTION_UP:
                    dragging = false;
                    if (Math.abs(e.getX() - downX) > 2) set(v, true); else invalidate();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    cb.changed(value, true);
                    return true;
            }
            return false;
        }
    }
}
