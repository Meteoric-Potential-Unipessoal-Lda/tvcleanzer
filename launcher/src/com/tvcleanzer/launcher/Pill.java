package com.tvcleanzer.launcher;

import android.content.Context;
import android.view.Gravity;
import android.widget.TextView;

/** Capsule button for the top bar (tvOS style): glassy at rest, white when focused. */
final class Pill extends TextView {
    /** 1.71: the pill's look at rest = the home's glass («Стекло», «Матовое»…), not always the white
     *  one (Alexander: «не меняется стекло на значках "надписи", всё время белое»). */
    interface Rest { android.graphics.drawable.Drawable get(); }
    private Rest rest;

    void rest(Rest r) {
        rest = r;
        if (!hasFocus()) setBackground(r.get());
    }

    /** 2.96: a green dot before the name: a signal on this HDMI (january73: «Входы hdmi с
     *  сигналом пока не подсвечиваются»). */
    void live(boolean on) {
        if (!on) { setCompoundDrawables(null, null, null, null); return; }
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        d.setColor(0xFF34D399);
        int s = Ui.dp(getContext(), 9);
        d.setBounds(0, 0, s, s);
        setCompoundDrawables(d, null, null, null);
        setCompoundDrawablePadding(Ui.dp(getContext(), 8));
    }

    /** 2.01: the top line's size, smaller than the sources' pills (Alexander: «уменьши кнопки»). */
    Pill small() {
        setTextSize(14);
        int ph = Ui.dp(getContext(), 14), pv = Ui.dp(getContext(), 7);
        setPadding(ph, pv, ph, pv);
        return this;
    }

    Pill(Context c, CharSequence text) {
        super(c);
        setText(text);
        setTextSize(17);
        setTextColor(0xF2FFFFFF);
        setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        setGravity(Gravity.CENTER);
        setSingleLine(true);
        // 1.57: a long name («Bluetooth · HaierTV-RC») is cut with «…»: the row of pills ran off
        // the screen beside the clock's glass (Roman)
        setEllipsize(android.text.TextUtils.TruncateAt.END);
        setMaxWidth(Math.round(c.getResources().getDisplayMetrics().widthPixels * 0.17f));
        setIncludeFontPadding(false);
        int ph = Ui.dp(c, 18), pv = Ui.dp(c, 10);
        setPadding(ph, pv, ph, pv);
        setFocusable(true);
        // Android 8+ paints a grey "default focus highlight" over focusable views without a
        // focused-state background: on tiles it covered the colour ring ("рамка обрезается").
        if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);
        setClickable(true);
        final float r = Ui.dp(c, 30);
        setBackground(Ui.glass(r));
        setOnFocusChangeListener((v, has) -> {
            int sel = Ui.sel(c); // 2.06: «Цвет выделения»
            setBackground(has ? Ui.round(sel, r) : rest != null ? rest.get() : Ui.glass(r));
            setTextColor(has ? Ui.ink(sel) : 0xF2FFFFFF);
            animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f)
                    .translationZ(has ? Ui.dp(c, 8) : 0).setDuration(160).start();
        });
    }
}
