package com.guille.miiptv;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.Toast;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import org.json.JSONArray;

public class PlayerActivity extends Activity {
  private ExoPlayer player; private PlayerView view;
  private JSONArray list; private int idx;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    view = new PlayerView(this);
    view.setControllerShowTimeoutMs(3000);
    setContentView(view);
    DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
      .setUserAgent("Mozilla/5.0 (Linux; Android) MiIPTV")
      .setAllowCrossProtocolRedirects(true)
      .setConnectTimeoutMs(15000).setReadTimeoutMs(30000);
    player = new ExoPlayer.Builder(this)
      .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(http)).build();
    view.setPlayer(player);
    player.addListener(new Player.Listener() {
      @Override public void onPlayerError(PlaybackException e) {
        Toast.makeText(PlayerActivity.this, "No se pudo reproducir: " + e.getErrorCodeName(), Toast.LENGTH_LONG).show();
      }
    });
    try { list = new JSONArray(getIntent().getStringExtra("list")); } catch (Exception e) { list = new JSONArray(); }
    idx = getIntent().getIntExtra("index", 0);
    tune(0);
  }

  private void tune(int d) {
    if (list.length() == 0) return;
    idx = (idx + d + list.length()) % list.length();
    try {
      String u = list.getJSONObject(idx).getString("u");
      String n = list.getJSONObject(idx).getString("n");
      Toast.makeText(this, (idx + 1) + ". " + n, Toast.LENGTH_SHORT).show();
      player.setMediaItem(MediaItem.fromUri(u));
      player.prepare(); player.setPlayWhenReady(true);
    } catch (Exception ignored) {}
  }

  // Zapping: canal arriba/abajo, o flechas arriba/abajo con los controles ocultos
  @Override public boolean dispatchKeyEvent(KeyEvent e) {
    if (e.getAction() == KeyEvent.ACTION_DOWN) {
      int k = e.getKeyCode();
      boolean hidden = !view.isControllerFullyVisible();
      if (k == KeyEvent.KEYCODE_CHANNEL_UP || (hidden && k == KeyEvent.KEYCODE_DPAD_UP)) { tune(-1); return true; }
      if (k == KeyEvent.KEYCODE_CHANNEL_DOWN || (hidden && k == KeyEvent.KEYCODE_DPAD_DOWN)) { tune(1); return true; }
    }
    return super.dispatchKeyEvent(e);
  }

  @Override protected void onStop() { super.onStop(); if (player != null) { player.release(); player = null; } finish(); }
}
