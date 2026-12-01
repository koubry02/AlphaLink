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
    private boolean penSelecting, moved;
    private float downX, downY;
    private FrameCell downCell;

    public SheetList(MainActivity a) {
        super(a);
        this.a = a;
        slop = ViewConfiguration.get(a).getScaledTouchSlop();
    }

    private static boolean penButton(MotionEvent e) {
        return e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS
                && (e.getButtonState() & (MotionEvent.BUTTON_STYLUS_PRIMARY | MotionEvent.BUTTON_SECONDARY)) != 0;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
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
                    if (downCell != null && downCell.photo != null) a.addToSelection(downCell.photo.id);
                }
                if (moved) {
                    FrameCell c = cellAt(e.getX(), e.getY());
                    if (c != null && c.photo != null) a.addToSelection(c.photo.id);
                    int edge = getHeight() / 8; // near the top or bottom: the sheet scrolls along
                    if (e.getY() < edge) smoothScrollBy(-Ui.dp(getContext(), 24), 0);
                    else if (e.getY() > getHeight() - edge) smoothScrollBy(Ui.dp(getContext(), 24), 0);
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
