package com.tvcleanzer.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 1.46 «Сейчас играет» (an idea from couch-tv): a small card on the home screen with what plays
 * (music in the background, a podcast, a paused video), its cover from the session, and
 * ⏮ ⏯ ⏭; OK on the words opens the app. Shown only while something plays or is paused.
 * Off by default; needs the notification listener the phone allows (NowPlayingListener).
 */
final class NowPlaying extends LinearLayout {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ImageView art;
    private final TextView title, sub;
    private final Btn playBtn;
    private MediaSessionManager msm;
    private MediaController ctl;
    private MediaSessionManager.OnActiveSessionsChangedListener sessions;
    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState s) { show(); }
        @Override public void onMetadataChanged(MediaMetadata m) { show(); }
        @Override public void onSessionDestroyed() { pick(null); }
    };

    /** Has the phone allowed the listener (so the TV's sessions can be seen)? */
    static boolean allowed(Context c) {
        try {
            String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
            return s != null && s.contains(c.getPackageName() + "/");
        } catch (Throwable t) {
            return false;
        }
    }

    NowPlaying(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(c, 10);
        setPadding(p, p, p, p);
        // 2.12: the home's own glass is set by HomeActivity (a tester: «она отличается от всего»)
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD9141A24);
        bg.setCornerRadius(Ui.dp(c, 18));
        setBackground(bg);
        setVisibility(GONE);
        setClipChildren(false);
        setClipToPadding(false);

        art = new ImageView(c);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setClipToOutline(true);
        GradientDrawable ab = new GradientDrawable();
        ab.setColor(0x33FFFFFF);
        ab.setCornerRadius(Ui.dp(c, 10));
        art.setBackground(ab);
        int as = Ui.dp(c, 60); // 2.15: larger (a tester: «текстом можно добавить»)
        addView(art, new LayoutParams(as, as));

        LinearLayout words = new LinearLayout(c);
        words.setOrientation(VERTICAL);
        words.setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 8), 0);
        title = Ui.text(c, 17, 0xFFFFFFFF, "sans-serif-medium");
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        sub = Ui.text(c, 14, 0xB3FFFFFF, "sans-serif");
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(title);
        words.addView(sub);
        words.setFocusable(true);
        words.setClickable(true);
        words.setPadding(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6));
        // 2.12: picked like every other plate — the selection colour, dark words, a smooth grow
        final float wr = Ui.dp(c, 12);
        words.setOnFocusChangeListener((x, has) -> {
            int sel = Ui.sel(getContext()), ink = Ui.ink(sel);
            x.setBackground(has ? Ui.round(sel, wr) : null);
            title.setTextColor(has ? ink : 0xFFFFFFFF);
            sub.setTextColor(has ? (ink & 0xFFFFFF) | 0xB3000000 : 0xB3FFFFFF);
            // 2.15: grows to the right, away from the cover (it ran over the logo)
            x.setPivotX(0);
            x.setPivotY(x.getHeight() / 2f);
            x.animate().scaleX(has ? 1.05f : 1f).scaleY(has ? 1.05f : 1f).setDuration(160).start();
        });
        words.setOnClickListener(v -> openApp());
        LayoutParams wl = new LayoutParams(Ui.dp(c, 260), LayoutParams.WRAP_CONTENT);
        wl.leftMargin = Ui.dp(c, 14); // 2.15: room between the cover and the picked words
        wl.rightMargin = Ui.dp(c, 18);
        addView(words, wl);

        addView(button(Btn.PREV, KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        playBtn = button(Btn.PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        addView(playBtn);
        addView(button(Btn.NEXT, KeyEvent.KEYCODE_MEDIA_NEXT));
        // 2.99: back to the player itself, full screen (U.N.Owen: «тумблер/кнопочку в плашку…
        // чтоб это окно вернуть в полноэкранный режим»); the words did it, unseen
        Btn full = new Btn(c, Btn.FULL);
        int fs = Ui.dp(c, 48);
        LayoutParams fl = new LayoutParams(fs, fs);
        fl.leftMargin = Ui.dp(c, 10);
        full.setLayoutParams(fl);
        full.setContentDescription(T.t("На весь экран"));
        full.setOnClickListener(v -> openApp());
        addView(full);
    }

    /** 2.12: drawn buttons — the ⏯ characters came out as the TV's orange emoji (a tester's video). */
    private Btn button(int kind, final int key) {
        Btn b = new Btn(getContext(), kind);
        int s = Ui.dp(getContext(), 48);
        LayoutParams lp = new LayoutParams(s, s);
        lp.leftMargin = Ui.dp(getContext(), 4);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> press(key));
        return b;
    }

    /** A round media button: a white sign; picked, a disc in the selection colour with a dark sign. */
    static final class Btn extends View {
        static final int PREV = 0, PLAY = 1, PAUSE = 2, NEXT = 3, FULL = 4;
        int kind;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();

        Btn(Context c, int kind) {
            super(c);
            this.kind = kind;
            setFocusable(true);
            setClickable(true);
            if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);
            setOnFocusChangeListener((v, has) -> {
                v.animate().scaleX(has ? 1.15f : 1f).scaleY(has ? 1.15f : 1f).setDuration(160).start();
                v.invalidate();
            });
        }

        void set(int kind) {
            if (this.kind != kind) { this.kind = kind; invalidate(); }
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), cx = w / 2f, cy = getHeight() / 2f, u = w * 0.13f;
            boolean f = isFocused();
            int sel = Ui.sel(getContext());
            p.setStyle(android.graphics.Paint.Style.FILL);
            if (f) {
                p.setColor(sel);
                c.drawCircle(cx, cy, w / 2f, p);
            }
            p.setColor(f ? Ui.ink(sel) : 0xF2FFFFFF);
            path.reset();
            if (kind == PLAY) {
                path.moveTo(cx - u * 0.8f, cy - u * 1.3f);
                path.lineTo(cx + u * 1.4f, cy);
                path.lineTo(cx - u * 0.8f, cy + u * 1.3f);
                path.close();
                c.drawPath(path, p);
            } else if (kind == PAUSE) {
                float bw = u * 0.6f, bh = u * 1.25f;
                c.drawRoundRect(new android.graphics.RectF(cx - u * 0.95f, cy - bh, cx - u * 0.95f + bw, cy + bh), bw / 3, bw / 3, p);
                c.drawRoundRect(new android.graphics.RectF(cx + u * 0.95f - bw, cy - bh, cx + u * 0.95f, cy + bh), bw / 3, bw / 3, p);
            } else if (kind == FULL) {
                // four corners, the usual «full screen» sign
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(u * 0.42f);
                p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                float a = u * 1.25f, l = u * 0.75f;
                for (int sx = -1; sx <= 1; sx += 2)
                    for (int sy = -1; sy <= 1; sy += 2) {
                        float x = cx + sx * a, y = cy + sy * a;
                        c.drawLine(x, y, x - sx * l, y, p);
                        c.drawLine(x, y, x, y - sy * l, p);
                    }
                p.setStyle(android.graphics.Paint.Style.FILL);
            } else {
                float d = kind == NEXT ? 1 : -1;
                for (int k = 0; k < 2; k++) {
                    float x0 = cx + d * (k == 0 ? -u * 1.1f : 0);
                    path.reset();
                    path.moveTo(x0, cy - u);
                    path.lineTo(x0 + d * u * 1.1f, cy);
                    path.lineTo(x0, cy + u);
                    path.close();
                    c.drawPath(path, p);
                }
                float bx = cx + d * u * 1.2f;
                c.drawRect(Math.min(bx, bx + d * u * 0.3f), cy - u, Math.max(bx, bx + d * u * 0.3f), cy + u, p);
            }
        }
    }

    private void press(int key) {
        MediaController c = ctl;
        if (c == null) return;
        try {
            MediaController.TransportControls t = c.getTransportControls();
            if (key == KeyEvent.KEYCODE_MEDIA_NEXT) t.skipToNext();
            else if (key == KeyEvent.KEYCODE_MEDIA_PREVIOUS) t.skipToPrevious();
            else {
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) t.pause(); else t.play();
            }
        } catch (Throwable t) {
            HomeKeyService.log("now playing: " + t);
        }
    }

    private void openApp() {
        MediaController c = ctl;
        if (c == null) return;
        try {
            if (c.getSessionActivity() != null && !WatchHistory.badOpener(c.getPackageName())) {
                HomeActivity.sendFromHome(getContext(), c.getSessionActivity());
                return;
            }
            android.content.pm.PackageManager pm = getContext().getPackageManager();
            Intent i = pm.getLeanbackLaunchIntentForPackage(c.getPackageName());
            if (i == null) i = pm.getLaunchIntentForPackage(c.getPackageName());
            if (i != null) getContext().startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            HomeKeyService.log("now playing: " + t);
        }
    }

    /** The home came to the front: follow the TV's sessions. */
    void resume() {
        if (!allowed(getContext())) {
            setVisibility(GONE);
            return;
        }
        try {
            msm = (MediaSessionManager) getContext().getSystemService(Context.MEDIA_SESSION_SERVICE);
            ComponentName me = new ComponentName(getContext(), NowPlayingListener.class);
            sessions = list -> main.post(() -> pick(list));
            msm.addOnActiveSessionsChangedListener(sessions, me, main);
            pick(msm.getActiveSessions(me));
        } catch (Throwable t) {
            HomeKeyService.log("now playing: " + t);
            setVisibility(GONE);
        }
    }

    void pause() {
        try { if (msm != null && sessions != null) msm.removeOnActiveSessionsChangedListener(sessions); } catch (Throwable ignored) {}
        sessions = null;
        if (ctl != null) try { ctl.unregisterCallback(cb); } catch (Throwable ignored) {}
        ctl = null;
    }

    /** The session to show: one that plays, else the first paused one with a title. */
    private void pick(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            for (MediaController c : list) {
                if (c.getPackageName().equals(getContext().getPackageName())) continue;
                PlaybackState s = c.getPlaybackState();
                int st = s == null ? 0 : s.getState();
                if (st == PlaybackState.STATE_PLAYING) { best = c; break; }
                if (best == null && st == PlaybackState.STATE_PAUSED && c.getMetadata() != null) best = c;
            }
        }
        if (ctl != null && (best == null || !best.getSessionToken().equals(ctl.getSessionToken()))) {
            try { ctl.unregisterCallback(cb); } catch (Throwable ignored) {}
            ctl = null;
        }
        if (best != null && ctl == null) {
            ctl = best;
            try { ctl.registerCallback(cb, main); } catch (Throwable ignored) {}
        }
        show();
    }

    private void show() {
        MediaController c = ctl;
        MediaMetadata m = c == null ? null : c.getMetadata();
        PlaybackState s = c == null ? null : c.getPlaybackState();
        int st = s == null ? 0 : s.getState();
        CharSequence t = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_TITLE);
        if (c == null || TextUtils.isEmpty(t) || (st != PlaybackState.STATE_PLAYING && st != PlaybackState.STATE_PAUSED
                && st != PlaybackState.STATE_BUFFERING)) {
            if (getVisibility() != GONE) setVisibility(GONE);
            return;
        }
        title.setText(t);
        CharSequence a = m.getText(MediaMetadata.METADATA_KEY_ARTIST);
        if (TextUtils.isEmpty(a)) a = m.getText(MediaMetadata.METADATA_KEY_ALBUM);
        if (TextUtils.isEmpty(a)) a = label(c.getPackageName());
        sub.setText(a);
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        art.setImageBitmap(b);
        art.setVisibility(b == null ? GONE : VISIBLE);
        playBtn.set(st == PlaybackState.STATE_PLAYING ? Btn.PAUSE : Btn.PLAY);
        setVisibility(VISIBLE);
    }

    private String label(String pkg) {
        try {
            android.content.pm.PackageManager pm = getContext().getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }
}
