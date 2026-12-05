package com.instanttransfer.phone;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

/**
 * Photo viewer: pinch to zoom, double-tap to jump to 100% (actual pixels) at the tap point,
 * drag to pan. Fling left/right swipes to the next frame only when not zoomed in.
 */
public class ZoomImageView extends ImageView {
    public interface Listener {
        void onSwipe(int direction);   // +1 next, -1 previous
        void onTap();
        void onZoomedIn();             // crossed into detail zoom: time to load full resolution
        void onZoom(float zoom, float actualPercent); // zoom vs fit, and % of the original's pixels
        void onSwipeDown();            // flicked down while not zoomed: close, like the big gallery apps
        void onSwipeUp();              // flicked up while not zoomed: details
    }

    /** Up to 100 times the fit-to-screen size. */
    public static final float MAX_ZOOM = 100f;

    private final Matrix base = new Matrix();   // fit-to-screen
    private final Matrix user = new Matrix();   // zoom and pan on top
    private final Matrix draw = new Matrix();
    private final ScaleGestureDetector scaler;
    private final GestureDetector gestures;
    private Listener listener;
    private float fullWidth;   // pixel width of the original, for "100%"
    private boolean reportedZoom;

    public ZoomImageView(Context c) {
        super(c);
        setScaleType(ScaleType.MATRIX);
        scaler = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float s = d.getScaleFactor();
                float next = zoom() * s;
                float max = maxZoom();
                if (next < 1f) s = 1f / zoom();
                else if (next > max) s = max / zoom();
                user.postScale(s, s, d.getFocusX(), d.getFocusY());
                clamp();
                return true;
            }
        });
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (listener != null) listener.onTap();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                float target = zoom() > 1.05f ? 1f : actualPixelsZoom();
                animateZoom(target, e.getX(), e.getY());
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (zoom() <= 1.01f)
                    return false;
                user.postTranslate(-dx, -dy);
                clamp();
                return true;
            }

            @Override
            public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (zoom() > 1.01f || a == null || b == null || listener == null)
                    return false;
                float dx = b.getX() - a.getX();
                if (Math.abs(dx) > Ui.dp(getContext(), 60) && Math.abs(dx) > Math.abs(b.getY() - a.getY())) {
                    listener.onSwipe(dx < 0 ? 1 : -1);
                    return true;
                }
                float dy = b.getY() - a.getY();
                if (dy > Ui.dp(getContext(), 90) && dy > Math.abs(dx) * 1.5f && vy > 0) {
                    listener.onSwipeDown();
                    return true;
                }
                if (-dy > Ui.dp(getContext(), 90) && -dy > Math.abs(dx) * 1.5f && vy < 0) {
                    listener.onSwipeUp();
                    return true;
                }
                return false;
            }
        });
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** Width in pixels of the original photo, so double-tap can show actual pixels. */
    public void setFullWidth(float w) {
        fullWidth = w;
    }

    /** Shows a new photo, reset to fit. */
    public void show(Bitmap b) {
        user.reset();
        reportedZoom = false;
        setImageBitmap(b);
        fit();
    }

    /** Swaps in a sharper bitmap of the same photo without moving the view. */
    public void upgrade(Bitmap b) {
        Drawable old = getDrawable();
        float oldW = old == null ? 0 : old.getIntrinsicWidth();
        setImageBitmap(b);
        if (oldW > 0) {
            // keep what's on screen in place: rescale the base matrix for the new size
            fit();
        }
    }

    public float zoom() {
        float[] v = new float[9];
        user.getValues(v);
        return v[Matrix.MSCALE_X];
    }

    private float fitScale() {
        Drawable d = getDrawable();
        if (d == null || getWidth() == 0) return 1f;
        return Math.min(getWidth() / (float) d.getIntrinsicWidth(), getHeight() / (float) d.getIntrinsicHeight());
    }

    /** User zoom at which one photo pixel is one screen pixel. */
    private float actualPixelsZoom() {
        Drawable d = getDrawable();
        if (d == null) return 3f;
        float w = fullWidth > 0 ? fullWidth : d.getIntrinsicWidth();
        float shownWidth = d.getIntrinsicWidth() * fitScale();
        return Math.max(2f, w / shownWidth);
    }

    private float maxZoom() {
        return MAX_ZOOM;
    }

    /** Back to the whole photo. */
    public void reset() {
        animateZoom(1f, getWidth() / 2f, getHeight() / 2f);
    }

    private void fit() {
        Drawable d = getDrawable();
        if (d == null || getWidth() == 0) return;
        float s = fitScale();
        base.reset();
        base.postScale(s, s);
        base.postTranslate((getWidth() - d.getIntrinsicWidth() * s) / 2f, (getHeight() - d.getIntrinsicHeight() * s) / 2f);
        apply();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        fit();
    }

    private void clamp() {
        Drawable d = getDrawable();
        if (d == null) return;
        draw.set(base);
        draw.postConcat(user);
        RectF r = new RectF(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
        draw.mapRect(r);
        float dx = 0, dy = 0;
        if (r.width() <= getWidth()) dx = (getWidth() - r.width()) / 2f - r.left;
        else if (r.left > 0) dx = -r.left;
        else if (r.right < getWidth()) dx = getWidth() - r.right;
        if (r.height() <= getHeight()) dy = (getHeight() - r.height()) / 2f - r.top;
        else if (r.top > 0) dy = -r.top;
        else if (r.bottom < getHeight()) dy = getHeight() - r.bottom;
        user.postTranslate(dx, dy);
        apply();
        if (!reportedZoom && zoom() > 1.6f && listener != null) {
            reportedZoom = true;
            listener.onZoomedIn();
        }
    }

    private void apply() {
        draw.set(base);
        draw.postConcat(user);
        setImageMatrix(draw);
        Drawable d = getDrawable();
        if (d == null) return;
        float screenPerBitmapPx = fitScale() * zoom();
        // Past 2 screen pixels per photo pixel, stop smoothing: show the real pixels, sharp.
        if (d instanceof android.graphics.drawable.BitmapDrawable)
            ((android.graphics.drawable.BitmapDrawable) d).setFilterBitmap(screenPerBitmapPx < 2f);
        if (listener != null) {
            float full = fullWidth > 0 ? fullWidth : d.getIntrinsicWidth();
            float pct = d.getIntrinsicWidth() * fitScale() * zoom() / full * 100f;
            listener.onZoom(zoom(), pct);
        }
    }

    private void animateZoom(final float target, final float fx, final float fy) {
        final float from = zoom();
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(220);
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            float last = from;

            public void onAnimationUpdate(ValueAnimator v) {
                float z = from + (target - from) * (Float) v.getAnimatedValue();
                float s = z / last;
                last = z;
                user.postScale(s, s, fx, fy);
                clamp();
            }
        });
        a.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaler.onTouchEvent(e);
        if (!scaler.isInProgress())
            gestures.onTouchEvent(e);
        if (zoom() > 1.01f && getParent() != null)
            getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }
}
