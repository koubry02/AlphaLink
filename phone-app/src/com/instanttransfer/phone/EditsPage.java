package com.instanttransfer.phone;

import android.graphics.Bitmap;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;

/**
 * One photo's edits as their own small gallery: each saved copy, each edit not saved yet, and a
 * tile to start a new one from the original. The library itself always shows the originals.
 */
final class EditsPage extends Page {
    private final Photo photo;
    /** Captions and tags of copies being made larger, by address: kept up to date while it works. */
    private final java.util.Map<String, TextView[]> live = new java.util.HashMap<String, TextView[]>();
    private final Runnable ticker = new Runnable() { public void run() { tick(); } };

    EditsPage(MainActivity a, Photo photo) {
        super(a, "Edits");
        this.photo = photo;
        setSubtitle(photo.base + ". Each edit is kept on its own; the original never changes. Tap a saved copy to see it, share it or edit it again. Long-press an edit to delete it.");
    }

    @Override
    protected void build() {
        final JSONArray vs = Edits.all(a.store, photo.id);
        live.clear();
        if (!UpscaleService.listeners.contains(ticker)) UpscaleService.listeners.add(ticker);
        Ui.Flow grid = new Ui.Flow(a, 8);
        grid.setPadding(dp(4), dp(12), dp(4), dp(8));
        list.addView(grid, Ui.lp(Ui.MATCH, Ui.WRAP));
        int size = (a.getResources().getDisplayMetrics().widthPixels - dp(48) - dp(8)) / 2;
        boolean anyHdr = false;
        for (int i = 0; i < vs.length(); i++) anyHdr |= Edits.hdr(a.store, Edits.uri(vs, i));
        if (anyHdr && android.os.Build.VERSION.SDK_INT >= 34) try { d.getWindow().setColorMode(2); } catch (Throwable ignored) {} // HDR copies glow here too
        grid.addView(tile(size, null, null, "New edit", "From the original", new Runnable() {
            public void run() { close(); Editor.open(a, photo, true, Editor.NEW); }
        }, null));
        for (int i = vs.length() - 1; i >= 0; i--) {
            final int k = i;
            String u = Edits.uri(vs, i);
            grid.addView(tile(size, u, photo, "Edit " + (i + 1), sub(u), new Runnable() {
                public void run() { // a saved copy opens to look at; one not saved yet opens in the editor
                    if (Edits.uri(Edits.all(a.store, photo.id), k) != null && EditView.open(a, photo, k)) return;
                    close(); Editor.open(a, photo, false, k);
                }
            }, new Runnable() {
                public void run() {
                    Page.ask(a, "Delete edit " + (k + 1) + "?", "Its settings go. A copy you saved stays in your gallery.", "Delete", true, new Runnable() {
                        public void run() { Edits.remove(a.store, photo.id, k); a.refreshGrid(); refresh(); }
                    }, "Cancel", null);
                }
            }));
        }
    }

    private String sub(String u) {
        if (u == null) return "Not saved yet";
        String st = Edits.largerState(a.store, u), tag = Edits.largerTag(a.store, u);
        return "Saved copy" + (Edits.hdr(a.store, u) ? " · HDR" : "") + (st != null ? " · " + st : tag != null ? " · " + tag.substring(3) + " with AI" : "");
    }

    /** "Making it larger 34%" over a tile while AI works on it, else "". */
    private String working(String u) {
        if (u == null || Edits.largerState(a.store, u) == null) return "";
        Integer p = UpscaleService.progress.get(u);
        return p == null || p < 0 ? "Larger with AI\nwaiting" : "Larger with AI\n" + p + "%";
    }

