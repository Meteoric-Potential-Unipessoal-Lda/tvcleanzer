package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 2.31: one card of «Продолжить просмотр» — the player's picture (or the app's round icon on its
 * own colours), the app's round icon at the top, the time left, a bar of what is watched in the
 * accent, the title and the line under it below. 2.33: square and larger (the owner: the picture
 * should be well seen; all icons round, as in the dock). Selected, it lifts and shows the same highlight as the app
 * tiles («Рамка», «Свечение», accent or white ring), so the row follows every look setting.
 */
final class WatchCard extends LinearLayout {
    final WatchHistory.Item item;
    /** Told when the card gets the focus («Витрина» shows its title above). */
    Runnable focusHook;

    private static final DecelerateInterpolator EASE = new DecelerateInterpolator(1.6f);

    private final FrameLayout holder, card;
    private final ImageView art, icon, badgeIcon, wash;
    private final View ringView, gloss;
    private final Glow glow;
    private final int w, h, anim, duration;
    private final float focusScale;

    WatchCard(Context c, WatchHistory.Item it, String appLabel, int outW, Skin skin, int ringColor, int anim, boolean compact) {
        super(c);
        this.item = it;
        this.anim = anim;
        focusScale = scale(ringColor, anim);
        duration = anim == Prefs.ANIM_OFF ? 0 : anim == Prefs.ANIM_SOFT ? 260 : 180;
        int room = room(c, outW, ringColor, anim);
        w = Math.max(1, outW - 2 * room);
        h = w * 9 / 16; // 2.35: wide again, and larger (the owner: squares good, wide ones better)
        setPadding(room, room, room, compact ? room : Ui.dp(c, 2));
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);
        setFocusable(true);
        setClickable(true);
        setLongClickable(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);

