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
    private final TextView name, when, zoomNote, share, gallery, primary, fitBtn, dng;
    private final TextView jpgToggle, rawToggle, pickBtn, rejectBtn, mapBtn;
    private final LinearLayout top, bottom, strip;
    private final View back;
    private FrameLayout.LayoutParams fitLp;
    private final HorizontalScrollView stripScroll;
    private int index;
    private final List<Photo> items;   // snapshot: the grid may re-filter while the viewer is open
    private boolean jpgOn, rawOn, barsShown = true;
    private boolean fullLoaded, fullLoading;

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
        String f = a.store.format();
        jpgOn = f.equals(Store.FORMAT_JPG) || f.equals(Store.FORMAT_BOTH);
        rawOn = f.equals(Store.FORMAT_RAW) || f.equals(Store.FORMAT_BOTH);

        d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout root = new FrameLayout(a) {
            private boolean penDown;
            private float px, py;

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
                return super.dispatchTouchEvent(e);
            }
        };
        root.setBackgroundColor(Ui.BLACK);
        img = new ZoomImageView(a);
        img.setListener(this);
        root.addView(img, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        // top bar: back, name and time, share / open in gallery
        top = Ui.row(a);
        top.setBackgroundColor(0x99000000);
        top.setPadding(dp(64), dp(4), dp(12), dp(4));
        LinearLayout nt = Ui.column(a);
        name = Ui.text(a, 16, Ui.TEXT, true);
        when = Ui.text(a, 12.5f, Ui.SECONDARY, false);
        when.setPadding(0, dp(3), 0, 0);
        nt.addView(name);
        nt.addView(when);
        top.addView(nt, Ui.weight(1));
        TextView turn = Ui.link(a, "Rotate", Ui.TEXT);
        turn.setPadding(dp(10), 0, dp(10), 0);
        turn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { rotate(); }
        });
        dng = Ui.link(a, "DNG", Ui.TEXT);
        dng.setPadding(dp(10), 0, dp(10), 0);
        dng.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { saveDng(photo()); }
        });
        share = Ui.link(a, "Share", Ui.TEXT);
        share.setPadding(dp(10), 0, dp(10), 0);
        gallery = Ui.link(a, "Open in Gallery", Ui.MARKER);
        gallery.setPadding(dp(10), 0, 0, 0);
        top.addView(gallery);
        root.addView(top, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP));

        // Back to the gallery: always on screen, even when the bars are hidden
        back = new Chevron(a);
        back.setBackground(Ui.round(0xB3000000, dp(24)));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); }
        });
        FrameLayout.LayoutParams bk = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.LEFT);
        bk.setMargins(dp(8), dp(6), 0, 0);
        root.addView(back, bk);

        // Shown while zoomed: current zoom as % of the original's pixels; tap to fit the whole photo
        fitBtn = Ui.text(a, 14, Ui.TEXT, true);
        fitBtn.setGravity(Gravity.CENTER);
        fitBtn.setMinHeight(dp(48));
        fitBtn.setPadding(dp(16), 0, dp(16), 0);
        fitBtn.setBackground(Ui.round(0xCC1B1C1E, dp(24)));
        fitBtn.setVisibility(View.GONE);
        fitBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { img.reset(); }
        });
        fitLp = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM | Gravity.RIGHT);
        fitLp.setMargins(0, 0, dp(16), dp(200));
        root.addView(fitBtn, fitLp);

        zoomNote = Ui.text(a, 12.5f, Ui.TEXT, true);
        zoomNote.setBackground(Ui.round(0xB3000000, dp(14)));
        zoomNote.setPadding(dp(12), dp(6), dp(12), dp(6));
        zoomNote.setVisibility(View.GONE);
        FrameLayout.LayoutParams zlp = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        zlp.topMargin = dp(84);
        root.addView(zoomNote, zlp);

        // bottom: filmstrip, then format toggles and the one action
        bottom = Ui.column(a);
        bottom.setBackgroundColor(0x99000000);
        bottom.setPadding(0, dp(10), 0, dp(12));
        stripScroll = new HorizontalScrollView(a);
        stripScroll.setHorizontalScrollBarEnabled(false);
        strip = Ui.row(a);
        strip.setPadding(dp(12), 0, dp(12), 0);
        stripScroll.addView(strip);
        bottom.addView(stripScroll);
        // actions in the thumb zone, like the big gallery apps: edit, share, turn, then marks
        HorizontalScrollView marksScroll = new HorizontalScrollView(a);
        marksScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout marks = Ui.row(a);
        marks.setPadding(dp(12), dp(10), dp(12), 0);
        marksScroll.addView(marks);
        TextView editBtn = Ui.link(a, "Edit", Ui.MARKER);
        editBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { Editor.open(a, photo()); }
        });
        for (TextView t : new TextView[] { editBtn, share, turn, dng }) {
            t.setPadding(dp(14), 0, dp(14), 0);
            LinearLayout.LayoutParams ml = Ui.lp(Ui.WRAP, Ui.WRAP);
            ml.rightMargin = dp(4);
            marks.addView(t, ml);
        }
        pickBtn = Ui.link(a, "Pick", Ui.TEXT);
        rejectBtn = Ui.link(a, "Reject", Ui.TEXT);
        mapBtn = Ui.link(a, "Map", Ui.TEXT);
        for (TextView t : new TextView[] { pickBtn, rejectBtn, mapBtn }) {
            t.setPadding(dp(14), 0, dp(14), 0);
            LinearLayout.LayoutParams ml = Ui.lp(Ui.WRAP, Ui.WRAP);
            ml.rightMargin = dp(8);
            marks.addView(t, ml);
        }
        pickBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { setFlag(a.store.flag(photo().id) == 1 ? 0 : 1); }
        });
        rejectBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { setFlag(a.store.flag(photo().id) == -1 ? 0 : -1); }
        });
        mapBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                double[] g = a.store.gps(photo().id);
                if (g != null) Geo.openMap(a, g[0], g[1], photo().base);
            }
        });
        bottom.addView(marksScroll);
        LinearLayout actions = Ui.row(a);
        actions.setPadding(dp(16), dp(12), dp(16), 0);
        jpgToggle = toggle();
        rawToggle = toggle();
        actions.addView(jpgToggle);
        LinearLayout.LayoutParams rlp = Ui.lp(Ui.WRAP, Ui.WRAP);
        rlp.leftMargin = dp(6);
        actions.addView(rawToggle, rlp);
        primary = Ui.primary(a, "Get");
        LinearLayout.LayoutParams plp = Ui.weight(1);
        plp.leftMargin = dp(10);
        actions.addView(primary, plp);
        bottom.addView(actions);
        root.addView(bottom, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));

        jpgToggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { jpgOn = !jpgOn; refresh(); }
        });
        rawToggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { rawOn = !rawOn; refresh(); }
        });
        primary.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { primaryClicked(); }
        });
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                a.shareShot(photo());
            }
        });
        gallery.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Photo p = photo();
                Uri u = uri(p);
                if (u != null) a.openInGallery(u, mime(p));
            }
        });

        // bars sit clear of the status and navigation bars; the photo stays full-bleed
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                top.setPadding(dp(64) + in.getSystemWindowInsetLeft(), dp(4) + in.getSystemWindowInsetTop(), dp(12), dp(4));
                FrameLayout.LayoutParams bk = (FrameLayout.LayoutParams) back.getLayoutParams();
                bk.setMargins(dp(8) + in.getSystemWindowInsetLeft(), dp(6) + in.getSystemWindowInsetTop(), 0, 0);
                back.setLayoutParams(bk);
                bottom.setPadding(0, dp(10), 0, dp(12) + in.getSystemWindowInsetBottom());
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
    }

    private int dp(float v) {
        return Ui.dp(a, v);
    }

    private Photo photo() {
        return items.get(index);
    }

    private TextView toggle() {
        TextView t = Ui.text(a, 13.5f, Ui.TEXT, true);
        t.setMinHeight(dp(52));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(12), 0, dp(12), 0);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private void load() {
        final Photo p = photo();
        fullLoaded = false;
        fullLoading = false;
        zoomNote.setVisibility(View.GONE);
        name.setText(p.base);
        when.setText(new SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(new Date(p.time)));
        img.setFullWidth(0);
        Bitmap placeholder = a.thumbs.cachedThumb(p); // never a black screen: the grid's thumbnail until the preview lands
        if (placeholder != null) img.show(ThumbLoader.turn(placeholder, a.thumbs.rotation(p)));
        else img.setImageDrawable(null);
        int side = Math.max(a.getResources().getDisplayMetrics().widthPixels, a.getResources().getDisplayMetrics().heightPixels);
        a.thumbs.fetchPreview(p, side, new ThumbLoader.BitmapCallback() {
            public void onBitmap(Bitmap b, int w) {
                if (photo() == p) {
                    int deg = a.thumbs.rotation(p);
                    Bitmap u = ThumbLoader.turn(b, deg);
                    img.show(u);
                    img.setFullWidth(shownWidth(6000, deg, u)); // a5100 frames are 6000 px on the long side
                }
            }
        });
        if (a.store.opt("prefetch") && !Hub.lowBattery()) {
            // the next swipe in either direction is already in memory
            for (int k : new int[] {1, -1, 2, -2}) {
                int i = index + k;
                if (i >= 0 && i < items.size()) a.thumbs.prefetchPreview(items.get(i), side);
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
            t.setAlpha(i == index ? 1f : 0.55f);
            if (i == index) t.setBackground(Ui.outline(0, Ui.TEXT, dp(2), dp(4)));
            t.setPadding(i == index ? dp(2) : 0, i == index ? dp(2) : 0, i == index ? dp(2) : 0, i == index ? dp(2) : 0);
            a.thumbs.thumb(list.get(i), t, false);
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    index = k;
                    load();
                }
            });
            LinearLayout.LayoutParams lp = Ui.lp(dp(40), dp(40));
            lp.rightMargin = dp(4);
            strip.addView(t, lp);
        }
        final int centre = index - from;
        stripScroll.post(new Runnable() {
            public void run() {
                stripScroll.scrollTo(Math.max(0, centre * dp(44) - stripScroll.getWidth() / 2 + dp(20)), 0);
            }
        });
    }

    /** Pick (1), reject (-1) or clear (0) the shot on screen. */
    private void setFlag(int f) {
        a.store.setFlag(photo().id, f);
        refresh();
        a.refreshGrid();
    }

    /** Updates toggles and the action button; called again when an import finishes. */
    public void refresh() {
        Photo p = photo();
        int flag = a.store.flag(p.id);
        pickBtn.setText(flag == 1 ? "\u2605 Picked" : "\u2606 Pick");
        pickBtn.setTextColor(flag == 1 ? Ui.MARKER : Ui.TEXT);
        rejectBtn.setText(flag == -1 ? "\u2715 Rejected" : "\u2715 Reject");
        rejectBtn.setTextColor(flag == -1 ? Ui.ALERT : Ui.TEXT);
        mapBtn.setVisibility(a.store.gps(p.id) != null ? View.VISIBLE : View.GONE);
        styleToggle(jpgToggle, "JPG", p.jpg, jpgOn, a.store.isImported(p.id + ".JPG"));
        styleToggle(rawToggle, "RAW", p.raw, rawOn, a.store.isImported(p.id + ".ARW"));
        boolean wantJ = jpgOn && p.hasJpg(), wantR = rawOn && p.hasRaw();
        boolean haveJ = a.store.isImported(p.id + ".JPG"), haveR = a.store.isImported(p.id + ".ARW");
        boolean queued = a.importer.isPending(p.id + ".JPG") || a.importer.isPending(p.id + ".ARW");
        boolean any = haveJ || haveR;
        share.setVisibility(View.VISIBLE); // fetched first if it isn't on the phone yet
        dng.setVisibility(p.hasRaw() ? View.VISIBLE : View.GONE);
        gallery.setVisibility(any ? View.VISIBLE : View.GONE);
        if (!a.thumbs.live(p) && !((!wantJ || haveJ) && (!wantR || haveR))) {
            primary.setText(any ? "On your phone" : "Connect to get it");
            Ui.setPrimaryEnabled(primary, false);
        } else if (!wantJ && !wantR) {
            primary.setText("Choose JPG or RAW");
            Ui.setPrimaryEnabled(primary, false);
        } else if ((!wantJ || haveJ) && (!wantR || haveR)) {
            primary.setText("On your phone");
            Ui.setPrimaryEnabled(primary, false);
        } else if (queued) {
            primary.setText("Getting");
            Ui.setPrimaryEnabled(primary, false);
        } else {
            boolean needJ = wantJ && !haveJ, needR = wantR && !haveR;
            primary.setText(needJ && needR ? "Get both" : needJ ? "Get JPG" : "Get RAW");
            Ui.setPrimaryEnabled(primary, true);
        }
    }

    private void styleToggle(TextView t, String label, long size, boolean on, boolean have) {
        if (size <= 0) {
            t.setVisibility(View.GONE);
            return;
        }
        t.setVisibility(View.VISIBLE);
        t.setText(label + (have ? "  ✓" : "") + "\n" + MainActivity.mb(size));
        t.setBackground(Ui.outline(0x00000000, on ? Ui.MARKER : Ui.LINE, dp(on ? 2 : 1), dp(14)));
    }

    private void primaryClicked() {
        Photo p = photo();
        java.util.List<Importer.Job> jobs = new java.util.ArrayList<Importer.Job>();
        if (jpgOn && p.hasJpg() && !a.store.isImported(p.id + ".JPG")) jobs.add(new Importer.Job(p, "JPG"));
        if (rawOn && p.hasRaw() && !a.store.isImported(p.id + ".ARW")) jobs.add(new Importer.Job(p, "ARW"));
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

    public void onSwipeDown() {
        d.dismiss();
    }

    public void onTap() {
        barsShown = !barsShown;
        top.setVisibility(barsShown ? View.VISIBLE : View.GONE);
        bottom.setVisibility(barsShown ? View.VISIBLE : View.GONE);
        placeFit();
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
        java.io.File f = new java.io.File(a.getCacheDir(), "local_" + p.base + ".ARW");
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

    /** Back arrow drawn as a chevron, 48 dp touch target. */
    private static class Chevron extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Chevron(android.content.Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dp(c, 2));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(Ui.TEXT);
            setClickable(true);
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, s = Ui.dp(getContext(), 6);
            Path path = new Path();
            path.moveTo(cx + s * 0.5f, cy - s);
            path.lineTo(cx - s * 0.5f, cy);
            path.lineTo(cx + s * 0.5f, cy + s);
            c.drawPath(path, p);
        }
    }
}