    /** A copy being made larger moved on: its caption and tag follow; once done, its picture too. */
    private void tick() {
        if (!d.isShowing()) { UpscaleService.listeners.remove(ticker); return; }
        boolean finished = false;
        for (java.util.Map.Entry<String, TextView[]> e : live.entrySet()) {
            String u = e.getKey();
            if (Edits.largerState(a.store, u) == null) finished = true;
            e.getValue()[0].setText(sub(u));
            String tag = Edits.largerTag(a.store, u);
            e.getValue()[1].setText(tag == null ? "" : tag);
            e.getValue()[1].setVisibility(tag == null ? View.GONE : View.VISIBLE);
            String w = working(u);
            e.getValue()[2].setText(w);
            e.getValue()[2].setVisibility(w.length() > 0 ? View.VISIBLE : View.GONE);
        }
        if (finished) refresh();
    }

    @Override
    void close() {
        UpscaleService.listeners.remove(ticker);
        super.close();
    }

    private View tile(final int s, final String uri, Photo original, String label, String sub, final Runnable tap, final Runnable hold) {
        LinearLayout c = Ui.column(a);
        FrameLayout f = new FrameLayout(a);
        f.setBackground(Ui.round(Ui.SURFACE, dp(16)));
        f.setClipToOutline(true);
        final ImageView iv = new ImageView(a);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        f.addView(iv, new FrameLayout.LayoutParams(s, s));
        if (uri == null && original == null) {
            View plus = new View(a);
            plus.setBackground(new Icon(Icon.PLUS, Ui.MARKER));
            f.addView(plus, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
        } else if (uri != null) {
            new Thread(new Runnable() {
                public void run() {
                    try {
                        // an HDR copy is decoded with its gain map, so its tile glows like the photo; the
                        // gallery's own thumbnails are normal pictures
                        final Bitmap b = Edits.hdr(a.store, uri) && android.os.Build.VERSION.SDK_INT >= 34
                                ? EditView.decode(a, Uri.parse(uri), Math.max(480, s), null)
                                : a.getContentResolver().loadThumbnail(Uri.parse(uri), new android.util.Size(480, 480), null);
                        a.runOnUiThread(new Runnable() { public void run() { iv.setImageBitmap(b); } });
                    } catch (Throwable ignored) {}
                }
            }).start();
        } else {
            a.thumbs.thumb(original, iv, false); // not saved yet: the original, marked as such
            iv.setAlpha(0.55f);
        }
        // made larger with AI (or being made larger): a tag on the picture
        TextView tag = Ui.text(a, 11, Ui.ON_MARKER, true);
        tag.setBackground(Ui.round(Ui.MARKER_FILL, dp(10)));
        tag.setPadding(dp(7), dp(2), dp(7), dp(2));
        String tg = uri == null ? null : Edits.largerTag(a.store, uri);
        tag.setText(tg == null ? "" : tg);
        tag.setVisibility(tg == null ? View.GONE : View.VISIBLE);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP | Gravity.START);
        tl.setMargins(dp(8), dp(8), 0, 0);
        f.addView(tag, tl);
        // being made larger with AI: dimmed, how far it is in the middle
        final TextView work = Ui.text(a, 15, 0xFFFFFFFF, true);
        work.setGravity(Gravity.CENTER);
        work.setBackgroundColor(0x73000000);
        work.setText(working(uri));
        work.setVisibility(work.getText().length() > 0 ? View.VISIBLE : View.GONE);
        f.addView(work, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        c.addView(f, new LinearLayout.LayoutParams(s, s));
        TextView l = Ui.text(a, 14, Ui.TEXT, true);
        l.setText(label);
        l.setPadding(dp(2), dp(6), 0, 0);
        c.addView(l);
        TextView t = Ui.text(a, 12, Ui.SECONDARY, false);
        t.setText(sub);
        t.setPadding(dp(2), dp(2), 0, dp(6));
        c.addView(t);
        if (uri != null && Edits.largerState(a.store, uri) != null) live.put(uri, new TextView[] { t, tag, work });
        c.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); tap.run(); } });
        if (hold != null) c.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) { v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); hold.run(); return true; }
        });
        return c;
    }
}
