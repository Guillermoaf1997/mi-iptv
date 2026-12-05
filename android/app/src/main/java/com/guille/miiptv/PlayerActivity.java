package com.guille.miiptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.Toast;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import android.os.Handler;
import android.os.Looper;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import org.json.JSONArray;

public class PlayerActivity extends Activity {
  /** Canales para el zapping. MainActivity los deja aquí justo antes de abrir el reproductor
   *  (dentro del Intent no caben listas grandes). */
  static volatile String pending;
  private ExoPlayer player; private PlayerView view;
  private JSONArray list; private int idx; private int retries = 0;
  private final Handler h = new Handler(Looper.getMainLooper());

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    Tls.install(this);
    try { list = new JSONArray(pending); } catch (Exception e) { list = new JSONArray(); }
    if (list.length() == 0) { finish(); return; }
    idx = getIntent().getIntExtra("index", 0);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    view = new PlayerView(this);
    view.setControllerShowTimeoutMs(3000);
    view.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS);
    setContentView(view);
    DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
      .setUserAgent("Mozilla/5.0 (Linux; Android) MiIPTV")
      .setAllowCrossProtocolRedirects(true)
      .setConnectTimeoutMs(8000).setReadTimeoutMs(15000);
    String mode = getIntent().getStringExtra("buffer"); if (mode == null) mode = "equilibrado";
    int[] b2 = mode.equals("rapido") ? new int[]{15000, 30000, 1000, 2000}
             : mode.equals("estable") ? new int[]{40000, 90000, 4000, 8000}
             : new int[]{25000, 50000, 2500, 5000};
    DefaultLoadControl load = new DefaultLoadControl.Builder()
      .setBufferDurationsMs(b2[0], b2[1], b2[2], b2[3])
      .setPrioritizeTimeOverSizeThresholds(true).build();
    DefaultRenderersFactory rf = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
    DefaultTrackSelector ts = new DefaultTrackSelector(this);
    if (getPackageManager().hasSystemFeature("android.software.leanback"))
      ts.setParameters(ts.buildUponParameters().setTunnelingEnabled(true));
    player = new ExoPlayer.Builder(this, rf)
      .setLoadControl(load).setTrackSelector(ts)
      .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(http)
        .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(2))).build();
    view.setPlayer(player);
    player.addListener(new Player.Listener() {
      @Override public void onPlayerError(PlaybackException e) {
        if (player == null) return;
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
          player.seekToDefaultPosition(); player.prepare(); return;
        }
        // Certificado no reconocido: reintentar no sirve, se pregunta si confiar en el servidor
        String bad = Tls.isCertError(e) ? failedHost(e) : null;
        if (bad != null && !Tls.isAllowed(bad)) { askTrust(bad); return; }
        if (retries < 2) {
          retries++;
          Toast.makeText(PlayerActivity.this, "Reconectando… (" + retries + "/2)", Toast.LENGTH_SHORT).show();
          h.postDelayed(() -> { if (player != null) { player.seekToDefaultPosition(); player.prepare(); } }, 1500L * retries);
        } else {
          String host = "";
          try { host = android.net.Uri.parse(list.getJSONObject(idx).getString("u")).getHost(); } catch (Exception ignored) {}
          Toast.makeText(PlayerActivity.this, "No se pudo reproducir (" + host + "): " + e.getErrorCodeName()
            + (e.getCause() != null ? "\n" + e.getCause().getMessage() : ""), Toast.LENGTH_LONG).show();
        }
      }
      @Override public void onPlaybackStateChanged(int st) { if (st == Player.STATE_READY) retries = 0; }
    });
    tune(0);
  }

  /** Servidor que ha fallado: el de la petición que dio el error o, si no se sabe, el del canal. */
  private String failedHost(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause())
      if (t instanceof HttpDataSource.HttpDataSourceException) {
        HttpDataSource.HttpDataSourceException x = (HttpDataSource.HttpDataSourceException) t;
        if (x.dataSpec != null && x.dataSpec.uri != null && x.dataSpec.uri.getHost() != null) return x.dataSpec.uri.getHost();
      }
    try { return android.net.Uri.parse(list.getJSONObject(idx).getString("u")).getHost(); } catch (Exception ignored) { return null; }
  }

  private void askTrust(String host) {
    if (isFinishing() || isDestroyed()) return;
    new AlertDialog.Builder(this)
      .setTitle("Certificado no válido")
      .setMessage("El servidor " + host + " tiene un certificado de seguridad que este aparato no reconoce "
        + "(caducado, autofirmado o un Android antiguo).\n\nContinúa solo si confías en tu proveedor de la lista.")
      .setPositiveButton("Confiar y reproducir", (d, w) -> {
        Tls.allow(host); retries = 0;
        if (player != null) { player.seekToDefaultPosition(); player.prepare(); }
      })
      .setNegativeButton("Cancelar", null)
      .show();
  }

  private void tune(int d) {
    if (list.length() == 0) return;
    idx = (idx + d + list.length()) % list.length(); retries = 0;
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

  @Override protected void onStop() { super.onStop(); h.removeCallbacksAndMessages(null); if (player != null) { player.release(); player = null; } finish(); }
}
