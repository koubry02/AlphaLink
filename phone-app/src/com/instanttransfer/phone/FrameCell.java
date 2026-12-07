package com.instanttransfer.phone;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * One frame on the contact sheet: thumbnail, RAW/JPG label (like film edge printing),
 * a tick when it's on the phone, and the china-marker loop when selected.
 */
public class FrameCell extends FrameLayout {
    public final ImageView image;
    private static final android.graphics.ColorMatrixColorFilter GREY;
    static {
        android.graphics.ColorMatrix m = new android.graphics.ColorMatrix();
        m.setSaturation(0.15f);
        GREY = new android.graphics.ColorMatrixColorFilter(m);
    }
    private final TextView label;
    private final Paint loopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickInk = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint queuedInk = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path loop = new Path();
    private final Path partial = new Path();
    private PathMeasure measure;
    private float drawn = 0f;          // 0..1 portion of the loop drawn
    private boolean selected;
    private boolean onPhone, queued;
    private ValueAnimator anim;
    private String boundId;
    private int flag;
    private boolean edited;
    private android.graphics.drawable.Drawable pencil, check;
    private Paint stackInk;

    private boolean gone;
    private android.graphics.drawable.Drawable phone;

    /** A small phone, bottom left: deleted from the camera, kept on this phone. */
    public void setGone(boolean g) {
        if (g != gone) { gone = g; invalidate(); }
    }

    /** A small pencil, bottom right: this shot has edits (the cell still shows the original). */
    public void setEdited(boolean e) {
        if (e != edited) { edited = e; invalidate(); }
    }
    private String cull; // "Blurry" / "Eyes closed" tag, or null
    /** What the check found, shown as a small tag in the bottom-left corner. */
    public void setCull(String c) {
        if (c == null ? cull != null : !c.equals(cull)) { cull = c; invalidate(); }
    }
    private boolean hdr;
    private Paint hdrInk;
    /** The saved edit is an HDR photo: a small "HDR" tag next to the edit mark. */
    public void setHdr(boolean h) {
        if (h != hdr) { hdr = h; invalidate(); }
    }

    /** The saved edit was made larger with AI: its tag ("AI 2×") next to the edit mark, or null. */
    private String larger;
    public void setLarger(String tag) {
        if (tag == null ? larger != null : !tag.equals(larger)) { larger = tag; invalidate(); }
    }
    private final Paint flagInk = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean selectMode;
    private int stackSize;
    private final Paint ringInk = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** While anything is selected every frame shows its circle, like Google Photos. */
    public void setSelectMode(boolean on) {
        if (on != selectMode) { selectMode = on; label.setAlpha(on ? 0f : 1f); invalidate(); }
    }

    /** A burst or set of similar shots shown as one: a stack mark and the count, top right. */
    public void setStack(int n) {
        if (n != stackSize) { stackSize = n; invalidate(); }
    }
    /** Index in the gallery's list, and the shot shown (for taps and the S Pen). */
    public int position = -1;
    public Photo photo;

