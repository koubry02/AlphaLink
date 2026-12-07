package com.instanttransfer.phone;

import android.graphics.Bitmap;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Every look as a grid of previews, by group: favourites first, then each category, with the
 * downloadable packs right there under them. From the editor the previews are your own photo;
 * elsewhere a sample scene. Search by words; long-press a look for a favourite.
 */
final class LooksPage extends Page {
    interface Chosen { void chose(String name); }

    /** Draws a look on the photo being edited. */
    interface Thumbs { Bitmap thumb(Looks.Look l); }

    private final String current;
    private final Chosen chosen;
    private final Thumbs thumbs;
    private LinearLayout results;
    private String query = "";
    private volatile String busy;
    private ExecutorService work = Executors.newSingleThreadExecutor();

    LooksPage(MainActivity a, String current, Chosen chosen) { this(a, current, chosen, null); }

    LooksPage(MainActivity a, String current, Chosen chosen, Thumbs thumbs) {
        super(a, "Looks");
        this.current = current;
        this.chosen = chosen;
        this.thumbs = thumbs;
        setSubtitle("Search by what you want, like \"warm faded film\" or \"moody night\". Long-press a look to keep it in Favourites.");
    }

    @Override
    void close() {
        work.shutdownNow();
        super.close();
    }

    @Override
    protected void build() {
        if (work.isShutdown()) work = Executors.newSingleThreadExecutor();
        LinearLayout g = group(null);
        EditText search = field(g, "Search looks", query, false, null);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a1, int b, int c) {}
            public void onTextChanged(CharSequence s, int a1, int b, int c) {}
            public void afterTextChanged(Editable s) { query = s.toString(); fill(); }
        });
        results = Ui.column(a);
        list.addView(results);
        fill();
        LinearLayout more = group("Your own");
        add(more, command("Import a look", ".cube files and HaldCLUT images. They stay on this phone", new Runnable() {
            public void run() {
                a.pickFile(new MainActivity.Picked() {
                    public void picked(android.net.Uri u, String name) {
                        try {
                            java.io.InputStream in = a.getContentResolver().openInputStream(u);
                            try {
                                Looks.Look l = Looks.importFile(a, in, name);
                                a.toast("Added " + l.name + ": " + l.description);
                            } finally { in.close(); }
                            fill();
                        } catch (Exception e) {
                            Page.tell(a, "Couldn't import it", String.valueOf(e.getMessage()));
                        }
                    }
                });
            }
        }));
        add(more, action("Manage look packs", "Download all, or remove packs you don't use", new Runnable() {
            public void run() { new PacksPage(a).show(); }
        }));
    }

    private boolean matches(Looks.Look l) {
        if (query.trim().length() == 0) return true;
        String hay = (l.name + " " + l.category + " " + l.description + " " + l.tags).toLowerCase(Locale.ROOT);
        for (String w : query.toLowerCase(Locale.ROOT).trim().split("\\s+"))
            if (!hay.contains(w) && !(w.endsWith("s") && hay.contains(w.substring(0, w.length() - 1)))) return false;
        return true;
    }

    private void fill() {
        if (results == null) return;
        results.removeAllViews();
        List<Looks.Look> all = Looks.all(a);
        for (Looks.Look l : all) if (l.description == null) Looks.ensure(a, l);
        int shown = 0;
        final int LIMIT = 300;
        List<Looks.Look> favs = new ArrayList<Looks.Look>();
        for (Looks.Look l : Looks.listed(a, a.store.str("favLooks"))) if (matches(l)) favs.add(l);
        if (!favs.isEmpty()) {
            Ui.Flow grid = section("Favourites");
            for (Looks.Look l : favs) grid.addView(tile(l));
        }
        for (String cat : Looks.CATEGORIES) {
            Ui.Flow grid = null;
            for (final Looks.Look l : all) {
                if (!cat.equals(l.category) || !matches(l) || shown >= LIMIT) continue;
                if (grid == null) grid = section(cat);
                grid.addView(tile(l));
                shown++;
            }
        }
        if (shown >= LIMIT) note(results, "Showing the first " + LIMIT + ". Search to narrow it down: a film name, warm, faded, moody, black and white.");
        if (shown == 0 && favs.isEmpty()) note(results, "No look matches. Try fewer or other words: warm, cool, film, faded, black and white, moody, portrait.");
        packs();
    }

    /** Packs not downloaded yet, inline: tap one to get it here. */
    private void packs() {
        List<String[]> missing = new ArrayList<String[]>();
        for (String[] p : LookPacks.PACKS) if (Looks.countPack(a, p[1]) == 0) missing.add(p);
        if (missing.isEmpty() && busy == null) return;
        heading(results, "More looks to download");
        LinearLayout card = Ui.column(a);
        card.setBackground(Ui.round(Ui.SURFACE, dp(22)));
        card.setPadding(0, dp(2), 0, dp(2));
        results.addView(card, Ui.lp(Ui.MATCH, Ui.WRAP));
        if (busy != null) add(card, info("Downloading", busy));
        for (final String[] p : missing) {
            add(card, action(p[1], "By " + p[2] + ". Kept on this phone, works offline", new Runnable() { public void run() { download(p); } }));
        }
        note(results, "Packs come from the G'MIC project (gmic.eu). Looks named after film stocks only say which film they imitate.");
    }

    private void download(final String[] p) {
        if (busy != null) return;
        busy = "Starting " + p[1];
        fill();
        new Thread(new Runnable() {
            public void run() {
                String msg;
                try {
                    int n = LookPacks.download(a, p, new LookPacks.Progress() {
                        public void at(final String note) { busy = note; a.runOnUiThread(new Runnable() { public void run() { fill(); } }); }
                    });
                    msg = n + " looks added from " + p[1];
                } catch (Exception e) {
                    msg = "Couldn't download " + p[1] + ": " + e.getMessage();
                }
                busy = null;
                final String m = msg;
                a.runOnUiThread(new Runnable() { public void run() { a.toast(m); fill(); } });
            }
        }, "look-pack").start();
    }

    private void heading(LinearLayout in, String name) {
        TextView h = Ui.text(a, 13, Ui.SECONDARY, true);
        h.setText(name);
        h.setPadding(dp(10), dp(20), 0, dp(8));
        in.addView(h);
    }

    private void note(LinearLayout in, String text) {
        TextView t = Ui.text(a, 12.5f, Ui.SECONDARY, false);
        t.setText(text);
        t.setLineSpacing(0, 1.25f);
        t.setPadding(dp(10), dp(10), dp(10), 0);
        in.addView(t);
    }

    private Ui.Flow section(String name) {
        heading(results, name);
        Ui.Flow f = new Ui.Flow(a, 8);
        results.addView(f, Ui.lp(Ui.MATCH, Ui.WRAP));
        return f;
    }

    private int tileSize() {
        int w = a.getResources().getDisplayMetrics().widthPixels - dp(48) - 2 * dp(8);
        return Math.max(dp(80), w / 3);
    }

    /** One look: a preview, its name, a heart for a favourite, a ring when it's the one in use. */
    private View tile(final Looks.Look l) {
        int s = tileSize();
        LinearLayout c = Ui.column(a);
        FrameLayout frame = new FrameLayout(a);
        final ImageView iv = new ImageView(a);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        boolean on = l.name.equals(current);
        iv.setBackground(Ui.round(on ? Ui.MARKER_FILL : Ui.SURFACE, dp(14)));
        iv.setPadding(dp(3), dp(3), dp(3), dp(3));
        iv.setClipToOutline(true);
        frame.addView(iv, new FrameLayout.LayoutParams(s, s));
        final View heart = new View(a);
        heart.setBackground(new Icon(Icon.HEART_FILLED, Ui.MARKER));
        heart.setVisibility(Looks.isFavourite(a.store, l.name) ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP | Gravity.END);
        hl.setMargins(0, dp(8), dp(8), 0);
        frame.addView(heart, hl);
        c.addView(frame, new LinearLayout.LayoutParams(s, s));
        TextView t = Ui.text(a, 12, on ? Ui.MARKER : Ui.TEXT, on);
        t.setText(l.name);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setMaxWidth(s);
        t.setPadding(dp(2), dp(5), 0, dp(4));
        c.addView(t);
        c.setTooltipText(l.name + (l.description == null ? "" : ": " + l.description));
        c.setContentDescription(l.name);
        c.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { chosen.chose(l.name); close(); }
        });
        c.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                if (l.imported && l.pack == null) {
                    Page.choose(a, l.name, new String[] { Looks.isFavourite(a.store, l.name) ? "Remove from Favourites" : "Add to Favourites", "Delete this imported look" }, null, new Page.Pick() {
                        public void picked(int w) {
                            if (w == 0) heart.setVisibility(Looks.toggleFavourite(a.store, l.name) ? View.VISIBLE : View.GONE);
                            else Page.ask(a, "Delete " + l.name + "?", "Photos already edited with it keep their look until you change it.", "Delete", true,
                                    new Runnable() { public void run() { Looks.remove(a, l.name); fill(); } }, "Cancel", null);
                        }
                    });
                    return true;
                }
                boolean fav = Looks.toggleFavourite(a.store, l.name);
                heart.setVisibility(fav ? View.VISIBLE : View.GONE);
                a.toast(fav ? l.name + " is in Favourites" : l.name + " left Favourites");
                return true;
            }
        });
        try {
            work.execute(new Runnable() {
                public void run() {
                    final Bitmap b = preview(l);
                    if (b != null) a.runOnUiThread(new Runnable() { public void run() { iv.setImageBitmap(b); } });
                }
            });
        } catch (Exception ignored) {} // closed
        return c;
    }

    private Bitmap preview(Looks.Look l) {
        try {
            if (thumbs != null) return thumbs.thumb(l);
            Looks.ensure(a, l);
            int[] px = sample();
            return Bitmap.createBitmap(Looks.preview(l, px), SAMPLE, SAMPLE, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            return null;
        }
    }

    private static final int SAMPLE = 72;
    private static int[] sample;

    /** A small made-up scene for previews away from a photo: sky, a warm face, foliage, shade. */
    private static synchronized int[] sample() {
        if (sample != null) return sample;
        int n = SAMPLE;
        int[] px = new int[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                float fy = y / (float) n, fx = x / (float) n;
                float r, g, b;
                if (fy < 0.55f) { r = 0.45f + 0.35f * fy; g = 0.62f + 0.25f * fy; b = 0.88f; } // sky
                else { float k = (fy - 0.55f) / 0.45f; r = 0.22f - 0.12f * k; g = 0.42f - 0.22f * k; b = 0.18f - 0.1f * k; } // foliage into shade
                float dx = fx - 0.36f, dy = fy - 0.5f;
                if (dx * dx + dy * dy * 0.7f < 0.035f) { float l = 1 - 1.2f * (dx + 0.1f); r = 0.86f * l; g = 0.64f * l; b = 0.52f * l; } // face
                if (fx > 0.68f && fy > 0.3f && fy < 0.75f) { r = 0.93f; g = 0.91f; b = 0.86f; } // white wall
                px[y * n + x] = 0xFF000000 | c(r) << 16 | c(g) << 8 | c(b);
            }
        }
        sample = px;
        return px;
    }

    private static int c(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }
}
