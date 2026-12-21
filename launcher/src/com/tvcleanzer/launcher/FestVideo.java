package com.tvcleanzer.launcher;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.Surface;
import android.view.TextureView;

/**
 * 2.85: a look may be a film, not a photo with something drawn over it (the owner, about the hearth:
 * «на видео которое на гемини, огонь ахуенный, а тут у нас странный… крупным планом»). A short clip from
 * res/raw goes round under the tiles; its end was made to lead into its beginning. The look's photo is
 * the clip's first frame and stays under it, so a TV that can't play the clip (or whose owner turned
 * the animation off) simply shows the still picture: this view is invisible until a frame has come. The clip is as dark as the photo
 * under its veil (made so), for the tiles and the clock to be read over a fire.
 */
final class FestVideo extends TextureView implements TextureView.SurfaceTextureListener {
    private final int raw;
    private MediaPlayer player;
    private Surface surface;
    private boolean wanted, prepared, shown;
    private int vw, vh;

    FestVideo(Context c, int raw) {
        super(c);
        this.raw = raw;
        setFocusable(false);
        setOpaque(false);
        setAlpha(0f);
        setSurfaceTextureListener(this);
    }

    static FestVideo of(Context c, Fest f) {
        try {
            if (f == null || f.video.isEmpty()) return null;
            int id = c.getResources().getIdentifier(f.video, "raw", c.getPackageName());
            return id == 0 ? null : new FestVideo(c, id);
        } catch (Throwable t) { return null; }
    }

    void start() { wanted = true; if (player == null) open(); else if (prepared) { try { player.start(); } catch (Throwable ignored) {} } }

    void stop() { wanted = false; try { if (player != null && prepared) player.pause(); } catch (Throwable ignored) {} }

    void release() {
        wanted = false;
        MediaPlayer m = player;
        player = null; prepared = false;
        if (m != null) { try { m.stop(); } catch (Throwable ignored) {} try { m.release(); } catch (Throwable ignored) {} }
    }

    private void open() {
        if (surface == null || !wanted || player != null) return;
        MediaPlayer m = new MediaPlayer();
        try {
            AssetFileDescriptor fd = getResources().openRawResourceFd(raw);
            m.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            fd.close();
            m.setSurface(surface);
            m.setLooping(true);
            m.setVolume(0f, 0f);
            m.setOnPreparedListener(mp -> {
                if (player != mp) return;
                prepared = true;
                vw = mp.getVideoWidth(); vh = mp.getVideoHeight();
                fit();
                if (wanted) { try { mp.start(); } catch (Throwable ignored) {} }
            });
            // some MediaTek players ignore setLooping and stop on the last frame (as with «Живые обои»)
            m.setOnCompletionListener(mp -> {
                if (player != mp || !wanted) return;
                try { mp.seekTo(0); mp.start(); } catch (Throwable ignored) {}
            });
            m.setOnErrorListener((mp, what, extra) -> {
                HomeKeyService.log("look film: can't play here (" + what + "/" + extra + "), the picture stays");
                if (player == mp) { release(); setAlpha(0f); shown = false; }
                return true;
            });
            player = m;
            m.prepareAsync();
        } catch (Throwable t) {
            HomeKeyService.log("look film: " + t);
            try { m.release(); } catch (Throwable ignored) {}
            player = null;
        }
    }

    /** Fills the screen as the photo does: the clip is cut at the sides or at the top and bottom, never squeezed. */
    private void fit() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || vw <= 0 || vh <= 0) return;
        float s = Math.max(w / (float) vw, h / (float) vh);
        Matrix m = new Matrix();
        m.setScale(vw * s / w, vh * s / h, w / 2f, h / 2f);
        setTransform(m);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w, h, ow, oh); fit(); }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { surface = new Surface(st); open(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { fit(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        release();
        try { if (surface != null) surface.release(); } catch (Throwable ignored) {}
        surface = null; shown = false;
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {
        if (shown) return;
        shown = true; // the first frame is here: over the photo, softly
        HomeKeyService.log("look film: playing " + vw + "x" + vh);
        animate().alpha(1f).setDuration(500).start();
    }
}
