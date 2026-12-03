package com.tvcleanzer.launcher;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;

/** 1.99: the home screen's top bar always fits the screen. The clock's glass, the date and weather
 *  and the words «Ethernet», «Настройки ТВ» need more room on a small screen than there is, and
 *  the words on the right went off its edge (Alexander, «Текст» with the glass). When the bar
 *  is wider than the screen it is drawn smaller as a whole, from its top left corner, so every
 *  part stays in proportion; when it fits nothing changes. */
class FitRow extends LinearLayout {
    private float fit = 1f;

    FitRow(Context c) {
        super(c);
        setPivotX(0);
        setPivotY(0);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int avail = MeasureSpec.getSize(widthSpec);
        if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED || avail <= 0 || getOrientation() != HORIZONTAL) {
            fit = 1f;
            super.onMeasure(widthSpec, heightSpec);
            apply();
            return;
        }
        // what the bar needs when nothing is squeezed (weights fall back to their own width here)
        super.onMeasure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), heightSpec);
        int natural = getMeasuredWidth();
        if (natural <= avail) {
            fit = 1f;
            super.onMeasure(widthSpec, heightSpec);
        } else {
            fit = Math.max(0.5f, avail / (float) natural);
            // laid out at the size it needs, then drawn smaller to the screen's width
            super.onMeasure(MeasureSpec.makeMeasureSpec(natural, MeasureSpec.EXACTLY), heightSpec);
        }
        apply();
    }

    private void apply() {
        if (getScaleX() != fit) {
            setScaleX(fit);
            setScaleY(fit);
        }
    }

    float fit() {
        return fit;
    }

    static boolean isFit(View v) {
        return v instanceof FitRow && ((FitRow) v).fit < 1f;
    }
}
