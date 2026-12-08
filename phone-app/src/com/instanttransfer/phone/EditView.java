package com.instanttransfer.phone;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

/**
 * A photo's saved edits, full screen, to look at and share without opening the editor.
 * Swipe between them; Edit opens the editor on the one shown.
 */
final class EditView implements ZoomImageView.Listener {
    private final MainActivity a;
    private final Photo photo;
    private final List<Integer> saved = new ArrayList<Integer>(); // indices of edits with a saved copy
    private int at;
    private Dialog d;
    private ZoomImageView img;
    private TextView name, when;
    private View top, bottom;
    private boolean barsShown = true;
    private int loadToken;
    private LinearLayout largerCard;
    private TextView largerText, waitBtn;
    private String waitFor; // the copy you chose to wait for while AI makes it larger
    private final Runnable ticker = new Runnable() { public void run() { showLarger(); } };

    /** Opens on edit number {@code start} (an index into the photo's edits), or the newest saved one. */
    static boolean open(MainActivity a, Photo p, int start) {
        EditView v = new EditView(a, p);
        if (v.saved.isEmpty()) return false;
        int i = v.saved.indexOf(start);
        v.at = i >= 0 ? i : v.saved.size() - 1;
        v.show();
        return true;
    }

    /** The newest saved edited copy of a shot, or null. */
    static Uri latest(Store s, String id) {
        JSONArray vs = Edits.all(s, id);
        int cur = Edits.current(s, id, vs);
        String u = cur < vs.length() ? Edits.uri(vs, cur) : null;
        for (int i = vs.length() - 1; u == null && i >= 0; i--) u = Edits.uri(vs, i);
        return u == null ? null : Uri.parse(u);
    }

    private EditView(MainActivity a, Photo p) {
        this.a = a;
        this.photo = p;
        JSONArray vs = Edits.all(a.store, p.id);
        for (int i = 0; i < vs.length(); i++) if (Edits.uri(vs, i) != null) saved.add(i);
    }

    private int dp(float v) { return Ui.dp(a, v); }

    private Uri uri() {
        String u = Edits.uri(Edits.all(a.store, photo.id), saved.get(at));
        return u == null ? null : Uri.parse(u);
    }