        float radius = Math.max(Ui.dp(c, 16), w * 0.1f);
        holder = new FrameLayout(c);
        holder.setClipChildren(false);
        holder.setClipToPadding(false);
        card = new FrameLayout(c);
        card.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Skin.mix(skin.tile, skin.accent, 0.18f), skin.tile}) {{ setCornerRadius(radius); }});
        card.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        card.setClipToOutline(true);
        card.setElevation(Ui.dp(c, 2));

        // no picture from the player: the app's own colours, its round icon in the middle
        wash = new ImageView(c);
        wash.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wash.setAlpha(0.85f);
        card.addView(wash, new FrameLayout.LayoutParams(-1, -1));
        icon = new ImageView(c);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int is = Math.round(h * 0.42f);
        FrameLayout.LayoutParams il = new FrameLayout.LayoutParams(is, is, Gravity.CENTER);
        il.bottomMargin = Math.round(h * 0.04f);
        card.addView(icon, il);
        art = new ImageView(c);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(art, new FrameLayout.LayoutParams(-1, -1));

        // the app, top left: its round icon (the name is in the settings' words, not needed here)
        badgeIcon = new ImageView(c);
        badgeIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        badgeIcon.setElevation(Ui.dp(c, 3));
        badgeIcon.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        int bs = Math.max(Ui.dp(c, 24), Math.round(w * 0.1f));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(bs, bs, Gravity.TOP | Gravity.START);
        blp.setMargins(Ui.dp(c, 8), Ui.dp(c, 8), 0, 0);
        card.addView(badgeIcon, blp);
        badgeIcon.setContentDescription(appLabel);

        // time left, bottom right
        String left = left(c, it);
        if (!left.isEmpty()) {
            TextView t = Ui.text(c, 11, 0xFFFFFFFF, "sans-serif-medium");
            t.setText(left);
            t.setBackground(Ui.round(0xA6000000, Ui.dp(c, 6)));
            t.setPadding(Ui.dp(c, 6), Ui.dp(c, 1), Ui.dp(c, 6), Ui.dp(c, 2));
            t.setSingleLine(true);
            t.setMaxWidth(w - Ui.dp(c, 16));
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
            tl.setMargins(Ui.dp(c, 8), 0, 0, Ui.dp(c, 11));
            card.addView(t, tl);
        }

        // how much is watched, in the theme's accent
        if (it.dur > 0) { // 2.49: from the start too (a tester: «шкалы просмотра нет» at 0 min)
            LinearLayout bar = new LinearLayout(c);
            bar.setBackgroundColor(0x40FFFFFF);
            View done = new View(c);
            done.setBackgroundColor(skin.accent);
            float f = Math.max(0.03f, Math.min(1f, it.pos / (float) it.dur));
            bar.addView(done, new LinearLayout.LayoutParams(0, -1, f));
            bar.addView(new View(c), new LinearLayout.LayoutParams(0, -1, 1f - f));
            card.addView(bar, new FrameLayout.LayoutParams(-1, Ui.dp(c, 4), Gravity.BOTTOM));
        }

        GradientDrawable shine = new GradientDrawable();
        shine.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        shine.setGradientCenter(0.25f, 0f);
        shine.setGradientRadius(w * 0.75f);
        shine.setColors(new int[]{0x40FFFFFF, 0x00FFFFFF});
        gloss = new View(c);
        gloss.setBackground(shine);
        gloss.setAlpha(0f);
        card.addView(gloss, new FrameLayout.LayoutParams(-1, -1));

        if (ringColor == 1) {
            float gp = Math.max(Ui.dp(c, 20), h * 0.3f);
            glow = new Glow(c, gp, radius);
            glow.setColor(skin.accent);
            glow.setAlpha(0f);
            FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(-1, -1);
            int g = Math.round(gp);
            glp.setMargins(-g, -g, -g, -g);
            holder.addView(glow, glp);
        } else {
            glow = null;
        }
        holder.addView(card, new FrameLayout.LayoutParams(-1, -1));
        int stroke = Ui.dp(c, 3);
        int rc = ringColor == 1 || ringColor == AppTile.RING_DOT ? 0 : ringColor;
        ringView = new View(c);
        ringView.setBackground(Ui.ring(rc, stroke, radius + stroke));
        ringView.setOutlineProvider(null);
        ringView.setTranslationZ(Ui.dp(c, 40));
        ringView.setVisibility(INVISIBLE);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(-1, -1);
        rlp.setMargins(-stroke, -stroke, -stroke, -stroke);
        holder.addView(ringView, rlp);
        addView(holder, new LayoutParams(w, h));

        if (!compact) {
            TextView title = Ui.text(c, 14, 0xFFFFFFFF, "sans-serif-medium");
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setText(it.title);
            LayoutParams tl = new LayoutParams(w, -2);
            tl.topMargin = Math.round(h * 0.04f) + Ui.dp(c, 8);
            addView(title, tl);
            if (!TextUtils.isEmpty(it.sub)) {
                TextView sub = Ui.text(c, 12, 0x99FFFFFF, "sans-serif");
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setText(it.sub);
                addView(sub, new LayoutParams(w, -2));
            }
        }
        setOnFocusChangeListener((v, has) -> onFocus(has));
    }

    static float scale(int ringColor, int anim) {
        float s = ringColor == 0 || ringColor == 1 || ringColor == AppTile.RING_DOT ? 1.12f : 1.08f;
        return anim == Prefs.ANIM_OFF ? (ringColor == 0 ? s : 1f) : anim == Prefs.ANIM_SOFT ? 1f + (s - 1f) * 0.5f : s;
    }

    /** The room a card of [outW] keeps round itself for its zoom (HomeActivity counts what fits). */
    static int room(Context c, int outW, int ringColor, int anim) {
        return Math.round(outW * (scale(ringColor, Prefs.ANIM_FULL) - 1f) / 2f) + Ui.dp(c, 6);
    }

    /** «осталось 38 мин» with a length; the place («1:37:12») without one. */
    static String left(Context c, WatchHistory.Item it) {
        if (it.dur > 0) {
            long m = Math.max(1, (it.dur - it.pos + 30_000) / 60_000);
            return m >= 60 ? T.f("ещё {0} ч {1} мин", m / 60, m % 60) : T.f("ещё {0} мин", m);
        }
        if (it.pos < 1000) return "";
        long s = it.pos / 1000;
        return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    int cardHeight() { return h; }

    /** [picture] the player's; [badge] and [big] the app's round icon in two sizes; [colours] its
     *  wash for a card without a picture. Made off the screen's thread (HomeActivity.watchRow). */
    void setPictures(Bitmap picture, Bitmap badge, Bitmap big, Bitmap colours, int glowColour) {
        if (badge != null) badgeIcon.setImageBitmap(badge);
        if (picture != null) {
            art.setImageBitmap(picture);
            icon.setVisibility(GONE);
            wash.setVisibility(GONE);
        } else {
            if (big != null) icon.setImageBitmap(big);
            if (colours != null) wash.setImageBitmap(colours);
        }
        if (glow != null && glowColour != 0) glow.setColor(glowColour);
        if (anim != Prefs.ANIM_OFF && picture != null) {
            art.setAlpha(0f);
            art.animate().alpha(1f).setDuration(180).start();
        }
    }

    int cardWidth() { return w; }

    private void onFocus(boolean has) {
        android.view.ViewParent parent = getParent();
        if (parent instanceof View) ((View) parent).setTranslationZ(has ? 2f : 0f);
        setTranslationZ(has ? 1f : 0f);
        if (has && focusHook != null) focusHook.run();
        float s = has ? focusScale : 1f;
        float z = anim == Prefs.ANIM_OFF ? 0 : Ui.dp(getContext(), anim == Prefs.ANIM_SOFT ? 10 : 20);
        if (anim == Prefs.ANIM_OFF) {
            gloss.setAlpha(has ? 1f : 0f);
            if (glow != null) glow.setAlpha(has ? 1f : 0f);
        } else {
            gloss.animate().alpha(has ? 1f : 0f).setDuration(duration).start();
            if (glow != null) glow.animate().alpha(has ? 1f : 0f).setDuration(duration).start();
        }
        holder.animate().scaleX(s).scaleY(s).setDuration(duration).setInterpolator(EASE).start();
        card.animate().translationZ(has ? z : 0).setDuration(duration).setInterpolator(EASE).start();
        ringView.setVisibility(has && glow == null ? VISIBLE : INVISIBLE);
    }
}
