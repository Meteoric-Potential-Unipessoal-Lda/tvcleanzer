package com.tvcleanzer.launcher;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.view.SurfaceHolder;

import java.nio.ByteBuffer;

/**
 * 3.20: the live wallpaper's picture alone, while another app plays music. MediaPlayer opens an audio
 * output even at volume 0, and on a MiTV-AFKR0 every time ours was let go (the next video's turn, the
 * settings opened) the music of the app behind stopped («музыку вырубило, как только обои поменялись»).
 * This one never touches the sound: the video track goes straight from the file to the decoder.
 * A MediaPlayer by type, so LiveWall drives both the same way; nothing of the real one is started.
 */
final class SilentVideo extends MediaPlayer {
    private final Handler main = new Handler(Looper.getMainLooper());
    private String path;
    private Surface surface;
    private Thread thread;
    private volatile boolean quit, playing, loop, again;
    private volatile int width, height, duration, position;
    private OnPreparedListener onPrepared;
    private OnCompletionListener onEnd;
    private OnErrorListener onError;
    private OnInfoListener onInfo;

    @Override public void setDataSource(String p) { path = p; }
    @Override public void setDisplay(SurfaceHolder h) { surface = h == null ? null : h.getSurface(); }
    @Override public void setSurface(Surface s) { surface = s; }
    @Override public void setLooping(boolean v) { loop = v; }
    @Override public boolean isLooping() { return loop; }
    @Override public void setVolume(float l, float r) {}
    @Override public void setOnPreparedListener(OnPreparedListener l) { onPrepared = l; }
    @Override public void setOnCompletionListener(OnCompletionListener l) { onEnd = l; }
    @Override public void setOnErrorListener(OnErrorListener l) { onError = l; }
    @Override public void setOnInfoListener(OnInfoListener l) { onInfo = l; }
    @Override public int getVideoWidth() { return width; }
    @Override public int getVideoHeight() { return height; }
    @Override public int getDuration() { return duration; }
    @Override public int getCurrentPosition() { return position; }
    @Override public boolean isPlaying() { return playing; }
    @Override public void start() { playing = true; }
    @Override public void pause() { playing = false; }
    @Override public void seekTo(int ms) { again = true; position = 0; } // only ever to the start
    @Override public void stop() { end(); }

    @Override
    public void release() {
        end();
        super.release();
    }

    @Override
    public void prepareAsync() {
        thread = new Thread(this::run, "wall video");
        thread.start();
    }

    /** The surface has to be free before the next player takes it. */
    private void end() {
        quit = true;
        playing = false;
        Thread t = thread;
        thread = null;
        if (t == null) return;
        t.interrupt();
        try { t.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private void tell(final Runnable r) { main.post(() -> { if (!quit) r.run(); }); }

    private void run() {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(path);
            MediaFormat f = null;
            for (int i = 0; i < ex.getTrackCount() && f == null; i++) {
                MediaFormat t = ex.getTrackFormat(i);
                if (String.valueOf(t.getString(MediaFormat.KEY_MIME)).startsWith("video/")) {
                    f = t;
                    ex.selectTrack(i);
                }
            }
            if (f == null) throw new java.io.IOException("no video track");
            // the decoder turns the picture itself; the size is told the way it is seen
            int turn = f.containsKey("rotation-degrees") ? f.getInteger("rotation-degrees") : 0;
            int w = f.getInteger(MediaFormat.KEY_WIDTH), h = f.getInteger(MediaFormat.KEY_HEIGHT);
            width = turn % 180 == 0 ? w : h;
            height = turn % 180 == 0 ? h : w;
            duration = f.containsKey(MediaFormat.KEY_DURATION) ? (int) (f.getLong(MediaFormat.KEY_DURATION) / 1000) : 0;
            codec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            codec.configure(f, surface, null, 0);
            codec.start();
            tell(() -> { if (onPrepared != null) onPrepared.onPrepared(this); });
            play(ex, codec);
        } catch (Throwable t) {
            if (!quit) {
                HomeKeyService.log("live wallpaper, picture only: " + t);
                playing = false;
                tell(() -> { if (onError != null) onError.onError(this, MEDIA_ERROR_UNKNOWN, 0); });
            }
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignored) {}
                try { codec.release(); } catch (Throwable ignored) {}
            }
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    private void play(MediaExtractor ex, MediaCodec codec) throws Exception {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean fed = false, seen = false; // the whole file is with the decoder; a frame was shown
        long zero = -1;                    // the clock's time of the video's start
        while (!quit) {
            if (again) {
                again = false;
                codec.flush();
                ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                fed = false;
                zero = -1;
            }
            if (!playing) {
                Thread.sleep(20);
                zero = -1;
                continue;
            }
            if (!fed) {
                int i = codec.dequeueInputBuffer(5_000);
                if (i >= 0) {
                    ByteBuffer b = codec.getInputBuffer(i);
                    int n = ex.readSampleData(b, 0);
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        fed = true;
                    } else {
                        codec.queueInputBuffer(i, 0, n, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                }
            }
            int o = codec.dequeueOutputBuffer(info, 5_000);
            if (o < 0) continue;
            boolean end = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            if (info.size > 0 || !end) {
                long pts = info.presentationTimeUs * 1000, now = System.nanoTime();
                if (zero < 0 || now - zero - pts > 500_000_000L) zero = now - pts; // the start, or far behind: from here on
                long wait = zero + pts - now;
                while (wait > 15_000_000L && !quit && !again) {
                    Thread.sleep(Math.min(40, (wait - 10_000_000L) / 1_000_000L));
                    wait = zero + pts - System.nanoTime();
                }
                position = (int) (info.presentationTimeUs / 1000);
                // a little late is still shown, more is dropped so that the clip keeps its pace
                codec.releaseOutputBuffer(o, !quit && (!seen || wait > -60_000_000L));
                if (!seen) {
                    seen = true;
                    tell(() -> { if (onInfo != null) onInfo.onInfo(this, MEDIA_INFO_VIDEO_RENDERING_START, 0); });
                }
            } else {
                codec.releaseOutputBuffer(o, false);
            }
            if (end) {
                if (loop) again = true;
                else {
                    playing = false;
                    tell(() -> { if (onEnd != null) onEnd.onCompletion(this); });
                }
            }
        }
    }
}
