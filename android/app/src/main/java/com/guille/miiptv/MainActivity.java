package com.guille.miiptv;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.FrameLayout;
import androidx.webkit.WebViewAssetLoader;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {
  private static final String UA = "Mozilla/5.0 (Linux; Android) MiIPTV";
  private WebView web; private View full; private FrameLayout root; private Remote remote;
  private WebChromeClient chrome; private File dl;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    Tls.install(this);
    root = new FrameLayout(this);
    web = new WebView(this);
    root.addView(web, new FrameLayout.LayoutParams(-1, -1));
    setContentView(root);
    // Carpeta temporal para las listas descargadas: la página las lee desde /dl/ en vez de recibirlas como texto
    dl = new File(getCacheDir(), "dl"); dl.mkdirs();
    File[] old = dl.listFiles(); if (old != null) for (File f : old) f.delete();
    final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
      .addPathHandler("/dl/", new WebViewAssetLoader.InternalStoragePathHandler(this, dl))
      .addPathHandler("/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
    web.setWebViewClient(new WebViewClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        String host = r.getUrl().getHost();
        if ("appassets.androidplatform.net".equals(host)) return loader.shouldInterceptRequest(r.getUrl());
        // Solo se hace de intermediario con lo que va por http (logos, sobre todo);
        // lo https lo carga la WebView directamente y así lo guarda en su caché
        if (!"GET".equals(r.getMethod()) || !"http".equalsIgnoreCase(r.getUrl().getScheme())) return null;
        return proxy(r);
      }
    });
    chrome = new WebChromeClient() {
      @Override public void onShowCustomView(View view, CustomViewCallback cb) {
        full = view; root.addView(view, new FrameLayout.LayoutParams(-1, -1));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
      }
      @Override public void onHideCustomView() {
        if (full != null) { root.removeView(full); full = null; }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
      }
    };
    web.setWebChromeClient(chrome);
    web.addJavascriptInterface(new Object() {
      @JavascriptInterface public void play(String listJson, int index, String buffer) {
        // La lista va por memoria y no dentro del Intent: un Intent demasiado grande cierra la app
        PlayerActivity.pending = listJson;
        Intent i = new Intent(MainActivity.this, PlayerActivity.class);
        i.putExtra("index", index); i.putExtra("buffer", buffer); startActivity(i);
      }
      @JavascriptInterface public String remoteInfo() {
        String ip = Remote.ip();
        if (ip == null) return "{\"err\":\"red\"}";
        if (remote.port == 0) return "{\"err\":\"puerto\"}";
        return "{\"url\":\"http://" + ip + ":" + remote.port + "/?pin=" + remote.pin + "\",\"addr\":\"" + ip + ":" + remote.port + "\",\"pin\":\"" + remote.pin + "\"}";
      }
      @JavascriptInterface public void fetchList(final String url, final String id) {
        final String name = safe(id);
        new Thread(() -> {
          String ok = "false", msg = "", certHost = "";
          HttpURLConnection c = null;
          try {
            c = open(url, 20000, 60000, null);
            int code = c.getResponseCode();
            if (code >= 400) throw new Exception("el servidor respondió " + code);
            // Se guarda tal cual en un archivo, sin cargarla entera en memoria
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(new File(dl, name + ".txt"))) {
              byte[] buf = new byte[65536]; int n;
              while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
            ok = "true";
          } catch (Tls.CertError e) {
            certHost = e.host;
            msg = "el certificado de seguridad de " + e.host + " no es válido para este aparato";
          } catch (MalformedURLException e) { msg = "la URL no es válida (tiene que empezar por http:// o https://)";
          } catch (UnknownHostException e) { msg = "no se encuentra el servidor (¿URL mal escrita o sin internet?)";
          } catch (SocketTimeoutException e) { msg = "el servidor no responde (tiempo agotado)";
          } catch (Exception e) { msg = String.valueOf(e.getMessage());
          } finally { if (c != null) c.disconnect(); }
          final String js = "window.__fl&&__fl(" + JSONObject.quote(name) + "," + ok + "," + JSONObject.quote(msg)
            + "," + JSONObject.quote(certHost) + ")";
          runOnUiThread(() -> { if (!isDestroyed()) web.evaluateJavascript(js, null); });
        }).start();
      }
      // El usuario ha pulsado "Confiar en este servidor" tras un error de certificado
      @JavascriptInterface public void allowHost(String host) { Tls.allow(host); }
      @JavascriptInterface public void dlDone(String id) { new File(dl, safe(id) + ".txt").delete(); }
      @JavascriptInterface public boolean isTv() {
        return getPackageManager().hasSystemFeature("android.software.leanback");
      }
    }, "Android");
    remote = new Remote(text -> runOnUiThread(() -> {
      if (!isDestroyed()) web.evaluateJavascript("window.remoteLoad&&remoteLoad(" + JSONObject.quote(text) + ")", null);
    }));
    remote.start();
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    web.loadUrl("https://appassets.androidplatform.net/index.html");
  }

  /** Nombre de archivo seguro: solo letras y números. */
  private static String safe(String id) {
    String s = id == null ? "" : id.replaceAll("[^A-Za-z0-9]", "");
    return s.isEmpty() ? "lista" : s;
  }

  /** Abre la conexión siguiendo redirecciones a mano (también de http a https y al revés). */
  private static HttpURLConnection open(String u, int connectMs, int readMs, Map<String, String> headers) throws Exception {
    HttpURLConnection c = null;
    for (int i = 0; i < 6; i++) {
      String low = u.toLowerCase(Locale.ROOT);
      if (!low.startsWith("http://") && !low.startsWith("https://")) throw new MalformedURLException(u);
      URL url = new URL(u);
      c = (HttpURLConnection) url.openConnection();
      c.setInstanceFollowRedirects(false);
      c.setConnectTimeout(connectMs); c.setReadTimeout(readMs);
      c.setRequestProperty("User-Agent", UA);
      if (headers != null) for (Map.Entry<String, String> h : headers.entrySet()) {
        String k = h.getKey().toLowerCase(Locale.ROOT);
        if (k.equals("range") || k.equals("accept")) c.setRequestProperty(h.getKey(), h.getValue());
      }
      int code;
      try { code = c.getResponseCode(); }
      catch (IOException e) { if (Tls.isCertError(e)) throw new Tls.CertError(url.getHost(), e); throw e; }
      String loc = c.getHeaderField("Location");
      if (code >= 300 && code < 400 && loc != null) { u = new URL(new URL(u), loc).toString(); c.disconnect(); continue; }
      break;
    }
    return c;
  }

  // Descarga nativa: evita CORS y el bloqueo http/https del navegador
  private WebResourceResponse proxy(WebResourceRequest r) {
    try {
      HttpURLConnection c = open(r.getUrl().toString(), 15000, 30000, r.getRequestHeaders());
      int code = c.getResponseCode();
      String ct = c.getContentType(); String mime = "application/octet-stream", enc = null;
      if (ct != null) { String[] p = ct.split(";"); mime = p[0].trim();
        for (String x : p) if (x.trim().toLowerCase(Locale.ROOT).startsWith("charset=")) enc = x.trim().substring(8); }
      InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
      Map<String, String> hs = new HashMap<>();
      hs.put("Access-Control-Allow-Origin", "*");
      String cl = c.getHeaderField("Content-Range"); if (cl != null) hs.put("Content-Range", cl);
      String reason = c.getResponseMessage(); if (reason == null || reason.isEmpty()) reason = "OK";
      if (code == 206 || code == 200 || code >= 400)
        return new WebResourceResponse(mime, enc, code, reason, hs, in);
      return new WebResourceResponse(mime, enc, 200, "OK", hs, in);
    } catch (Exception e) { return null; }
  }

  @Override public void onBackPressed() {
    if (full != null) { chrome.onHideCustomView(); return; }
    // Primero se pregunta a la página: si tiene la ventana de listas abierta, la cierra y no se sale
    web.evaluateJavascript("(window.onBack&&window.onBack())?1:0", r -> {
      if ("1".equals(r) || isFinishing() || isDestroyed()) return;
      if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    });
  }

  @Override protected void onDestroy() {
    // Apaga el receptor del móvil para que no se queden puertos ocupados al volver a abrir la app
    if (remote != null) remote.stop();
    if (web != null) { root.removeView(web); web.destroy(); }
    super.onDestroy();
  }
}