    private void show() {
        d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            @Override public void onBackPressed() { leave(); }
        };
        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface x) { UpscaleService.listeners.remove(ticker); }
        });
        UpscaleService.listeners.add(ticker);
        if (android.os.Build.VERSION.SDK_INT >= 34) try { d.getWindow().setColorMode(2); } catch (Throwable ignored) {} // HDR edits light up
        FrameLayout root = new FrameLayout(a);
        root.setBackgroundColor(Ui.D.BLACK);
        img = new ZoomImageView(a);
        img.setListener(this);
        root.addView(img, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        LinearLayout t = Ui.row(a);
        View backWrap = Ui.D.roundButton(a, Icon.BACK, "Back");
        ((android.view.ViewGroup) backWrap).getChildAt(0).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { leave(); } });
        t.addView(backWrap, Ui.lp(dp(44), dp(44)));
        LinearLayout nt = Ui.column(a);
        nt.setPadding(dp(14), dp(5), dp(16), dp(6));
        Ui.D.floating(nt, dp(22));
        name = Ui.text(a, 16, Ui.D.TEXT, true);
        when = Ui.text(a, 12.5f, Ui.D.SECONDARY, false);
        when.setPadding(0, dp(3), 0, 0);
        nt.addView(name);
        nt.addView(when);
        FrameLayout ntBox = new FrameLayout(a);
        ntBox.setPadding(dp(8), 0, dp(8), 0);
        ntBox.setClipToPadding(false);
        ntBox.addView(nt, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.START | Gravity.CENTER_VERTICAL));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        when.setSingleLine(true);
        when.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.addView(ntBox, Ui.weight(1));
        root.addView(t, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP));
        top = t;

        LinearLayout b = Ui.column(a);
        b.setClipToPadding(false);
        // AI still making this copy larger: how far, and wait for it or stop
        largerCard = Ui.column(a);
        largerCard.setPadding(dp(16), dp(12), dp(16), dp(12));
        Ui.D.floating(largerCard, dp(22));
        largerText = Ui.text(a, 14, Ui.D.TEXT, true);
        largerCard.addView(largerText);
        LinearLayout lb = Ui.row(a);
        lb.setPadding(0, dp(10), 0, 0);
        waitBtn = Ui.D.pill(a, "Wait for it", true);
        waitBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { Uri u = uri(); waitFor = u == null ? null : u.toString(); showLarger(); } });
        lb.addView(waitBtn, Ui.lp(Ui.WRAP, Ui.WRAP));
        TextView stopBtn = Ui.D.pill(a, "Stop: keep this size", false);
        stopBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { stopLarger(); } });
        LinearLayout.LayoutParams sbl = Ui.lp(Ui.WRAP, Ui.WRAP);
        sbl.leftMargin = dp(8);
        lb.addView(stopBtn, sbl);
        largerCard.addView(lb);
        largerCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams lcl = Ui.lp(Ui.MATCH, Ui.WRAP);
        lcl.setMargins(dp(14), 0, dp(14), dp(10));
        b.addView(largerCard, lcl);
        LinearLayout bar = Ui.row(a);
        bar.setPadding(dp(6), dp(4), dp(6), dp(4));
        Ui.D.floating(bar, dp(30));
        action(bar, Icon.EDIT, "Edit", new Runnable() {
            public void run() { d.dismiss(); Editor.open(a, photo, false, saved.get(at)); }
        });
        action(bar, Icon.SHARE, "Share", new Runnable() { public void run() { share(); } });
        action(bar, Icon.FILE, "Gallery", new Runnable() {
            public void run() { Uri u = uri(); if (u != null) a.openInGallery(u, mime(u)); }
        });
        action(bar, Icon.DELETE, "Delete", new Runnable() { public void run() { delete(); } });
        LinearLayout.LayoutParams barl = Ui.lp(Ui.MATCH, Ui.WRAP);
        barl.setMargins(dp(14), 0, dp(14), 0);
        b.addView(bar, barl);
        root.addView(b, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));
        bottom = b;

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                top.setPadding(dp(10) + in.getSystemWindowInsetLeft(), dp(8) + in.getSystemWindowInsetTop(), dp(10) + in.getSystemWindowInsetRight(), dp(8));
                bottom.setPadding(in.getSystemWindowInsetLeft(), dp(8), in.getSystemWindowInsetRight(), dp(12) + in.getSystemWindowInsetBottom());
                return in;
            }
        });
        d.setContentView(root);
        d.show();
        Ui.bars(d.getWindow(), Ui.light);
        load();
    }

    private void action(LinearLayout bar, String icon, String label, final Runnable r) {
        LinearLayout v = Ui.barAction(a, icon, label, Ui.D.TEXT);
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { r.run(); } });
        bar.addView(v, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
    }

    /**
     * A saved copy decoded to about max on its long side, its HDR gain map kept (Android 14+
     * decodes it along), so it shows in HDR in a window in HDR mode. full[0]: its own width.
     */
    static Bitmap decode(android.content.Context c, Uri u, final int max, final float[] full) throws java.io.IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), u), new ImageDecoder.OnHeaderDecodedListener() {
            public void onHeaderDecoded(ImageDecoder dec, ImageDecoder.ImageInfo info, ImageDecoder.Source src) {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                if (full != null) full[0] = w;
                float s = Math.min(1f, max / (float) Math.max(w, h));
                if (s < 1f) dec.setTargetSize(Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)));
            }
        });
    }

    /** The progress card follows the copy on screen; once it's larger, the larger one is shown. */
    private void showLarger() {
        if (d == null || !d.isShowing() || largerCard == null) return;
        Uri cu = uri();
        String u = cu == null ? null : cu.toString();
        if (u == null || Edits.largerState(a.store, u) == null) {
            largerCard.setVisibility(View.GONE);
            if (u != null && u.equals(waitFor)) { // done while you waited
                waitFor = null;
                String tag = Edits.largerTag(a.store, u);
                a.toast(tag != null ? "Made larger: " + tag.substring(3) : "Kept at its own size");
                load();
            }
            return;
        }
        Integer p = UpscaleService.progress.get(u);
        largerText.setText(p == null || p < 0 ? "Waiting to be made larger with AI" : "Making it larger with AI: " + p + "%");
        waitBtn.setVisibility(u.equals(waitFor) ? View.GONE : View.VISIBLE);
        largerCard.setVisibility(View.VISIBLE);
    }

    /** Stops making the copy on screen larger: it stays as it was saved. */
    private void stopLarger() {
        Uri u = uri();
        if (u == null) return;
        if (u.toString().equals(waitFor)) waitFor = null;
        UpscaleService.stopOne(u.toString());
        a.toast("Stopped. The copy stays at the size it was saved");
        showLarger();
    }

    /** Leaving while you wait for AI: stop it, or let it finish in the background. */
    private void leave() {
        Uri cu = uri();
        String u = cu == null ? null : cu.toString();
        if (u == null || !u.equals(waitFor) || Edits.largerState(a.store, u) == null) { d.dismiss(); return; }
        Integer p = UpscaleService.progress.get(u);
        final Sheet s = new Sheet(a);
        s.title("Still making it larger" + (p != null && p >= 0 ? ": " + p + "%" : ""), null, null);
        s.note("It can finish in the background, with a notification, or stop now and stay at the size it was saved.");
        s.primary("Finish in the background", new Runnable() { public void run() { s.dismiss(); waitFor = null; d.dismiss(); } });
        final String fu = u;
        s.secondary("Stop: keep this size", new Runnable() { public void run() { s.dismiss(); waitFor = null; UpscaleService.stopOne(fu); d.dismiss(); } });
        s.secondary("Keep waiting", new Runnable() { public void run() { s.dismiss(); } });
        s.show();
    }

    private void load() {
        final Uri u = uri();
        name.setText(photo.base + " · Edit " + (saved.get(at) + 1));
        when.setText(saved.size() > 1 ? "Saved copy " + (at + 1) + " of " + saved.size() + ". Swipe for the others" : "Saved copy. The original is unchanged");
        img.setImageBitmap(null);
        showLarger();
        if (u == null) return;
        final int token = ++loadToken;
        final int max = Math.min(4096, 2 * Math.max(a.getResources().getDisplayMetrics().widthPixels, a.getResources().getDisplayMetrics().heightPixels));
        new Thread(new Runnable() {
            public void run() {
                final float[] full = new float[1];
                Bitmap bm = null;
                try {
                    bm = decode(a, u, max, full);
                } catch (Throwable e) {
                    android.util.Log.w("AlphaLink", "edit view: " + e);
                }
                boolean gm = false;
                try { gm = bm != null && (Boolean) Bitmap.class.getMethod("hasGainmap").invoke(bm); } catch (Throwable ignored) {}
                if (gm && !Edits.hdr(a.store, u.toString())) a.store.setStr("hdr:" + u, "1"); // saved before HDR copies were tagged
                final boolean isHdr = gm || Edits.hdr(a.store, u.toString());
                final Bitmap shown = bm;
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        if (token != loadToken || d == null || !d.isShowing()) return;
                        if (shown == null) { a.toast("That copy is gone from the gallery. Delete the edit or save it again"); return; }
                        if (isHdr) {
                            when.setText("HDR photo · " + when.getText());
                            // the screen shows the extra light only when it has room for it now
                            // (brightness, power saving): say so, so a flat look isn't a mystery
                            img.postDelayed(new Runnable() {
                                public void run() {
                                    if (token != loadToken || d == null || !d.isShowing()) return;
                                    android.view.Display dp = d.getWindow().getDecorView().getDisplay();
                                    if (!UltraHdr.hdrScreen(dp)) when.setText(when.getText() + ". This screen can't show HDR");
                                    else if (UltraHdr.headroom(dp) < 1.15f) when.setText(when.getText() + ". The screen has no room for HDR right now: try more brightness");
                                }
                            }, 900);
                        }
                        img.setFullWidth(full[0]);
                        img.show(shown);
                    }
                });
            }
        }, "edit-view").start();
    }

    private String mime(Uri u) {
        String m = null;
        try { m = a.getContentResolver().getType(u); } catch (Exception ignored) {}
        return m != null ? m : "image/jpeg";
    }

    private void share() {
        Uri u = uri();
        if (u == null) return;
        String m = mime(u);
        String n = photo.base + "-edit" + (saved.get(at) + 1) + (m.contains("heic") || m.contains("heif") ? ".HEIC" : ".JPG");
        a.share(u, m, n, 0);
    }

    private void delete() {
        final int k = saved.get(at);
        Page.ask(a, "Delete edit " + (k + 1) + "?", "Its settings go. The copy stays in your gallery.", "Delete", true, new Runnable() {
            public void run() {
                Edits.remove(a.store, photo.id, k);
                a.refreshGrid();
                saved.clear();
                JSONArray vs = Edits.all(a.store, photo.id);
                for (int i = 0; i < vs.length(); i++) if (Edits.uri(vs, i) != null) saved.add(i);
                if (saved.isEmpty()) { d.dismiss(); return; }
                at = Math.min(at, saved.size() - 1);
                load();
            }
        }, "Cancel", null);
    }

    // ---------------------------------------------------------------- ZoomImageView.Listener

    public void onSwipe(int direction) {
        int n = at + direction;
        if (n < 0 || n >= saved.size()) return;
        at = n;
        load();
    }

    public void onTap() {
        barsShown = !barsShown;
        top.animate().alpha(barsShown ? 1f : 0f).setDuration(150).start();
        bottom.animate().alpha(barsShown ? 1f : 0f).setDuration(150).start();
        top.setVisibility(View.VISIBLE);
        bottom.setVisibility(View.VISIBLE);
        top.setClickable(barsShown);
        bottom.setClickable(barsShown);
    }

    public void onZoomedIn() {}
    public void onZoom(float zoom, float actualPercent) {}
    public void onSwipeDown() { leave(); }
    public android.graphics.Bitmap peek(int direction) { return null; }
    public boolean canSwipe(int direction) { int n = at + direction; return n >= 0 && n < saved.size(); }
    public void onSwipeUp() {}
}
