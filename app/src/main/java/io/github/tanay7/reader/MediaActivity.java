package io.github.tanay7.reader;

import android.app.Activity;
import android.content.Intent;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

/**
 * Audio and video through Android's own player, offline: whatever the phone plays (MP3, AAC / M4A, Ogg, Opus, FLAC,
 * WAV, AMR, MIDI; MP4, WebM, MKV, 3GP...). Tap to show or hide the controls (the player's own); audio shows its title and artist.
 * A video zooms with two fingers (up to 8x, around them), pans with one while zoomed, and double-tap zooms in or back.
 */
public class MediaActivity extends Activity {
    VideoView v; MediaController mc; TextView label; int pos; boolean started, audio;
    float z = 1, tx, ty; // the video's zoom and where it is moved to (its scale and translation, its top left corner fixed)
    android.view.ScaleGestureDetector sd; android.view.GestureDetector gd;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        Uri u = in.getData();
        if (u == null && Intent.ACTION_SEND.equals(in.getAction())) u = in.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        if (u == null) { finish(); return; }
        String name = Ui.name(this, u);
        setTitle(name);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        sd = new android.view.ScaleGestureDetector(this, new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(android.view.ScaleGestureDetector d) { zoom(z * d.getScaleFactor(), d.getFocusX(), d.getFocusY()); return true; }
        });
        sd.setQuickScaleEnabled(false);
        gd = new android.view.GestureDetector(this, new android.view.GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(android.view.MotionEvent e) { if (mc.isShowing()) mc.hide(); else mc.show(); return true; }
            @Override public boolean onDoubleTap(android.view.MotionEvent e) { zoom(z > 1.05f ? 1 : 2.5f, e.getX(), e.getY()); return true; }
            @Override public boolean onScroll(android.view.MotionEvent a, android.view.MotionEvent e, float dx, float dy) { if (!sd.isInProgress() && z > 1) { tx -= dx; ty -= dy; place(); } return true; }
        });
        FrameLayout f = new FrameLayout(this) {
            @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) { // a video: zoom, pan, taps here; audio: the player's own
                if (audio || v == null) return super.dispatchTouchEvent(e);
                sd.onTouchEvent(e); gd.onTouchEvent(e);
                return true;
            }
            @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w, h, ow, oh); z = 1; tx = 0; ty = 0; place(); } // turned: fitted again
        };
        f.setBackgroundColor(0xFF000000);
        v = new VideoView(this);
        f.addView(v, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        label = new TextView(this);
        label.setGravity(Gravity.CENTER); label.setTextColor(0xFFFFFFFF); label.setTextSize(18); label.setText("♪\n\n" + name);
        int p = Ui.dp(this, 24); label.setPadding(p, p, p, p); label.setVisibility(android.view.View.GONE); // shown once the file turns out to be audio
        f.addView(label, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        mc = new MediaController(this) { // audio: nothing to look at, so the controls stay up until tapped away
            @Override public void show(int timeout) { super.show(audio ? 0 : timeout); }
        };
        mc.setAnchorView(f);
        v.setMediaController(mc);
        if (b != null) pos = b.getInt("pos");
        v.setOnPreparedListener(mp -> {
            audio = mp.getVideoWidth() == 0;
            label.setVisibility(audio ? android.view.View.VISIBLE : android.view.View.GONE);
            if (pos > 0) v.seekTo(pos);
            if (!started) { started = true; v.start(); }
            if (audio) mc.show();
        });
        v.setOnCompletionListener(mp -> mc.show(0));
        v.setOnErrorListener((mp, what, extra) -> { Ui.toast(this, "This phone can't play this file"); finish(); return true; });
        Ui.content(this, f);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Uri src = u;
        new Thread(() -> { // title, artist and album for audio, from the file's own tags
            String tags = null;
            try (MediaMetadataRetriever r = new MediaMetadataRetriever()) {
                r.setDataSource(this, src);
                StringBuilder s = new StringBuilder();
                for (int k : new int[]{MediaMetadataRetriever.METADATA_KEY_TITLE, MediaMetadataRetriever.METADATA_KEY_ARTIST, MediaMetadataRetriever.METADATA_KEY_ALBUM}) {
                    String x = r.extractMetadata(k);
                    if (x != null && !x.isBlank()) s.append(s.length() > 0 ? "\n" : "").append(x.trim());
                }
                if (s.length() > 0) tags = s.toString();
            } catch (Exception ignored) { }
            String tg = tags;
            if (tg != null) runOnUiThread(() -> { if (!isDestroyed()) label.setText("♪\n\n" + tg); });
        }, "tags").start();
        v.setVideoURI(u);
        Ui.apply(this);
    }
    /** The video at zoom k (1 to 8), the point at fx, fy (of the screen it is shown on) staying where it is. */
    void zoom(float k, float fx, float fy) {
        k = Math.max(1, Math.min(8, k));
        float lx = (fx - v.getLeft() - tx) / z, ly = (fy - v.getTop() - ty) / z; // that point of the video, unzoomed
        z = k; tx = fx - v.getLeft() - lx * z; ty = fy - v.getTop() - ly * z;
        place();
        android.util.Log.i(PdfView.TAG, "media: zoom " + Math.round(z * 100) / 100f);
    }
    /** The zoom and move applied, kept so the video covers the place it has unzoomed. */
    void place() {
        if (v == null) return;
        float w = v.getWidth(), h = v.getHeight();
        tx = Math.min(0, Math.max(w - w * z, tx)); ty = Math.min(0, Math.max(h - h * z, ty));
        v.setPivotX(0); v.setPivotY(0); v.setScaleX(z); v.setScaleY(z); v.setTranslationX(tx); v.setTranslationY(ty);
    }
    @Override protected void onPause() { super.onPause(); if (v != null) { int p = v.getCurrentPosition(); if (p > 0) pos = p; v.pause(); } } // (0: not ready yet)
    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putInt("pos", pos); } // (as onPause read it: by now the player may be gone)
    @Override public boolean onMenuItemSelected(int f, android.view.MenuItem it) { if (it.getItemId() == android.R.id.home) { finish(); return true; } return super.onMenuItemSelected(f, it); }
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (k == KeyEvent.KEYCODE_SPACE || k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) { if (v.isPlaying()) v.pause(); else v.start(); mc.show(); return true; }
        return super.onKeyDown(k, e);
    }
    @Override protected void onDestroy() { super.onDestroy(); if (v != null) v.stopPlayback(); }
}
