package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Round focusable settings button with a gear drawn on canvas (no image assets). */
final class GearButton extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gear = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int accent;

    GearButton(Context c, int accent) {
        super(c);
        this.accent = accent;
        setFocusable(true);
        // Android 8+ paints a grey "default focus highlight" over focusable views without a
        // focused-state background: on tiles it covered the colour ring ("рамка обрезается").
        if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);
        setClickable(true);
        gear.setStyle(Paint.Style.STROKE);
        setOnFocusChangeListener((v, has) -> {
            animate().scaleX(has ? 1.15f : 1f).scaleY(has ? 1.15f : 1f).setDuration(160).start();
            invalidate();
        });
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), cx = w / 2f, cy = getHeight() / 2f;
        boolean f = hasFocus() || isFocused();
        int sel = f ? Ui.sel(getContext()) : 0;
        fill.setColor(f ? sel : 0x26FFFFFF);
        // 2.16: at rest the home's glass (set as the background), like the other round icons
        if (f || getBackground() == null) c.drawCircle(cx, cy, w / 2f, fill);

        // the icon pack's gear (0.72; 0.68 a drawn one: eight strokes round a ring read as a sun)
        Glyphs.init(getContext());
        Glyphs.draw(c, Glyphs.GEAR, cx, cy, w * 0.3f, w, f ? Ui.ink(sel) : 0xE6FFFFFF, gear, fill);
    }
}