    public FrameCell(Context c) {
        super(c);
        setWillNotDraw(false);
        image = new ImageView(c);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(Ui.dl(0xFF1E1F21, 0xFFE8EAED));
        addView(image, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        label = Ui.text(c, 9.5f, 0xFFFFFFFF, true);
        label.setLetterSpacing(0.04f);
        label.setBackground(Ui.round(0x99000000, Ui.dp(c, 4)));
        label.setPadding(Ui.dp(c, 4), Ui.dp(c, 2), Ui.dp(c, 4), Ui.dp(c, 2));
        LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
        lp.setMargins(Ui.dp(c, 5), Ui.dp(c, 5), 0, 0);
        addView(label, lp);

        loopPaint.setStyle(Paint.Style.STROKE);
        loopPaint.setColor(Ui.MARKER_FILL);
        loopPaint.setStrokeCap(Paint.Cap.ROUND);
        loopPaint.setStrokeWidth(Ui.dp(c, 3.2f));
        tickBg.setColor(0x8C000000);
        tickInk.setStyle(Paint.Style.STROKE);
        tickInk.setStrokeWidth(Ui.dp(c, 1.8f));
        tickInk.setStrokeCap(Paint.Cap.ROUND);
        tickInk.setStrokeJoin(Paint.Join.ROUND);
        tickInk.setColor(0xFFFFFFFF);
        queuedInk.setColor(Ui.MARKER_FILL);
        flagInk.setColor(Ui.MARKER_FILL);
        ringInk.setStyle(Paint.Style.STROKE);
        ringInk.setStrokeWidth(Ui.dp(c, 1.8f));
        ringInk.setColor(0xFFFFFFFF);
        image.setOutlineProvider(new android.view.ViewOutlineProvider() {
            public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), selected ? Ui.dp(getContext(), 12) : 0);
            }
        });
        image.setClipToOutline(true);
        setOnHoverListener(new OnHoverListener() { // S Pen hover: bigger preview
            public boolean onHover(android.view.View v, android.view.MotionEvent e) {
                if (e.getToolType(0) != android.view.MotionEvent.TOOL_TYPE_STYLUS || !(getContext() instanceof MainActivity)) return false;
                int act = e.getActionMasked();
                if (act == android.view.MotionEvent.ACTION_HOVER_ENTER) ((MainActivity) getContext()).penHover(FrameCell.this, true);
                else if (act == android.view.MotionEvent.ACTION_HOVER_EXIT) ((MainActivity) getContext()).penHover(FrameCell.this, false);
                return false;
            }
        });
    }

    @Override
    protected void onMeasure(int w, int h) {
        super.onMeasure(w, w); // square
    }

    /**
     * @param flag 1 picked (a yellow mark), -1 rejected (dimmed), 0 neither
     * @param away only on a camera that isn't connected (dimmed)
     */
    public void bind(String id, String badge, boolean showBadge, boolean sel, boolean onPhone, boolean queued, int flag, boolean away) {
        this.flag = flag;
        // dimmed: on black that's darker; on the light theme fading to white looks washed out, so
        // there it's greyed and only a little faded
        if (Ui.light) {
            image.setAlpha(flag == -1 ? 0.45f : away ? 0.8f : 1f);
            image.setColorFilter(flag == -1 || away ? GREY : null);
        } else {
            image.setAlpha(flag == -1 ? 0.3f : away ? 0.45f : 1f);
        }
        boolean sameItem = id.equals(boundId);
        boundId = id;
        label.setText(badge);
        label.setVisibility(showBadge ? VISIBLE : GONE);
        this.onPhone = onPhone;
        this.queued = queued;
        setSelectedFrame(sel, sameItem);
        invalidate();
    }

    private void setSelectedFrame(boolean sel, boolean animate) {
        if (sel == selected && (drawn == (sel ? 1f : 0f)))
            return;
        selected = sel;
        image.invalidateOutline();
        float scale = sel ? 0.84f : 1f;
        if (anim != null) anim.cancel();
        if (!animate) {
            drawn = sel ? 1f : 0f;
            image.setScaleX(scale);
            image.setScaleY(scale);
            invalidate();
            return;
        }
        // Drawn in 180 ms, erased in 120 ms. ValueAnimator follows the system's
        // animation scale, so "Remove animations" makes it appear instantly.
        anim = ValueAnimator.ofFloat(drawn, sel ? 1f : 0f);
        anim.setDuration(sel ? 180 : 120);
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator a) {
                drawn = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.start();
        image.animate().scaleX(scale).scaleY(scale).setDuration(sel ? 180 : 120).start();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        // Hand-drawn loop: not a perfect ellipse, overshoots where it closes.
        float s = Math.min(w, h), i = Ui.dp(getContext(), 3);
        loop.reset();
        loop.moveTo(s * .50f, i * 1.6f);
        loop.cubicTo(s * .80f, i, s - i, s * .22f, s - i * 1.4f, s * .50f);
        loop.cubicTo(s - i * 1.6f, s * .80f, s * .74f, s - i, s * .48f, s - i * 1.3f);
        loop.cubicTo(s * .20f, s - i * 1.6f, i * 1.3f, s * .76f, i * 1.5f, s * .48f);
        loop.cubicTo(i * 1.8f, s * .22f, s * .26f, i * 2.2f, s * .56f, i * 2.6f);
        measure = new PathMeasure(loop, false);
    }

    @Override
    protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        float d = Ui.dp(getContext(), 1);
        float stackW = 0;
        if (stackSize > 1) { // stacked: two offset squares and the count
            if (stackInk == null) {
                stackInk = new Paint(Paint.ANTI_ALIAS_FLAG);
                stackInk.setColor(0xFFFFFFFF);
                stackInk.setTextSize(11 * d);
                stackInk.setFakeBoldText(true);
            }
            String n = String.valueOf(stackSize);
            float tw = stackInk.measureText(n), h = 18 * d, w = tw + 26 * d, right = getWidth() - 5 * d, top = 5 * d;
            stackW = w + 4 * d;
            c.drawRoundRect(new RectF(right - w, top, right, top + h), h / 2, h / 2, tickBg);
            Paint sq = new Paint(Paint.ANTI_ALIAS_FLAG);
            sq.setStyle(Paint.Style.STROKE);
            sq.setStrokeWidth(1.4f * d);
            sq.setColor(0xFFFFFFFF);
            float x0 = right - w + 6 * d, y0 = top + 5 * d;
            c.drawRoundRect(new RectF(x0 + 2.5f * d, y0 - 1.5f * d, x0 + 10 * d, y0 + 6 * d), 1.5f * d, 1.5f * d, sq);
            sq.setStyle(Paint.Style.FILL);
            c.drawRoundRect(new RectF(x0, y0 + 1 * d, x0 + 7.5f * d, y0 + 8.5f * d), 1.5f * d, 1.5f * d, sq);
            c.drawText(n, x0 + 13 * d, top + h / 2 + 3.8f * d, stackInk);
        }
        if (onPhone) { // a small tick: the exception (most shots stay on the camera until you get them)
            float r = 9 * d, cx = getWidth() - 5 * d - r - stackW, cy = 5 * d + r;
            c.drawCircle(cx, cy, r, tickBg);
            Path t = new Path();
            t.moveTo(cx - 3.6f * d, cy + 0.2f * d);
            t.lineTo(cx - 1f * d, cy + 2.8f * d);
            t.lineTo(cx + 3.8f * d, cy - 2.6f * d);
            c.drawPath(t, tickInk);
        } else if (queued) {
            float r = 4 * d;
            c.drawCircle(getWidth() - 6 * d - r - stackW, 6 * d + r, r, queuedInk);
        }
        if (flag == 1) { // a pick: a marker dot with a dark star, bottom left
            float r = 9 * d, cx = 5 * d + r, cy = getHeight() - 5 * d - r;
            c.drawCircle(cx, cy, r, flagInk);
            Path st = new Path();
            for (int k = 0; k < 10; k++) {
                double ang = Math.PI / 2 + k * Math.PI / 5;
                float rr = (k % 2 == 0 ? 5.4f : 2.3f) * d;
                float px = cx + (float) Math.cos(ang) * rr, py = cy - (float) Math.sin(ang) * rr;
                if (k == 0) st.moveTo(px, py); else st.lineTo(px, py);
            }
            st.close();
            Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
            ink.setColor(Ui.ON_MARKER);
            c.drawPath(st, ink);
        }
        if (edited) {
            float r = 9 * d, cx = getWidth() - 5 * d - r, cy = getHeight() - 5 * d - r;
            c.drawCircle(cx, cy, r, tickBg);
            if (pencil == null) pencil = new Icon(Icon.EDIT, Ui.MARKER_FILL);
            int h = Math.round(5.5f * d);
            pencil.setBounds(Math.round(cx) - h, Math.round(cy) - h, Math.round(cx) + h, Math.round(cy) + h);
            pencil.draw(c);
            float right = cx - r - 3 * d;
            for (String tag : new String[] { hdr ? "HDR" : null, larger }) {
                if (tag == null) continue;
                if (hdrInk == null) {
                    hdrInk = new Paint(Paint.ANTI_ALIAS_FLAG);
                    hdrInk.setColor(Ui.ON_MARKER);
                    hdrInk.setTextSize(9 * d);
                    hdrInk.setFakeBoldText(true);
                }
                float tw = hdrInk.measureText(tag), left = right - tw - 8 * d;
                Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
                bg.setColor(Ui.MARKER_FILL);
                c.drawRoundRect(new android.graphics.RectF(left, cy - 7 * d, right, cy + 7 * d), 7 * d, 7 * d, bg);
                c.drawText(tag, left + 4 * d, cy + 3.2f * d, hdrInk);
                right = left - 3 * d;
            }
        }
        if (cull != null) {
            Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
            ink.setColor(0xFFFFFFFF);
            ink.setTextSize(9.5f * d);
            ink.setFakeBoldText(true);
            float tw = ink.measureText(cull), left = (gone ? 28 : 5) * d, bottom = getHeight() - 5 * d;
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(0xD9B3261E);
            c.drawRoundRect(new android.graphics.RectF(left, bottom - 16 * d, left + tw + 12 * d, bottom), 8 * d, 8 * d, bg);
            c.drawText(cull, left + 6 * d, bottom - 4.8f * d, ink);
        }
        if (gone) {
            float r = 9 * d, cx = 5 * d + r, cy = getHeight() - 5 * d - r;
            c.drawCircle(cx, cy, r, tickBg);
            if (phone == null) phone = new Icon(Icon.PHONE, 0xFFF1F1F1);
            int h = Math.round(5.5f * d);
            phone.setBounds(Math.round(cx) - h, Math.round(cy) - h, Math.round(cx) + h, Math.round(cy) + h);
            phone.draw(c);
        }
        if (selectMode || drawn > 0) { // Google Photos' circle, top left: a ring, filled with a tick when selected
            float r = 11 * d, cx = 6 * d + r, cy = 6 * d + r;
            if (drawn < 1) {
                c.drawCircle(cx, cy, r, tickBg);
                c.drawCircle(cx, cy, r, ringInk);
            }
            if (drawn > 0) {
                c.drawCircle(cx, cy, r * (0.6f + 0.4f * drawn), flagInk);
                if (check == null) check = new Icon(Icon.CHECK, Ui.ON_MARKER, 3);
                int h = Math.round(6.5f * d);
                check.setAlpha(Math.round(255 * drawn));
                check.setBounds(Math.round(cx) - h, Math.round(cy) - h, Math.round(cx) + h, Math.round(cy) + h);
                check.draw(c);
            }
        }
    }
}
