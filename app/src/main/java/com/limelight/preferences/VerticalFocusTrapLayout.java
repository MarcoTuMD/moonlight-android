package com.limelight.preferences;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewParent;
import android.widget.FrameLayout;

/**
 * Keeps D-pad up and down inside this pane. Without it, pressing down on the last
 * setting (or up on the first) finds nothing below in the list, so focus jumps to
 * the nearest row of the other pane. Left and right still move between panes.
 */
public class VerticalFocusTrapLayout extends FrameLayout {

    /** Supplies the view that should get focus when D-pad left leaves this pane. */
    public interface ExitTarget {
        View getView();
    }

    private ExitTarget leftExitTarget;

    public VerticalFocusTrapLayout(Context context) {
        super(context);
    }

    public VerticalFocusTrapLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public VerticalFocusTrapLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    /**
     * Sends D-pad left out of this pane to a chosen view instead of the nearest one,
     * e.g. back to the selected category rather than whichever is level with the row.
     */
    public void setLeftExitTarget(ExitTarget target) {
        leftExitTarget = target;
    }

    @Override
    public View focusSearch(View focused, int direction) {
        View next = super.focusSearch(focused, direction);
        if (focused == null || !isDescendant(focused) || isDescendant(next)) {
            return next;
        }
        if (direction == FOCUS_UP || direction == FOCUS_DOWN) {
            return focused;
        }
        if (direction == FOCUS_LEFT && next != null && leftExitTarget != null) {
            View target = leftExitTarget.getView();
            if (target != null && target.isFocusable()) {
                return target;
            }
        }
        return next;
    }

    private boolean isDescendant(View view) {
        if (view == null) {
            return false;
        }
        for (ViewParent p = view.getParent(); p != null; p = p.getParent()) {
            if (p == this) {
                return true;
            }
        }
        return false;
    }
}
