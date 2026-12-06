package com.instanttransfer.phone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Composition grids over the photo in the editor, to line things up: thirds, golden ratio, a
 * square grid, diagonals, centre lines and the golden spiral. Drawn on the screen only, never
 * into the saved copy. Thin white lines with a dark edge, so they show on any photo.
 */
final class GridOverlay extends View {
    static final String[] KINDS = { "Off", "Thirds", "Golden ratio", "Square grid", "Diagonals", "Centre", "Golden spiral" };
    static final String[] NOTES = {
            "No lines",
            "Two lines each way. Put horizons and eyes on a line, subjects where they cross",
            "Like thirds, a little closer to the middle (0.382 and 0.618)",
            "Even squares, for straightening and lining up buildings",
            "Corner to corner and at 45°, for leading lines",
            "Lines through the middle, for symmetry",
            "The golden spiral: put the subject where it curls in. Choose it again to turn it",
    };

    private final EditEngine engine;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int kind;
    private int turn; // golden spiral: which corner it curls into (0..3)

    GridOverlay(Context c, EditEngine engine) {
        super(c);
        this.engine = engine;
        float d = c.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Math.max(1f, 0.8f * d));
        line.setColor(0xD9FFFFFF);
        shade.setStyle(Paint.Style.STROKE);
        shade.setStrokeWidth(Math.max(2f, 2.2f * d));
        shade.setColor(0x59000000);
        setWillNotDraw(false);
    }

    void set(int kind, int turn) {
        this.kind = kind;
        this.turn = turn & 3;
        setVisibility(kind == 0 ? GONE : VISIBLE);
        invalidate();
    }

    int kind() { return kind; }
    int turn() { return turn; }

    @Override
    protected void onDraw(Canvas c) {
        float[] r = engine.shown;
        if (kind == 0 || r == null) return;
        // only the part of the photo on screen
        float l = Math.max(0, r[0]), t = Math.max(0, r[1]), rr = Math.min(getWidth(), r[2]), b = Math.min(getHeight(), r[3]);
        if (rr - l < 8 || b - t < 8) return;
        Path p = new Path();
        float w = r[2] - r[0], h = r[3] - r[1];
        switch (kind) {
            case 1: lines(p, r, new float[] { 1 / 3f, 2 / 3f }); break;
            case 2: lines(p, r, new float[] { 0.382f, 0.618f }); break;
            case 3: { // squares from the short side, centred
                float cell = Math.min(w, h) / 6f;
                float cx = (r[0] + r[2]) / 2, cy = (r[1] + r[3]) / 2;
                for (float x = cx; x < r[2]; x += cell) { p.moveTo(x, r[1]); p.lineTo(x, r[3]); }
                for (float x = cx - cell; x > r[0]; x -= cell) { p.moveTo(x, r[1]); p.lineTo(x, r[3]); }
                for (float y = cy; y < r[3]; y += cell) { p.moveTo(r[0], y); p.lineTo(r[2], y); }
                for (float y = cy - cell; y > r[1]; y -= cell) { p.moveTo(r[0], y); p.lineTo(r[2], y); }
                break;
            }
            case 4: { // corner to corner, and 45° from each corner
                p.moveTo(r[0], r[1]); p.lineTo(r[2], r[3]);
                p.moveTo(r[2], r[1]); p.lineTo(r[0], r[3]);
                float s = Math.min(w, h);
                p.moveTo(r[0], r[1]); p.lineTo(r[0] + s, r[1] + s);
                p.moveTo(r[2], r[1]); p.lineTo(r[2] - s, r[1] + s);
                p.moveTo(r[0], r[3]); p.lineTo(r[0] + s, r[3] - s);
                p.moveTo(r[2], r[3]); p.lineTo(r[2] - s, r[3] - s);
                break;
            }
            case 5: lines(p, r, new float[] { 0.5f }); break;
            case 6: spiral(p, r); break;
        }
        c.save();
        c.clipRect(l, t, rr, b);
        c.drawPath(p, shade);
        c.drawPath(p, line);
        c.restore();
    }

    private static void lines(Path p, float[] r, float[] at) {
        float w = r[2] - r[0], h = r[3] - r[1];
        for (float f : at) {
            p.moveTo(r[0] + w * f, r[1]); p.lineTo(r[0] + w * f, r[3]);
            p.moveTo(r[0], r[1] + h * f); p.lineTo(r[2], r[1] + h * f);
        }
    }

    /**
     * The golden spiral fitted to the photo: squares cut off a golden rectangle again and again,
     * a quarter circle in each. Built in a 1.618 x 1 box, then stretched to the photo and flipped
     * so it curls into the chosen corner.
     */
    private void spiral(Path p, float[] r) {
        final float phi = 1.618034f;
        Path s = new Path();
        float x = 0, y = 0, w = phi, h = 1;
        for (int i = 0; i < 12; i++) {
            RectF sq;
            switch (i % 4) {
                case 0: // square on the left; arc from bottom-left to top-right of it
                    sq = new RectF(x, y, x + h, y + h);
                    s.addArc(new RectF(x, y, x + 2 * h, y + 2 * h), 180, 90);
                    s.moveTo(x + h, y); s.lineTo(x + h, y + h);
                    x += h; w -= h;
                    break;
                case 1: // square on top
                    sq = new RectF(x, y, x + w, y + w);
                    s.addArc(new RectF(x - w, y, x + w, y + 2 * w), 270, 90);
                    s.moveTo(x, y + w); s.lineTo(x + w, y + w);
                    y += w; h -= w;
                    break;
                case 2: // square on the right
                    sq = new RectF(x + w - h, y, x + w, y + h);
                    s.addArc(new RectF(x + w - 2 * h, y - h, x + w, y + h), 0, 90);
                    s.moveTo(x + w - h, y); s.lineTo(x + w - h, y + h);
                    w -= h;
                    break;
                default: // square at the bottom
                    sq = new RectF(x, y + h - w, x + w, y + h);
                    s.addArc(new RectF(x, y + h - 2 * w, x + 2 * w, y + h), 90, 90);
                    s.moveTo(x, y + h - w); s.lineTo(x + w, y + h - w);
                    h -= w;
                    break;
            }
            if (sq.width() < 0.002f) break;
        }
        s.addRect(0, 0, phi, 1, Path.Direction.CW);
        android.graphics.Matrix m = new android.graphics.Matrix();
        float pw = r[2] - r[0], ph = r[3] - r[1];
        boolean portrait = ph > pw;
        if (portrait) { // stand the box up: swap axes
            m.setValues(new float[] { 0, 1, 0, 1, 0, 0, 0, 0, 1 });
        }
        float bw = portrait ? 1 : phi, bh = portrait ? phi : 1;
        boolean fx = (turn & 1) != 0, fy = (turn & 2) != 0;
        m.postScale((fx ? -1 : 1) * pw / bw, (fy ? -1 : 1) * ph / bh);
        m.postTranslate(fx ? r[2] : r[0], fy ? r[3] : r[1]);
        s.transform(m);
        p.addPath(s);
    }
}
