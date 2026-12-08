package com.instanttransfer.phone;

import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Full-screen photo viewer. Pinch or double-tap to zoom; zooming in loads the full-resolution JPEG
 * so focus can be checked at 100%. Swipe or use the filmstrip to move between frames.
 */
public class Viewer implements ZoomImageView.Listener {
    private final MainActivity a;
    private final Dialog d;
    private final ZoomImageView img;
    private final TextView name, when, zoomNote, getPill, fitBtn;
    private final LinearLayout top, bottom, strip, pickAct, rejectAct;
    private final View back;
    private FrameLayout.LayoutParams fitLp;
    private final HorizontalScrollView stripScroll;
    private int index;
    private final List<Photo> items;   // snapshot: the grid may re-filter while the viewer is open
    private boolean jpgOn, rawOn, barsShown = true;
    private FrameLayout root;
    private boolean fullLoaded, fullLoading;
    /** Opened on a stack (a burst or similar shots): its shots, else null. */
    private final java.util.List<Photo> stack;

    /** Opens on one burst only: swipe through it to pick the keeper. */
    public Viewer(MainActivity activity, List<Photo> only, int start) {
        this(activity, start, only);
    }

    public Viewer(MainActivity activity, int start) {
        this(activity, start, null);
    }

    private Viewer(MainActivity activity, int start, List<Photo> only) {
        a = activity;
        index = start;
        items = new java.util.ArrayList<Photo>(only != null ? only : a.shown);
        stack = only != null && only.size() > 1 ? new java.util.ArrayList<Photo>(only) : null;
        String f = a.store.format();
        jpgOn = f.equals(Store.FORMAT_JPG) || f.equals(Store.FORMAT_BOTH);
        rawOn = f.equals(Store.FORMAT_RAW) || f.equals(Store.FORMAT_BOTH);

        d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout root = new FrameLayout(a) {
            private boolean penDown, edge, edgeMaybe;
            private float px, py, ex, ey;

            /** S Pen button held and tapped anywhere on the photo: pick or un-pick it. */
            @Override
            public boolean dispatchTouchEvent(android.view.MotionEvent e) {
                boolean pen = e.getToolType(0) == android.view.MotionEvent.TOOL_TYPE_STYLUS
                        && (e.getButtonState() & (android.view.MotionEvent.BUTTON_STYLUS_PRIMARY | android.view.MotionEvent.BUTTON_SECONDARY)) != 0;
                int act = e.getActionMasked();
                if (act == android.view.MotionEvent.ACTION_DOWN && pen) { penDown = true; px = e.getX(); py = e.getY(); return true; }
                if (penDown) {
                    if (act == android.view.MotionEvent.ACTION_UP) {
                        penDown = false;
                        if (Math.hypot(e.getX() - px, e.getY() - py) < dp(24)) setFlag(a.store.flag(photo().id) == 1 ? 0 : 1);
                    } else if (act == android.view.MotionEvent.ACTION_CANCEL) {
                        penDown = false;
                    }
                    return true;
                }
                // right edge, swipe up: pick and go to the next; swipe down: reject and go to the next.
                // The edge only takes a touch once it moves straight up or down: taps and sideways
                // swipes (to the next photo) that start there still reach the photo.
                if (act == android.view.MotionEvent.ACTION_DOWN) {
                    edge = false;
                    edgeMaybe = e.getX() > getWidth() - dp(28) && img.zoom() <= 1.01f
                            && e.getY() > top.getBottom() && (!barsShown || e.getY() < bottom.getTop());
                    ex = e.getX(); ey = e.getY();
                }
                if (edge) {
                    if (act == android.view.MotionEvent.ACTION_UP) {
                        edge = false;
                        float dy = e.getY() - ey;
                        if (dy < -dp(48)) markAndNext(1);
                        else if (dy > dp(48)) markAndNext(-1);
                    } else if (act == android.view.MotionEvent.ACTION_CANCEL) {
                        edge = false;
                    }
                    return true;
                }
                if (edgeMaybe && act == android.view.MotionEvent.ACTION_MOVE) {
                    float dx = Math.abs(e.getX() - ex), dy = Math.abs(e.getY() - ey);
                    int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    if (dx > slop && dx >= dy) {
                        edgeMaybe = false; // sideways: the photo's swipe
                    } else if (dy > slop && dy > 2 * dx) {
                        edgeMaybe = false;
                        edge = true;
                        android.view.MotionEvent c = android.view.MotionEvent.obtain(e);
                        c.setAction(android.view.MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(c); // the photo lets go: no flick to close or to details
                        c.recycle();
                        return true;
                    }
                }
                if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) edgeMaybe = false;
                return super.dispatchTouchEvent(e);
            }
        };
        root.setBackgroundColor(Ui.D.BLACK);
        this.root = root;
        img = new ZoomImageView(a);
        img.setListener(this);
        root.addView(img, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        // top bar: back, when it was taken and which files, details and more
        // floating over the photo: back in its own frosted circle, the when and what in a capsule,
        // the actions in another
        top = Ui.row(a);
        top.setPadding(dp(10), dp(8), dp(10), dp(8));
        View backWrap = Ui.D.roundButton(a, Icon.BACK, "Back to the library");
        back = ((android.view.ViewGroup) backWrap).getChildAt(0);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); }
        });
        top.addView(backWrap, Ui.lp(dp(44), dp(44)));
        LinearLayout nt = Ui.column(a);
        nt.setPadding(dp(14), dp(5), dp(16), dp(6));
        Ui.D.floating(nt, dp(22));
        name = Ui.text(a, 16, Ui.D.TEXT, true);
        when = Ui.text(a, 12.5f, Ui.D.SECONDARY, false);
        when.setPadding(0, dp(3), 0, 0);
        nt.addView(name);
        nt.addView(when);
        FrameLayout ntBox = new FrameLayout(a); // takes the free width; the capsule hugs its text inside it
        ntBox.setPadding(dp(8), 0, dp(8), 0);
        ntBox.setClipToPadding(false);
        ntBox.addView(nt, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.START | Gravity.CENTER_VERTICAL));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        when.setSingleLine(true);
        when.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(ntBox, Ui.weight(1));
        editedChip = Ui.text(a, 13, Ui.D.TEXT, true);
        editedChip.setGravity(Gravity.CENTER);
        editedChip.setMinHeight(dp(44));
        editedChip.setMinimumHeight(dp(44));
        editedChip.setPadding(dp(16), 0, dp(16), 0);
        Ui.D.floating(editedChip, dp(22));
        Ui.haptic(editedChip);
        editedChip.setTooltipText("See the edited copy");
        editedChip.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { EditView.open(a, photo(), -1); } });
        LinearLayout.LayoutParams ecl = Ui.lp(Ui.WRAP, Ui.WRAP);
        ecl.rightMargin = dp(8);
        top.addView(editedChip, ecl);
        LinearLayout acts = Ui.row(a);
        Ui.D.floating(acts, dp(22));
        View info = Ui.iconButton(a, Icon.INFO, Ui.D.TEXT, "Details");
        info.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { details(); } });
        acts.addView(info, Ui.lp(dp(44), dp(44)));
        View more = Ui.iconButton(a, Icon.MORE, Ui.D.TEXT, "More actions");
        more.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { moreActions(); } });
        acts.addView(more, Ui.lp(dp(44), dp(44)));
        top.addView(acts, Ui.lp(Ui.WRAP, dp(44)));
        root.addView(top, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP));

        // Shown while zoomed: current zoom as % of the original's pixels; tap to fit the whole photo
        fitBtn = Ui.text(a, 14, Ui.D.TEXT, true);
        fitBtn.setGravity(Gravity.CENTER);
        fitBtn.setMinHeight(dp(48));
        fitBtn.setPadding(dp(16), 0, dp(16), 0);
        Ui.D.floating(fitBtn, dp(24));
        fitBtn.setVisibility(View.GONE);
        fitBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { img.reset(); }
        });
        fitLp = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM | Gravity.RIGHT);
        fitLp.setMargins(0, 0, dp(16), dp(200));
        root.addView(fitBtn, fitLp);

        zoomNote = Ui.text(a, 12.5f, Ui.D.TEXT, true);
        Ui.D.floating(zoomNote, dp(14));
        zoomNote.setPadding(dp(12), dp(6), dp(12), dp(6));
        zoomNote.setVisibility(View.GONE);
        FrameLayout.LayoutParams zlp = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        zlp.topMargin = dp(84);
        root.addView(zoomNote, zlp);

        // bottom: what to get, the filmstrip, then five actions in the thumb zone
        bottom = Ui.column(a);
        bottom.setClipChildren(false);
        bottom.setClipToPadding(false);
        getPill = Ui.text(a, 14, Ui.D.ON_MARKER, true);
        getPill.setGravity(Gravity.CENTER);
        getPill.setMinHeight(dp(44));
        getPill.setPadding(dp(20), 0, dp(20), 0);
        getPill.setElevation(dp(4));
        getPill.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { primaryClicked(); } });
        LinearLayout.LayoutParams gl = Ui.lp(Ui.WRAP, Ui.WRAP);
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.bottomMargin = dp(12);
        bottom.addView(getPill, gl);
        stripScroll = new HorizontalScrollView(a);
        stripScroll.setHorizontalScrollBarEnabled(false);
        stripScroll.setClipToPadding(false);
        strip = Ui.row(a);
        strip.setPadding(dp(16), dp(6), dp(16), dp(6));
        strip.setGravity(Gravity.CENTER_VERTICAL);
        stripScroll.addView(strip);
        bottom.addView(stripScroll);
        // the actions: a frosted dock floating clear of the edges
        LinearLayout bar = Ui.row(a);
        bar.setPadding(dp(6), dp(4), dp(6), dp(4));
        Ui.D.floating(bar, dp(30));
        barAction(bar, Icon.EDIT, "Edit", Ui.D.TEXT, new Runnable() {
            public void run() { // with edits already: their own gallery, to pick one or start a new one
                if (Edits.count(a.store, photo().id) > 0) new EditsPage(a, photo()).show();
                else Editor.open(a, photo());
            }
        });
        pickAct = barAction(bar, Icon.STAR, "Pick", Ui.D.TEXT, new Runnable() { public void run() { setFlag(a.store.flag(photo().id) == 1 ? 0 : 1); } });
        rejectAct = barAction(bar, Icon.REJECT, "Reject", Ui.D.TEXT, new Runnable() { public void run() { setFlag(a.store.flag(photo().id) == -1 ? 0 : -1); } });
        barAction(bar, Icon.SHARE, "Share", Ui.D.TEXT, new Runnable() { public void run() { a.shareShot(photo()); } });
        barAction(bar, Icon.DELETE, "Delete", Ui.D.TEXT, new Runnable() { public void run() { delete(); } });
        LinearLayout.LayoutParams barl = Ui.lp(Ui.MATCH, Ui.WRAP);
        barl.setMargins(dp(14), dp(8), dp(14), 0);
        bottom.addView(bar, barl);
        root.addView(bottom, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));

        // bars sit clear of the status and navigation bars; the photo stays full-bleed
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                top.setPadding(dp(10) + in.getSystemWindowInsetLeft(), dp(8) + in.getSystemWindowInsetTop(), dp(10) + in.getSystemWindowInsetRight(), dp(8));
                bottom.setPadding(in.getSystemWindowInsetLeft(), dp(8), in.getSystemWindowInsetRight(), dp(12) + in.getSystemWindowInsetBottom());
                return in;
            }
        });

        d.setContentView(root);
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface di) {
                if (a.viewer == Viewer.this) a.viewer = null;
                img.removeCallbacks(preloadFull);
                a.thumbs.releaseFull();
            }
        });
    }

    Dialog dialog() { return d; }

    public void show() {
        a.viewer = this;
        load();
        d.show();
        Ui.bars(d.getWindow(), Ui.light);
    }

    private int dp(float v) {
        return Ui.dp(a, v);
    }

    private Photo photo() {
        return items.get(index);
    }

    private TextView editedChip;

    private LinearLayout barAction(LinearLayout bar, String icon, String label, int color, final Runnable r) {
        LinearLayout b = Ui.barAction(a, icon, label, color);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        bar.addView(b, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        return b;
    }

    /** Swaps a bar action's icon, label and colour (Pick and Picked). */
    private void setAction(LinearLayout b, String icon, String label, int color) {
        b.getChildAt(0).setBackground(new Icon(icon, color));
        TextView t = (TextView) b.getChildAt(1);
        t.setText(label);
        t.setTextColor(color);
        b.setContentDescription(label);
    }

    /** Marks the shot from the right edge, then moves on to the next one. */
    private void markAndNext(int f) {
        Photo p = photo();
        if (a.store.flag(p.id) == f) { setFlag(0); note(f == 1 ? "Pick cleared" : "Reject cleared", 1200); return; }
        setFlag(f);
        img.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
        note(f == 1 ? "Picked" : "Rejected", 1000);
        if (index < items.size() - 1)
            img.postDelayed(new Runnable() { public void run() { if (index < items.size() - 1) { index++; load(); } } }, 220);
    }

    private void load() {
        final Photo p = photo();
        fullLoaded = false;
        fullLoading = false;
        zoomNote.setVisibility(View.GONE);
        name.setText(new SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(new Date(p.time)));
        boolean hasEdit = EditView.latest(a.store, p.id) != null;
        editedChip.setVisibility(hasEdit ? View.VISIBLE : View.GONE);
        if (hasEdit) {
            boolean h = Edits.latestHdr(a.store, p.id);
            editedChip.setText(h ? "HDR edit" : "Edited");
            editedChip.setTextColor(h ? Ui.D.MARKER : Ui.D.TEXT);
        }
        img.setFullWidth(0);
        final int side = previewSide();
        Bitmap ready = a.thumbs.cachedUpright(p, side); // loaded ahead: sharp at once
        if (ready != null) {
            img.show(ready);
            img.setFullWidth(shownWidth(6000, a.thumbs.rotation(p), ready)); // a5100 frames are 6000 px on the long side
        } else {
            Bitmap placeholder = a.thumbs.cachedThumb(p); // never a black screen: the grid's thumbnail until the preview lands
            if (placeholder != null) img.show(ThumbLoader.turn(placeholder, a.thumbs.rotation(p)));
            else img.setImageDrawable(null);
            a.thumbs.upright(p, side, new ThumbLoader.BitmapCallback() {
                public void onBitmap(Bitmap b, int w) {
                    if (photo() != p) return;
                    if (b != null) {
                        img.show(b);
                        img.setFullWidth(shownWidth(6000, a.thumbs.rotation(p), b));
                        return;
                    }
                    a.thumbs.fetchPreview(p, side, new ThumbLoader.BitmapCallback() { // none of its own: the kept thumbnail
                        public void onBitmap(Bitmap t, int fw) {
                            if (photo() == p && t != null) img.show(ThumbLoader.turn(t, a.thumbs.rotation(p)));
                        }
                    });
                }
            }, true);
        }
        if (a.store.opt("prefetch") && !Hub.lowBattery()) {
            // the next swipe in either direction is already in memory, upright
            boolean roomy = Runtime.getRuntime().maxMemory() >= (384L << 20);
            for (int k : roomy ? new int[] {1, -1, 2, -2} : new int[] {1, -1}) {
                int i = index + k;
                if (i >= 0 && i < items.size()) a.thumbs.upright(items.get(i), side, null, false);
            }
            img.removeCallbacks(preloadFull);
            img.postDelayed(preloadFull, 1200);
        }
        buildStrip();
        refresh();
    }

    /**
     * Staying on a photo for a moment loads its full-resolution JPEG in the background, so zooming
     * in is sharp straight away. From the phone's own copy if it has one; over Wi-Fi only while no
     * transfer is running, so it never slows an import down.
     */
    private final Runnable preloadFull = new Runnable() {
        public void run() {
            Photo p = photo();
            if (!d.isShowing() || !p.hasJpg() || fullLoaded) return;
            if (a.importer.busy() && a.thumbs.localJpeg(p) == null) return;
            a.thumbs.fetchFull(p, null);
        }
    };

    private void buildStrip() {
        strip.removeAllViews();
        final List<Photo> list = items;
        int from = Math.max(0, index - 8), to = Math.min(list.size() - 1, index + 8);
        for (int i = from; i <= to; i++) {
            final int k = i;
            ImageView t = new ImageView(a);
            t.setScaleType(ImageView.ScaleType.CENTER_CROP);
            boolean cur = i == index;
            t.setAlpha(cur ? 1f : 0.75f);
            t.setBackground(cur ? Ui.outline(Ui.D.SURFACE_2, Ui.MARKER_FILL, dp(2), dp(10)) : Ui.round(Ui.D.SURFACE_2, dp(8)));
            t.setClipToOutline(true);
            t.setPadding(cur ? dp(3) : 0, cur ? dp(3) : 0, cur ? dp(3) : 0, cur ? dp(3) : 0);
            a.thumbs.thumb(list.get(i), t, false);
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    index = k;
                    load();
                }
            });
            LinearLayout.LayoutParams lp = Ui.lp(cur ? dp(48) : dp(30), cur ? dp(48) : dp(40));
            lp.rightMargin = dp(4);
            strip.addView(t, lp);
        }
        final int centre = index - from;
        stripScroll.post(new Runnable() {
            public void run() {
                stripScroll.smoothScrollTo(Math.max(0, centre * dp(34) - stripScroll.getWidth() / 2 + dp(40)), 0);
            }
        });
    }

    /** Pick (1), reject (-1) or clear (0) the shot on screen. */
    private void setFlag(int f) {
        a.store.setFlag(photo().id, f);
        refresh();
        a.refreshGrid();
    }

    /** Updates the marks, the files line and the Get pill; called again when an import finishes. */
    public void refresh() {
        Photo p = photo();
        int flag = a.store.flag(p.id);
        setAction(pickAct, flag == 1 ? Icon.STAR_FILLED : Icon.STAR, flag == 1 ? "Picked" : "Pick", flag == 1 ? Ui.D.MARKER : Ui.D.TEXT);
        setAction(rejectAct, Icon.REJECT, flag == -1 ? "Rejected" : "Reject", flag == -1 ? Ui.D.ALERT : Ui.D.TEXT);
        boolean haveJ = a.store.isImported(p.id + ".JPG"), haveR = a.store.isImported(p.id + ".ARW");
        String files = p.hasJpg() && p.hasRaw() ? "RAW + JPG" : p.hasRaw() ? "RAW" : p.pictureType();
        String here = PhoneShots.is(p) ? "from this phone"
                : haveJ && haveR ? "both on phone" : haveJ ? "JPG on phone" : haveR ? "RAW on phone" : a.thumbs.live(p) ? "on the camera" : "camera offline";
        String inStack = stack == null ? "" : (index + 1) + " of " + stack.size() + (a.topPick(stack) == p ? " · top pick" : "") + " · ";
        when.setText(inStack + files + " · " + here);

        boolean wantJ = jpgOn && p.hasJpg(), wantR = rawOn && p.hasRaw();
        if (!wantJ && !wantR) { wantJ = p.hasJpg(); wantR = !p.hasJpg(); } // the format asks for a file this shot doesn't have
        boolean needJ = wantJ && !haveJ, needR = wantR && !haveR;
        boolean queued = a.importer.isPending(p.id + ".JPG") || a.importer.isPending(p.id + ".ARW");
        if (queued) {
            getPill.setText("Getting…");
            getPill.setTextColor(Ui.D.TEXT);
            getPill.setBackground(Ui.D.glass(a, dp(22)));
            getPill.setEnabled(false);
            getPill.setVisibility(View.VISIBLE);
        } else if ((needJ || needR) && a.thumbs.live(p)) {
            long size = (needJ ? p.jpg : 0) + (needR ? p.raw : 0);
            getPill.setText((needJ && needR ? "Get both" : needJ ? "Get JPG" : "Get RAW") + " · " + MainActivity.mb(size));
            getPill.setTextColor(Ui.D.ON_MARKER);
            getPill.setBackground(Ui.round(Ui.MARKER_FILL, dp(22)));
            getPill.setEnabled(true);
            getPill.setVisibility(View.VISIBLE);
        } else {
            getPill.setVisibility(View.GONE);
        }
    }

    /** Details: when, which files and where they are, the camera, the place. */
    private void details() {
        final Photo p = photo();
        final Sheet s = new Sheet(a);
        s.title(p.base, null, null);
        s.action(Icon.FILE, new SimpleDateFormat("EEEE d MMMM yyyy, HH:mm:ss", Locale.getDefault()).format(new Date(p.time)), "Taken, by the camera's clock", Ui.TEXT, new Runnable() { public void run() {} });
        if (p.hasJpg()) s.action(Icon.GET, p.pictureType() + " · " + MainActivity.mb(p.jpg), PhoneShots.is(p) || a.store.isImported(p.id + ".JPG") ? "On this phone" : "On the camera", Ui.TEXT,
                new Runnable() { public void run() {
                    Uri u = a.store.importedUri(p.id + ".JPG");
                    if (u == null) return;
                    String m = null;
                    try { m = a.getContentResolver().getType(u); } catch (Exception ignored) {}
                    a.openInGallery(u, m != null ? m : "image/jpeg");
                } });
        if (p.hasRaw()) s.action(Icon.GET, "RAW · " + MainActivity.mb(p.raw), a.store.isImported(p.id + ".ARW") ? "On this phone" : "On the camera", Ui.TEXT,
                new Runnable() { public void run() {} });
        Cameras.Cam c = Cameras.get(a.store, p.cam);
        if (PhoneShots.is(p)) s.action(Icon.PHONE, "From this phone", p.base + ", left where it is", Ui.TEXT, new Runnable() { public void run() {} });
        else s.action(Icon.CAMERA, c != null ? c.label() : "Camera", p.folder + "/" + p.base + " on its card", Ui.TEXT, new Runnable() { public void run() {} });
        String check = Culling.describe(a.store, p.id);
        s.action(Icon.AUTO, check != null ? check : "Not checked yet", check != null ? "Blur and eyes, judged within its shoot. Tap to check again" : "Tap to check for blur and closed eyes", Ui.TEXT,
                new Runnable() { public void run() { s.dismiss(); a.checkShots(java.util.Collections.singletonList(p)); } });
        final double[] g = a.store.gps(p.id);
        if (g != null) s.action(Icon.PIN, "Open in Maps", String.format(Locale.US, "%.4f, %.4f", g[0], g[1]), Ui.MARKER,
                new Runnable() { public void run() { s.dismiss(); Geo.openMap(a, g[0], g[1], p.base); } });
        s.show();
    }

    /** The less frequent actions, in one sheet. */
    private void moreActions() {
        final Photo p = photo();
        final Sheet s = new Sheet(a);
        s.title("More", null, null);
        if (stack != null) {
            boolean top = a.topPick(stack) == p;
            if (!top) s.action(Icon.STAR, "Make this the top pick", "The library shows this one on the stack", Ui.MARKER, new Runnable() {
                public void run() { s.dismiss(); a.setTopPick(stack, p); a.toast("Top pick of " + stack.size()); }
            });
            s.action(Icon.CHECK, "Keep this one only", "Top pick and picked; the other " + (stack.size() - 1) + " are rejected (nothing is deleted)", Ui.TEXT, new Runnable() {
                public void run() {
                    s.dismiss();
                    for (Photo q : stack) a.store.setFlag(q.id, q == p ? 1 : -1);
                    a.setTopPick(stack, p);
                    a.toast("Kept 1, rejected " + (stack.size() - 1));
                    refresh();
                }
            });
        }
        final Uri u = uri(p);
        if (u != null) s.action(Icon.FILE, "Open in Gallery", "The phone's own copy", Ui.TEXT, new Runnable() { public void run() { s.dismiss(); a.openInGallery(u, mime(p)); } });
        if (EditView.latest(a.store, p.id) != null) s.action(Icon.EDIT, "See the edited copies", "Look at and share your saved edits, without the editor", Ui.TEXT,
                new Runnable() { public void run() { s.dismiss(); EditView.open(a, p, -1); } });
        s.action(Icon.ROTATE, "Turn a quarter", "Remembered, and written into the phone's copy", Ui.TEXT, new Runnable() { public void run() { s.dismiss(); rotate(); } });
        if (p.hasRaw()) s.action(Icon.COPY, "Save as DNG", "The RAW for Lightroom or Snapseed, in Pictures/AlphaLink/RAW", Ui.TEXT, new Runnable() { public void run() { s.dismiss(); saveDng(p); } });
        if (a.thumbs.live(p)) {
            if (p.hasJpg() && !a.store.isImported(p.id + ".JPG")) s.action(Icon.GET, "Get the JPG · " + MainActivity.mb(p.jpg), null, Ui.TEXT,
                    new Runnable() { public void run() { s.dismiss(); getOnly("JPG"); } });
            if (p.hasRaw() && !a.store.isImported(p.id + ".ARW")) s.action(Icon.GET, "Get the RAW · " + MainActivity.mb(p.raw), null, Ui.TEXT,
                    new Runnable() { public void run() { s.dismiss(); getOnly("ARW"); } });
        }
        final double[] g = a.store.gps(p.id);
        if (g != null) s.action(Icon.MAP, "Show on a map", null, Ui.TEXT, new Runnable() { public void run() { s.dismiss(); Geo.openMap(a, g[0], g[1], p.base); } });
        s.show();
    }

    private void getOnly(String ext) {
        java.util.List<Importer.Job> jobs = new java.util.ArrayList<Importer.Job>();
        jobs.add(new Importer.Job(photo(), ext));
        a.enqueueJobs(jobs);
        refresh();
    }

    /** Deletes this shot from the camera, after asking; the viewer moves on to the next one. */
    private void delete() {
        final Photo p = photo();
        java.util.List<Photo> one = new java.util.ArrayList<Photo>();
        one.add(p);
        a.confirmDelete(one, new Runnable() {
            public void run() {
                items.remove(p);
                if (items.isEmpty()) { d.dismiss(); return; }
                index = Math.min(index, items.size() - 1);
                load();
            }
        });
    }

    private void primaryClicked() {
        Photo p = photo();
        boolean wantJ = jpgOn && p.hasJpg(), wantR = rawOn && p.hasRaw();
        if (!wantJ && !wantR) { wantJ = p.hasJpg(); wantR = !p.hasJpg(); }
        java.util.List<Importer.Job> jobs = new java.util.ArrayList<Importer.Job>();
        if (wantJ && !a.store.isImported(p.id + ".JPG")) jobs.add(new Importer.Job(p, "JPG"));
        if (wantR && !a.store.isImported(p.id + ".ARW")) jobs.add(new Importer.Job(p, "ARW"));
        a.enqueueJobs(jobs);
        refresh();
    }

    private Uri uri(Photo p) {
        Uri u = a.store.importedUri(p.id + ".JPG");
        return u != null ? u : a.store.importedUri(p.id + ".ARW");
    }

    private String mime(Photo p) {
        return a.store.importedUri(p.id + ".JPG") != null ? "image/jpeg" : "image/x-sony-arw";
    }

    // ---------------------------------------------------------------- ZoomImageView.Listener

    public void onSwipe(int dir) {
        if (!a.store.opt("swipe")) return;
        int next = index + dir;
        if (next >= 0 && next < items.size()) {
            index = next;
            load();
        }
    }

    public boolean canSwipe(int dir) {
        int next = index + dir;
        return a.store.opt("swipe") && next >= 0 && next < items.size();
    }

    public void onSwipeDown() {
        d.dismiss();
    }

    public void onSwipeUp() {
        details();
    }

    /** A tap hides the bars and dims the canvas to black, for the photo alone; another brings them back. */
    public void onTap() {
        barsShown = !barsShown;
        fade(top, barsShown);
        fade(bottom, barsShown);
        int from = barsShown ? 0xFF000000 : Ui.D.BLACK, to = barsShown ? Ui.D.BLACK : 0xFF000000;
        if (from != to) {
            android.animation.ValueAnimator va = android.animation.ValueAnimator.ofArgb(from, to);
            va.setDuration(220);
            va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator v) { root.setBackgroundColor((Integer) v.getAnimatedValue()); }
            });
            va.start();
            Ui.bars(d.getWindow(), Ui.light && barsShown);
        }
        placeFit();
    }

    private void fade(final View v, final boolean in) {
        v.animate().cancel();
        if (in) {
            v.setVisibility(View.VISIBLE);
            v.setAlpha(0f);
            v.animate().alpha(1f).setDuration(180).setListener(null).start();
        } else {
            v.animate().alpha(0f).setDuration(150).withEndAction(new Runnable() {
                public void run() { if (!barsShown) v.setVisibility(View.GONE); }
            }).start();
        }
    }

    private void placeFit() {
        int above = barsShown ? bottom.getHeight() + dp(12) : dp(28);
        fitLp.setMargins(0, 0, dp(16), above);
        fitBtn.setLayoutParams(fitLp);
    }

    public void onZoom(float zoom, float actualPercent) {
        if (zoom > 1.01f) {
            String pct = actualPercent >= 100 ? String.valueOf(Math.round(actualPercent)) : String.format(Locale.US, "%.0f", actualPercent);
            fitBtn.setText(pct + "%   Fit");
            if (fitBtn.getVisibility() != View.VISIBLE) {
                fitBtn.setVisibility(View.VISIBLE);
                placeFit();
            }
        } else {
            fitBtn.setVisibility(View.GONE);
        }
    }

    public void onZoomedIn() {
        final Photo p = photo();
        if (fullLoaded || fullLoading) return;
        if (!p.hasJpg()) {
            // RAW-only shot: develop the real sensor data instead of stretching the 1616 px preview
            fullLoading = true;
            zoomNote.removeCallbacks(hideNote);
            zoomNote.setText("Loading RAW");
            zoomNote.setVisibility(View.VISIBLE);
            RawLoader.load(a, p, new RawLoader.Callback() {
                public void progress(String text) {
                    if (photo() == p) zoomNote.setText(text);
                }

                public void done(Bitmap b, int w) {
                    fullLoading = false;
                    if (photo() != p) return;
                    fullLoaded = true;
                    int deg = a.thumbs.rotation(p);
                    Bitmap u = ThumbLoader.turn(b, deg);
                    if (u != b) b.recycle();
                    img.setFullWidth(shownWidth(w, deg, u));
                    img.upgrade(u);
                    note("Full resolution from RAW", 1800);
                }

                public void failed(String why) {
                    fullLoading = false;
                    if (photo() == p) note("Couldn't develop the RAW: " + why, 3500);
                }
            });
            return;
        }
        fullLoading = true;
        if (!a.thumbs.hasFull(p)) { // a preloaded frame shows without a note
            zoomNote.setText("Loading full resolution");
            zoomNote.setVisibility(View.VISIBLE);
        }
        a.thumbs.fetchFull(p, new ThumbLoader.BitmapCallback() {
            public void onBitmap(Bitmap b, int w) {
                fullLoading = false;
                if (photo() != p) return;
                if (b == null) { note("Couldn't load full resolution. Zoom again to retry", 3000); return; }
                fullLoaded = true;
                int deg = a.thumbs.rotation(p);
                Bitmap u = ThumbLoader.turn(b, deg); // the cached frame stays as it is
                img.setFullWidth(shownWidth(w, deg, u));
                img.upgrade(u);
                note("Full resolution", 1500);
            }
        });
    }

    /**
     * Saves the shot as a DNG in Pictures/AlphaLink/RAW: the ARW's sensor data unchanged, with the
     * a5100's colour matrix, as-shot white balance, crop and Exif, for Lightroom or Snapseed.
     */
    private void saveDng(final Photo p) {
        note("Making DNG", 60000);
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(new Runnable() {
            public void run() {
                String result;
                java.io.File arw = null, out = null;
                try {
                    arw = localArw(p);
                    if (arw == null) {
                        if (!a.thumbs.live(p)) throw new java.io.IOException("Connect to the camera, or get the RAW first");
                        arw = RawLoader.arw(a, p, main, new RawLoader.Callback() {
                            public void progress(String text) { note(text.replace("Loading RAW", "Getting RAW"), 60000); }
                            public void done(Bitmap b, int width) {}
                            public void failed(String why) {}
                        });
                    }
                    main.post(new Runnable() { public void run() { note("Writing DNG", 60000); } });
                    java.io.RandomAccessFile f = new java.io.RandomAccessFile(arw, "r");
                    java.nio.ByteBuffer b = f.getChannel().map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, f.length());
                    RawDeveloper.RawData d = RawDeveloper.decodeRaw(b);
                    out = new java.io.File(a.getCacheDir(), p.base + ".DNG");
                    java.io.FileOutputStream os = new java.io.FileOutputStream(out);
                    try {
                        DngWriter.write(b, d, SonyRaw.whiteBalance(b), "ILCE-5100", a.store.rotation(p.id), os);
                    } finally {
                        os.close();
                        f.close();
                    }
                    d.px = null;
                    String folder = Importer.folderFor(a.store, p.cam, p.time, true);
                    Importer.saveToGallery(a, out, p.base + ".DNG", "image/x-adobe-dng", folder, p.time);
                    result = "Saved " + p.base + ".DNG to " + folder.replaceAll("/$", "");
                } catch (Throwable t) {
                    result = "DNG failed: " + (t.getMessage() == null ? t.toString() : t.getMessage());
                } finally {
                    if (out != null) out.delete();
                    if (arw != null && arw.getName().startsWith("local_")) arw.delete(); // temporary copy
                }
                final String r = result;
                main.post(new Runnable() { public void run() { note(r, 4000); } });
            }
        }, "dng").start();
    }

    /** The phone's own copy of the ARW, copied to the cache so it can be mapped, or null. */
    private java.io.File localArw(Photo p) {
        Uri u = a.store.importedUri(p.id + ".ARW");
        if (u == null || !a.thumbs.exists(u)) return null;
        java.io.File f = new java.io.File(a.getCacheDir(), "local_" + RawLoader.cacheName(p)); // not only the name: another camera can have it too
        if (f.exists() && f.length() == p.raw) return f;
        try {
            java.io.InputStream in = a.getContentResolver().openInputStream(u);
            java.io.OutputStream o = new java.io.FileOutputStream(f);
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            o.close();
            in.close();
            return f;
        } catch (Exception e) {
            f.delete();
            return null;
        }
    }

    /** Full-resolution width of what is on screen, once the frame is turned upright. */
    /** Long side the viewer's previews are decoded for: the screen's. */
    private int previewSide() {
        android.util.DisplayMetrics m = a.getResources().getDisplayMetrics();
        return Math.max(m.widthPixels, m.heightPixels);
    }

    /** What the photo beside this one looks like while a drag shows it: its preview if loaded, else its thumbnail. */
    private String peekId;
    private Bitmap peekBitmap;

    public Bitmap peek(int dir) {
        int i = index + dir;
        if (i < 0 || i >= items.size() || !a.store.opt("swipe")) return null;
        Photo p = items.get(i);
        Bitmap b = a.thumbs.cachedUpright(p, previewSide());
        if (b != null) return b;
        String id = p.id + "@" + a.thumbs.rotation(p);
        if (id.equals(peekId) && peekBitmap != null) return peekBitmap;
        Bitmap t = a.thumbs.cachedThumb(p);
        if (t == null) return null;
        peekId = id;
        peekBitmap = ThumbLoader.turn(t, a.thumbs.rotation(p)); // turned once, not every frame
        return peekBitmap;
    }

    private static float shownWidth(int fullWidth, int deg, Bitmap upright) {
        if (deg % 180 == 0 || upright == null || upright.getHeight() == 0) return fullWidth;
        return fullWidth * (float) upright.getWidth() / upright.getHeight();
    }

    /** Turns the shot a quarter clockwise; remembered, and written into the phone's copy of the JPG. */
    private void rotate() {
        final Photo p = photo();
        a.store.setRotation(p.id, (a.store.rotation(p.id) + 90) % 360);
        load();
        a.refreshGrid();
        final Uri u = a.store.importedUri(p.id + ".JPG");
        if (u != null) {
            final int deg = a.thumbs.rotation(p);
            new Thread(new Runnable() { public void run() { a.thumbs.writeOrientation(u, deg); } }, "orient").start();
        }
    }

    private void note(String s, int ms) {
        zoomNote.setText(s);
        zoomNote.setVisibility(View.VISIBLE);
        zoomNote.removeCallbacks(hideNote);
        zoomNote.postDelayed(hideNote, ms);
    }

    private final Runnable hideNote = new Runnable() {
        public void run() { zoomNote.setVisibility(View.GONE); }
    };
}
