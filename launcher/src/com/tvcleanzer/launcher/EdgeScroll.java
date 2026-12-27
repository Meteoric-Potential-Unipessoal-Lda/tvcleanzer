package com.tvcleanzer.launcher;

import android.app.Activity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

/**
 * 3.16: an air mouse (or any pointer) held at the edge of a list scrolls it: down and up at the
 * bottom and top of the screen, sideways at the ends of a row. Most air mice have no wheel, and the
 * home could be scrolled only with the arrows (Александр, 27.12.2026: «приходится переключаться на
 * кнопки, а затем снова на аэромышь»).
 */
final class EdgeScroll implements Runnable {
    /** How much of the list at its edge scrolls, and how long the pointer waits there first. */
    private static final float ZONE = 0.12f;
    private static final long WAIT_MS = 300;

    private final View root;
    private View target;
    private int dx, dy;

    EdgeScroll(Activity a) { root = a.getWindow().getDecorView(); }

    void event(MotionEvent e) {
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_HOVER_EXIT || act == MotionEvent.ACTION_SCROLL) { stop(); return; }
        if (act != MotionEvent.ACTION_HOVER_MOVE && act != MotionEvent.ACTION_HOVER_ENTER) return;
        View was = target;
        int wasX = Integer.signum(dx), wasY = Integer.signum(dy);
        target = null;
        dx = dy = 0;
        find(root, e.getX(), e.getY());
        if (target == null) { stop(); return; }
        if (target == was && Integer.signum(dx) == wasX && Integer.signum(dy) == wasY) return; // going on, the speed is new
        root.removeCallbacks(this);
        root.postDelayed(this, WAIT_MS);
    }

    void stop() {
        target = null;
        dx = dy = 0;
        root.removeCallbacks(this);
    }

    @Override
    public void run() {
        View t = target;
        if (t == null || !t.isShown() || !t.isAttachedToWindow()) { stop(); return; }
        if (dx != 0 ? !t.canScrollHorizontally(dx) : !t.canScrollVertically(dy)) { stop(); return; }
        t.scrollBy(dx, dy);
        root.postOnAnimation(this);
    }

    /** The innermost list under the pointer that can go on in the direction of the edge it is at. */
    private boolean find(View v, float x, float y) {
        if (v.getVisibility() != View.VISIBLE || x < 0 || y < 0 || x >= v.getWidth() || y >= v.getHeight()) return false;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View c = g.getChildAt(i);
                if (find(c, x + g.getScrollX() - c.getLeft() - c.getTranslationX(),
                        y + g.getScrollY() - c.getTop() - c.getTranslationY())) return true;
            }
        }
        if (v instanceof ScrollView) {
            int d = speed(y, v.getHeight());
            if (d != 0 && v.canScrollVertically(d)) { target = v; dy = d; return true; }
        } else if (v instanceof HorizontalScrollView) {
            int d = speed(x, v.getWidth());
            if (d != 0 && v.canScrollHorizontally(d)) { target = v; dx = d; return true; }
        }
        return false;
    }

    /** Pixels a frame: 0 away from the edges, faster the closer to them. */
    private int speed(float p, int size) {
        float zone = size * ZONE;
        float in = p < zone ? p - zone : p > size - zone ? p - (size - zone) : 0;
        if (in == 0 || zone <= 0) return 0;
        int max = Math.max(4, Ui.dp(root.getContext(), 12));
        int s = Math.max(2, Math.round(max * Math.abs(in) / zone));
        return in < 0 ? -s : s;
    }
}
