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

    EditsPage(MainActivity a, Photo photo) {
        super(a, "Edits");
        this.photo = photo;
        setSubtitle(photo.base + ". Each edit is kept on its own; the original never changes. Tap a saved copy to see it, share it or edit it again. Long-press an edit to delete it.");
    }

    @Override
    protected void build() {
        final JSONArray vs = Edits.all(a.store, photo.id);
        Ui.Flow grid = new Ui.Flow(a, 8);
        grid.setPadding(dp(4), dp(12), dp(4), dp(8));
        list.addView(grid, Ui.lp(Ui.MATCH, Ui.WRAP));
        int size = (a.getResources().getDisplayMetrics().widthPixels - dp(48) - dp(8)) / 2;
        grid.addView(tile(size, null, null, "New edit", "From the original", new Runnable() {
            public void run() { close(); Editor.open(a, photo, true, Editor.NEW); }
        }, null));
        for (int i = vs.length() - 1; i >= 0; i--) {
            final int k = i;
            String u = Edits.uri(vs, i);
            grid.addView(tile(size, u, photo, "Edit " + (i + 1), u != null ? (Edits.hdr(a.store, u) ? "Saved copy · HDR" : "Saved copy") : "Not saved yet", new Runnable() {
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

    private View tile(int s, final String uri, Photo original, String label, String sub, final Runnable tap, final Runnable hold) {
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
                        final Bitmap b = a.getContentResolver().loadThumbnail(Uri.parse(uri), new android.util.Size(480, 480), null);
                        a.runOnUiThread(new Runnable() { public void run() { iv.setImageBitmap(b); } });
                    } catch (Throwable ignored) {}
                }
            }).start();
        } else {
            a.thumbs.thumb(original, iv, false); // not saved yet: the original, marked as such
            iv.setAlpha(0.55f);
        }
        c.addView(f, new LinearLayout.LayoutParams(s, s));
        TextView l = Ui.text(a, 14, Ui.TEXT, true);
        l.setText(label);
        l.setPadding(dp(2), dp(6), 0, 0);
        c.addView(l);
        TextView t = Ui.text(a, 12, Ui.SECONDARY, false);
        t.setText(sub);
        t.setPadding(dp(2), dp(2), 0, dp(6));
        c.addView(t);
        c.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); tap.run(); } });
        if (hold != null) c.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) { v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); hold.run(); return true; }
        });
        return c;
    }
}
