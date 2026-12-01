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
        setFastScrollEnabled(true);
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
