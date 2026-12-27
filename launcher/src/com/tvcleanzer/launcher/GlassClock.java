package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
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
    private static final PorterDuffXfermode CUT = new PorterDuffXfermode(PorterDuff.Mode.DST_OUT);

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
            // 3.18: the edge is the outer half of a stroke twice as wide: the glyphs' own body is
            // cut out of it. A variable font draws «3 4 6 8 9» as overlapping strokes, and their
            // contours crossed inside the digit. 3.10 merged the contours (Path.op), which some
            // TVs' graphics can't do: the lines stayed there (HALYAV4IK, «19:2…»).
            p.clearShadowLayer();
            int layer = canvas.saveLayer(0, 0, getWidth(), h, null);
            try {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2 * Math.max(1.5f, p.getTextSize() * 0.012f));
                p.setShader(edge);
                super.onDraw(canvas);
                p.setStyle(Paint.Style.FILL);
                p.setShader(null);
                p.setXfermode(CUT);
                super.onDraw(canvas);
            } finally {
                p.setXfermode(null);
                canvas.restoreToCount(layer);
            }
        } finally {
            p.setStyle(st);
            p.setStrokeWidth(sw);
            p.setShader(old);
            if (getShadowRadius() > 0) p.setShadowLayer(getShadowRadius(), getShadowDx(), getShadowDy(), getShadowColor());
        }
    }
}
