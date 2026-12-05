package com.guille.miiptv;

import android.app.Activity;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Toast;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

public class PlayerActivity extends Activity {
  private ExoPlayer player;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    PlayerView view = new PlayerView(this);
    setContentView(view);
    DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
      .setUserAgent("Mozilla/5.0 (Linux; Android) MiIPTV")
      .setAllowCrossProtocolRedirects(true)
      .setConnectTimeoutMs(15000).setReadTimeoutMs(30000);
    player = new ExoPlayer.Builder(this)
      .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(http)).build();
    view.setPlayer(player);
    String url = getIntent().getStringExtra("url");
    String t = getIntent().getStringExtra("title");
    if (t != null) Toast.makeText(this, t, Toast.LENGTH_SHORT).show();
    player.addListener(new Player.Listener() {
      @Override public void onPlayerError(PlaybackException e) {
        Toast.makeText(PlayerActivity.this, "No se pudo reproducir: " + e.getErrorCodeName(), Toast.LENGTH_LONG).show();
      }
    });
    player.setMediaItem(MediaItem.fromUri(url));
    player.prepare();
    player.setPlayWhenReady(true);
  }

  @Override protected void onStop() { super.onStop(); if (player != null) { player.release(); player = null; } finish(); }
}
