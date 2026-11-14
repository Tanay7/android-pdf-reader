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
 */
public class MediaActivity extends Activity {
    VideoView v; MediaController mc; TextView label; int pos; boolean started, audio;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        Uri u = in.getData();
        if (u == null && Intent.ACTION_SEND.equals(in.getAction())) u = in.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        if (u == null) { finish(); return; }
        String name = Ui.name(this, u);
        setTitle(name);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        FrameLayout f = new FrameLayout(this);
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
    @Override protected void onPause() { super.onPause(); if (v != null) { pos = v.getCurrentPosition(); v.pause(); } }
    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); if (v != null) b.putInt("pos", v.getCurrentPosition()); }
    @Override public boolean onMenuItemSelected(int f, android.view.MenuItem it) { if (it.getItemId() == android.R.id.home) { finish(); return true; } return super.onMenuItemSelected(f, it); }
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (k == KeyEvent.KEYCODE_SPACE || k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) { if (v.isPlaying()) v.pause(); else v.start(); mc.show(); return true; }
        return super.onKeyDown(k, e);
    }
    @Override protected void onDestroy() { super.onDestroy(); if (v != null) v.stopPlayback(); }
}
