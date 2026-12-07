package com.instanttransfer.phone;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.ListView;

/**
 * The contact sheet. Fingers scroll and tap as usual. With the S Pen's button held, a tap selects
 * a frame without opening it, and a drag selects every frame the pen passes over.
 */
public class SheetList extends ListView {
    private final MainActivity a;
    private final int slop;
    private boolean penSelecting, moved, fingerSelecting, pinching;
    private float downX, downY;
    private FrameCell downCell;
    private int anchor = -1;
    private float pinchScale = 1f;
    private final android.view.ScaleGestureDetector pinch;

    public SheetList(MainActivity a) {
        super(a);
        this.a = a;
        slop = ViewConfiguration.get(a).getScaledTouchSlop();
        // pinch: fewer, bigger frames or more, smaller ones, like the big gallery apps
        pinch = new android.view.ScaleGestureDetector(a, new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(android.view.ScaleGestureDetector d) {
                pinchScale *= d.getScaleFactor();
                if (pinchScale > 1.3f) { pinchScale = 1f; SheetList.this.a.changeColumns(-1); }
                else if (pinchScale < 0.77f) { pinchScale = 1f; SheetList.this.a.changeColumns(+1); }
                return true;
            }
        });
        setFastScrollEnabled(false); // the system one grabs taps on the right-hand column: ours only answers on its thumb
        setVerticalScrollBarEnabled(false);
        thumbInk.setColor(Ui.MARKER);
        bubbleInk.setColor(Ui.SURFACE);
        bubbleText.setColor(Ui.TEXT);
        bubbleText.setTextSize(Ui.dp(a, 15));
        bubbleText.setFakeBoldText(true);
        setOnScrollListener(new OnScrollListener() {
            private int lastPos = -1, lastTop;
            public void onScrollStateChanged(android.widget.AbsListView v, int state) {
                if (state == SCROLL_STATE_IDLE) SheetList.this.a.sheetIdle();
            }
            public void onScroll(android.widget.AbsListView v, int first, int visible, int total) {
                View c = getChildAt(0);
                if (c == null) return;
                int top = c.getTop();
                if (lastPos >= 0) {
                    int dy = first == lastPos ? lastTop - top : (first > lastPos ? Ui.dp(getContext(), 40) : -Ui.dp(getContext(), 40));
                    if (dy != 0) { SheetList.this.a.sheetScrolled(dy, first == 0 && top >= getPaddingTop() - 1); wake(); }
                }
                lastPos = first;
                lastTop = top;
            }
        });
    }

    // ---------------------------------------------------------------- fast scroller

    private final android.graphics.Paint thumbInk = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Paint markInk = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    {
        markInk.setStyle(android.graphics.Paint.Style.STROKE);
        markInk.setStrokeCap(android.graphics.Paint.Cap.ROUND);
    }
    private final android.graphics.Paint bubbleInk = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Paint bubbleText = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private boolean thumbShown, dragging;
    private float dragOffset;
    private final Runnable hideThumb = new Runnable() {
        public void run() { if (!dragging) { thumbShown = false; invalidate(); } }
    };

    /** The thumb appears while the sheet moves, then fades after a moment. Only on long sheets. */
    private void wake() {
        if ((getLastVisiblePosition() - getFirstVisiblePosition() + 1) * 3 > getCount()) return; // short sheet: no need
        thumbShown = true;
        removeCallbacks(hideThumb);
        postDelayed(hideThumb, 1500);
        invalidate();
    }

    private float thumbH() { return Ui.dp(getContext(), 52); }
    private float trackTop() { return getPaddingTop() + Ui.dp(getContext(), 8); }
    private float trackBottom() { return getHeight() - getPaddingBottom() - Ui.dp(getContext(), 8); }

    private float fraction() {
        int range = computeVerticalScrollRange() - computeVerticalScrollExtent();
        return range <= 0 ? 0 : Math.max(0, Math.min(1, computeVerticalScrollOffset() / (float) range));
    }

    private float thumbY() { return trackTop() + fraction() * (trackBottom() - trackTop() - thumbH()); }

    private boolean onThumb(float x, float y) {
        float ty = thumbY(), pad = Ui.dp(getContext(), 14);
        return thumbShown && x >= getWidth() - Ui.dp(getContext(), 44) && y >= ty - pad && y <= ty + thumbH() + pad;
    }

    private void dragTo(float y) {
        float f = (y - dragOffset - trackTop()) / Math.max(1, trackBottom() - trackTop() - thumbH());
        f = Math.max(0, Math.min(1, f));
        int n = getCount();
        if (n == 0) return;
        int pos = Math.round(f * (n - 1));
        setSelectionFromTop(pos, 0);
        invalidate();
    }

    private String bubbleLabel() {
        android.widget.ListAdapter ad = getAdapter();
        if (ad instanceof android.widget.HeaderViewListAdapter) ad = ((android.widget.HeaderViewListAdapter) ad).getWrappedAdapter();
        if (!(ad instanceof android.widget.SectionIndexer)) return null;
        android.widget.SectionIndexer si = (android.widget.SectionIndexer) ad;
        Object[] secs = si.getSections();
        int pos = getFirstVisiblePosition() - getHeaderViewsCount();
        if (secs == null || secs.length == 0) return null;
        int s = si.getSectionForPosition(Math.max(0, pos));
        return s >= 0 && s < secs.length ? String.valueOf(secs[s]) : null;
    }

    @Override
    protected void dispatchDraw(android.graphics.Canvas c) {
        super.dispatchDraw(c);
        if (!thumbShown) return;
        // a handle to drag through the years: up and down marks on a pill at the edge
        float d = Ui.dp(getContext(), 1), y = thumbY(), w = 24 * d, right = getWidth() - 4 * d;
        thumbInk.setColor(dragging ? Ui.MARKER : Ui.SURFACE_2);
        c.drawRoundRect(new android.graphics.RectF(right - w, y, right, y + thumbH()), w / 2, w / 2, thumbInk);
        markInk.setColor(dragging ? Ui.ON_MARKER : Ui.TEXT);
        markInk.setStrokeWidth(2 * d);
        float cx = right - w / 2, cy = y + thumbH() / 2, a = 4 * d;
        c.drawLine(cx - a, cy - 4 * d, cx, cy - 8 * d, markInk); c.drawLine(cx, cy - 8 * d, cx + a, cy - 4 * d, markInk);
        c.drawLine(cx - a, cy + 4 * d, cx, cy + 8 * d, markInk); c.drawLine(cx, cy + 8 * d, cx + a, cy + 4 * d, markInk);
        if (dragging) {
            String label = bubbleLabel();
            if (label != null && label.length() > 0) {
                float tw = bubbleText.measureText(label), bh = 40 * d, bw = tw + 32 * d;
                float bx = right - w - 12 * d - bw, by = Math.max(0, y + thumbH() / 2 - bh / 2);
                c.drawRoundRect(new android.graphics.RectF(bx, by, bx + bw, by + bh), bh / 2, bh / 2, bubbleInk);
                c.drawText(label, bx + 16 * d, by + bh / 2 + 5 * d, bubbleText);
            }
        }
    }

    /**
     * A long press selected (or cleared) a frame: keep dragging to do the same to every frame
     * between it and the finger, like Google Photos.
     */
    void beginDragSelect(int position) {
        fingerSelecting = true;
        anchor = position;
        a.dragSelectStart(position);
    }

    private void cancelChildren(MotionEvent e) {
        MotionEvent c = MotionEvent.obtain(e);
        c.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(c);
        c.recycle();
    }

    private void autoScroll(MotionEvent e) {
        int edge = getHeight() / 8;
        if (e.getY() < edge) smoothScrollBy(-Ui.dp(getContext(), 24), 0);
        else if (e.getY() > getHeight() - edge) smoothScrollBy(Ui.dp(getContext(), 24), 0);
    }

    private static boolean penButton(MotionEvent e) {
        return e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS
                && (e.getButtonState() & (MotionEvent.BUTTON_STYLUS_PRIMARY | MotionEvent.BUTTON_SECONDARY)) != 0;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (dragging || (e.getActionMasked() == MotionEvent.ACTION_DOWN && e.getPointerCount() == 1 && onThumb(e.getX(), e.getY()))) {
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                dragging = true;
                dragOffset = e.getY() - thumbY();
                removeCallbacks(hideThumb);
                cancelChildren(e);
                performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                invalidate();
            } else if (act == MotionEvent.ACTION_MOVE) {
                dragTo(e.getY());
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                dragging = false;
                postDelayed(hideThumb, 1200);
                invalidate();
            }
            return true;
        }
        if (e.getPointerCount() >= 2 && !penSelecting && !fingerSelecting) {
            if (!pinching) { pinching = true; pinchScale = 1f; cancelChildren(e); }
            pinch.onTouchEvent(e);
            return true;
        }
        if (pinching) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) pinching = false;
            return true; // the rest of a pinch gesture doesn't scroll or tap
        }
        if (fingerSelecting) {
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_MOVE) {
                FrameCell c = cellAt(e.getX(), e.getY());
                if (c != null && c.position >= 0) a.dragSelectTo(c.position);
                autoScroll(e);
                return true;
            }
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                fingerSelecting = false;
                cancelChildren(e);
                return true;
            }
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!penButton(e)) break;
                penSelecting = true;
                moved = false;
                downX = e.getX();
                downY = e.getY();
                downCell = cellAt(downX, downY);
                a.hidePenHover();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!penSelecting) break;
                if (!moved && Math.hypot(e.getX() - downX, e.getY() - downY) > slop) {
                    moved = true;
                    if (downCell != null && downCell.position >= 0) { a.dragSelectStart(downCell.position, true); anchor = downCell.position; }
                }
                if (moved) {
                    FrameCell c = cellAt(e.getX(), e.getY());
                    if (c != null && c.position >= 0 && anchor >= 0) a.dragSelectTo(c.position);
                    autoScroll(e); // near the top or bottom: the sheet scrolls along
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!penSelecting) break;
                penSelecting = false;
                if (!moved && downCell != null && e.getActionMasked() == MotionEvent.ACTION_UP) a.cellPenTapped(downCell.position);
                downCell = null;
                return true;
        }
        return super.dispatchTouchEvent(e);
    }

    /** The frame under a point of this list, if any. */
    FrameCell cellAt(float x, float y) {
        for (int i = 0; i < getChildCount(); i++) {
            View row = getChildAt(i);
            if (y < row.getTop() || y >= row.getBottom() || !(row instanceof ViewGroup)) continue;
            ViewGroup g = (ViewGroup) row;
            for (int k = 0; k < g.getChildCount(); k++) {
                View c = g.getChildAt(k);
                if (c instanceof FrameCell && c.getVisibility() == VISIBLE
                        && x >= row.getLeft() + c.getLeft() && x < row.getLeft() + c.getRight())
                    return (FrameCell) c;
            }
        }
        return null;
    }
}
