package com.guille.miiptv;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.FrameLayout;
import androidx.webkit.WebViewAssetLoader;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;

public class MainActivity extends Activity {
  private WebView web; private View full; private FrameLayout root; private Remote remote;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    root = new FrameLayout(this);
    web = new WebView(this);
    root.addView(web, new FrameLayout.LayoutParams(-1, -1));
    setContentView(root);
    final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
      .addPathHandler("/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
    web.setWebViewClient(new WebViewClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        String host = r.getUrl().getHost();
        if ("appassets.androidplatform.net".equals(host)) return loader.shouldInterceptRequest(r.getUrl());
        if (!"GET".equals(r.getMethod())) return null;
        return proxy(r);
      }
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public void onShowCustomView(View view, CustomViewCallback cb) {
        full = view; root.addView(view, new FrameLayout.LayoutParams(-1, -1));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
      }
      @Override public void onHideCustomView() {
        if (full != null) { root.removeView(full); full = null; }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
      }
    });
    web.addJavascriptInterface(new Object() {
      @JavascriptInterface public void play(String listJson, int index, String buffer) {
        android.content.Intent i = new android.content.Intent(MainActivity.this, PlayerActivity.class);
        i.putExtra("list", listJson); i.putExtra("index", index); i.putExtra("buffer", buffer); startActivity(i);
      }
      @JavascriptInterface public String remoteInfo() {
        String ip = Remote.ip();
        if (ip == null || remote.port == 0) return "";
        return "{\"url\":\"http://" + ip + ":" + remote.port + "/?pin=" + remote.pin + "\",\"addr\":\"" + ip + ":" + remote.port + "\",\"pin\":\"" + remote.pin + "\"}";
      }
      @JavascriptInterface public void fetchList(final String url, final String id) {
        new Thread(() -> {
          String ok = "false", body;
          try {
            String u = url; HttpURLConnection c = null;
            for (int i = 0; i < 6; i++) {
              c = (HttpURLConnection) new URL(u).openConnection();
              c.setInstanceFollowRedirects(false);
              c.setConnectTimeout(20000); c.setReadTimeout(60000);
              c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MiIPTV");
              int code = c.getResponseCode();
              if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                u = new URL(new URL(u), c.getHeaderField("Location")).toString(); c.disconnect(); continue;
              }
              break;
            }
            int code = c.getResponseCode();
            if (code >= 400) throw new Exception("el servidor respondió " + code);
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            InputStream in = c.getInputStream(); byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            body = b.toString("UTF-8"); ok = "true";
          } catch (java.net.UnknownHostException e) { body = "no se encuentra el servidor (¿URL mal escrita o sin internet?)";
          } catch (java.net.SocketTimeoutException e) { body = "el servidor no responde (tiempo agotado)";
          } catch (Exception e) { body = String.valueOf(e.getMessage()); }
          final String js = "window.__fl&&__fl(" + org.json.JSONObject.quote(id) + "," + ok + "," + org.json.JSONObject.quote(body) + ")";
          runOnUiThread(() -> web.evaluateJavascript(js, null));
        }).start();
      }
      @JavascriptInterface public boolean isTv() {
        return getPackageManager().hasSystemFeature("android.software.leanback");
      }
    }, "Android");
    remote = new Remote(text -> runOnUiThread(() ->
      web.evaluateJavascript("window.remoteLoad&&remoteLoad(" + org.json.JSONObject.quote(text) + ")", null)));
    remote.start();
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    web.loadUrl("https://appassets.androidplatform.net/index.html");
  }

  // Descarga nativa: evita CORS y el bloqueo http/https del navegador
  private WebResourceResponse proxy(WebResourceRequest r) {
    try {
      String u = r.getUrl().toString();
      HttpURLConnection c = null;
      for (int i = 0; i < 5; i++) {
        c = (HttpURLConnection) new URL(u).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(15000); c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MiIPTV");
        for (Map.Entry<String, String> h : r.getRequestHeaders().entrySet()) {
          String k = h.getKey().toLowerCase();
          if (k.equals("range") || k.equals("accept")) c.setRequestProperty(h.getKey(), h.getValue());
        }
        int code = c.getResponseCode();
        if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
          u = new URL(new URL(u), c.getHeaderField("Location")).toString(); c.disconnect(); continue;
        }
        break;
      }
      int code = c.getResponseCode();
      String ct = c.getContentType(); String mime = "application/octet-stream", enc = null;
      if (ct != null) { String[] p = ct.split(";"); mime = p[0].trim();
        for (String x : p) if (x.trim().toLowerCase().startsWith("charset=")) enc = x.trim().substring(8); }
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
    if (full != null) { web.getWebChromeClient().onHideCustomView(); return; }
    if (web.canGoBack()) web.goBack(); else super.onBackPressed();
  }
}
