package com.guille.miiptv;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Mini servidor en la red local: el móvil abre la página y envía la lista a la tele. */
public class Remote {
  public interface Sink { void onList(String text); }
  public final String pin = String.format(Locale.US, "%04d", new Random().nextInt(10000));
  public int port = 0;
  private final Sink sink;

  public Remote(Sink s) { sink = s; }

  public void start() {
    new Thread(() -> {
      for (int p = 8080; p < 8090; p++) {
        try (ServerSocket ss = new ServerSocket(p)) {
          port = p;
          while (true) { Socket c = ss.accept(); new Thread(() -> handle(c)).start(); }
        } catch (IOException ignored) {}
      }
    }).start();
  }

  public static String ip() {
    try {
      for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
        for (InetAddress a : Collections.list(n.getInetAddresses()))
          if (!a.isLoopbackAddress() && a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
    } catch (Exception ignored) {}
    return null;
  }

  private void handle(Socket c) {
    try (c) {
      c.setSoTimeout(15000);
      InputStream in = new BufferedInputStream(c.getInputStream());
      String line = readLine(in); if (line == null) return;
      String[] req = line.split(" ");
      int len = 0; String h;
      while ((h = readLine(in)) != null && !h.isEmpty())
        if (h.toLowerCase().startsWith("content-length:")) len = Integer.parseInt(h.substring(15).trim());
      if (len > 20_000_000) return;
      String msg = null;
      if ("POST".equals(req[0])) {
        byte[] b = new byte[len]; int r = 0; while (r < len) { int k = in.read(b, r, len - r); if (k < 0) break; r += k; }
        Map<String, String> f = form(new String(b, 0, r, StandardCharsets.UTF_8));
        String data = f.getOrDefault("data", "").trim();
        if (!pin.equals(f.get("pin"))) msg = "PIN incorrecto. Míralo en la tele.";
        else if (data.isEmpty()) msg = "Pega una URL o una lista.";
        else { sink.onList(data); msg = "✅ Enviado a la tele."; }
      }
      String q = req.length > 1 && req[1].contains("pin=") ? req[1].replaceAll(".*pin=(\\d{4}).*", "$1") : "";
      String html = "<!DOCTYPE html><html lang=es><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
        + "<title>Enviar a Mi IPTV</title><style>body{margin:0;background:#0e0f12;color:#eef0f3;font:16px system-ui;padding:20px;max-width:520px;margin:auto}"
        + "textarea,input,button{width:100%;font:inherit;font-size:16px;padding:12px;border-radius:10px;border:1px solid #262a31;background:#17191e;color:inherit;margin:6px 0}"
        + "textarea{height:140px}button{background:#ff5a36;border:0;font-weight:600;min-height:48px}p{color:#8b919c}b.m{display:block;margin:12px 0;color:#ffc53d}</style>"
        + "<h2>Enviar lista a Mi IPTV</h2>" + (msg != null ? "<b class=m>" + msg + "</b>" : "")
        + "<form method=post action=/><label>URL de la lista (o pega la lista entera)</label><textarea name=data placeholder='http://...'></textarea>"
        + "<label>PIN que sale en la tele</label><input name=pin inputmode=numeric maxlength=4 value='" + q + "'>"
        + "<button>Enviar a la tele</button></form><p>El móvil y la tele tienen que estar en la misma wifi.</p></html>";
      byte[] out = html.getBytes(StandardCharsets.UTF_8);
      OutputStream o = c.getOutputStream();
      o.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + out.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
      o.write(out); o.flush();
    } catch (Exception ignored) {}
  }

  private static String readLine(InputStream in) throws IOException {
    ByteArrayOutputStream b = new ByteArrayOutputStream(); int ch;
    while ((ch = in.read()) != -1) { if (ch == '\n') break; if (ch != '\r') b.write(ch); if (b.size() > 8192) break; }
    return ch == -1 && b.size() == 0 ? null : b.toString("UTF-8");
  }

  private static Map<String, String> form(String s) {
    Map<String, String> m = new HashMap<>();
    for (String kv : s.split("&")) {
      int i = kv.indexOf('='); if (i < 0) continue;
      try { m.put(URLDecoder.decode(kv.substring(0, i), "UTF-8"), URLDecoder.decode(kv.substring(i + 1), "UTF-8")); } catch (Exception ignored) {}
    }
    return m;
  }
}
