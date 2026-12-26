package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.text.TextPaint;
import android.widget.TextClock;

/**
 * 2.88: «Часы: стеклянные цифры» (NORD). The digits are see-through glass: a light edge, a body
 * that is clearer at the bottom than at the top, and a thin highlight along the top of each
 * stroke. Drawn by TextClock itself twice with a shader on its paint, so the text colour stays
 * white and nothing asks for a new layout.
 */
final class GlassClock extends TextClock {
    private Shader body, edge;
    private int shaderH = -1;

    GlassClock(Context c) {
        super(c);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        TextPaint p = getPaint();
        int h = getHeight();
        if (h != shaderH) {
            shaderH = h;
            float top = getPaddingTop(), bot = Math.max(top + 1, h - getPaddingBottom());
            body = new LinearGradient(0, top, 0, bot,
                    new int[]{0x8CFFFFFF, 0x40FFFFFF, 0x26FFFFFF}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            edge = new LinearGradient(0, top, 0, bot,
                    new int[]{0xF2FFFFFF, 0x99FFFFFF, 0x66FFFFFF}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        }
        Paint.Style st = p.getStyle();
        float sw = p.getStrokeWidth();
        Shader old = p.getShader();
        try {
            p.setStyle(Paint.Style.FILL);
            p.setShader(body);
            super.onDraw(canvas);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.5f, p.getTextSize() * 0.012f));
            p.setShader(edge);
            p.clearShadowLayer();
            if (!outline(canvas, p)) super.onDraw(canvas);
        } finally {
            p.setStyle(st);
            p.setStrokeWidth(sw);
            p.setShader(old);
            if (getShadowRadius() > 0) p.setShadowLayer(getShadowRadius(), getShadowDx(), getShadowDy(), getShadowColor());
        }
    }

    /** 3.10: the edge drawn around the glyphs' outline, not around each of their contours: a font
     *  whose «8» is two overlapping rings showed the inner arcs crossing inside it («08», a chat
     *  owner: «а вот енто можно поправить?»). The text path is merged with itself (path union)
     *  before it is stroked. False when it can't be done here: then the old way. */
    private final android.graphics.Path glyphs = new android.graphics.Path();
    private final android.graphics.Path merged = new android.graphics.Path();

    private boolean outline(Canvas canvas, TextPaint p) {
        android.text.Layout l = getLayout();
        if (l == null || l.getLineCount() != 1 || android.os.Build.VERSION.SDK_INT < 19) return false;
        try {
            CharSequence t = l.getText();
            int end = l.getLineEnd(0);
            float x = getCompoundPaddingLeft() + l.getLineLeft(0);
            float y = getTotalPaddingTop() + l.getLineBaseline(0);
            glyphs.reset();
            p.getTextPath(t.toString(), 0, end, x, y, glyphs);
            merged.reset();
            if (!merged.op(glyphs, android.graphics.Path.Op.UNION)) return false;
            canvas.drawPath(merged, p);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }
}
