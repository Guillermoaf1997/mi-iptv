package com.guille.miiptv;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Mini servidor en la red local: el móvil abre la página y envía la lista a la tele. */
public class Remote {
  public interface Sink { void onList(String text); }
  public final String pin = String.format(Locale.US, "%04d", new Random().nextInt(10000));
  public volatile int port = 0;
  private final Sink sink;
  private volatile ServerSocket server;
  private volatile boolean stopped;
  // Freno para quien pruebe PINs al azar: tras 5 fallos seguidos, un minuto bloqueado
  private int fails = 0; private long lockedUntil = 0;
  private static final Pattern PIN_Q = Pattern.compile("[?&]pin=(\\d{4})(?:&|$)");

  public Remote(Sink s) { sink = s; }

  public void start() {
    Thread t = new Thread(() -> {
      // Se prueba siempre primero el 8080, así la dirección no cambia de un uso a otro
      ServerSocket ss = null;
      for (int p = 8080; p < 8090 && ss == null && !stopped; p++) {
        ServerSocket s = null;
        try { s = new ServerSocket(); s.setReuseAddress(true); s.bind(new InetSocketAddress(p)); ss = s; port = p; }
        catch (IOException e) { close(s); }
      }
      if (ss == null) return;
      server = ss;
      while (!stopped) {
        try { final Socket c = ss.accept(); new Thread(() -> handle(c), "remote-client").start(); }
        catch (IOException e) {
          if (stopped || ss.isClosed()) break;
          try { Thread.sleep(200); } catch (InterruptedException ie) { break; }
        }
      }
      close(ss);
    }, "remote");
    t.setDaemon(true);
    t.start();
  }

  /** Cierra el servidor y libera el puerto. Se llama al cerrar la app. */
  public void stop() {
    stopped = true; port = 0;
    close(server);
  }

  private static void close(Closeable c) {
    if (c != null) try { c.close(); } catch (IOException ignored) {}
  }

  public static String ip() {
    try {
      for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
        for (InetAddress a : Collections.list(n.getInetAddresses()))
          if (!a.isLoopbackAddress() && a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
    } catch (Exception ignored) {}
    return null;
  }

  /** Devuelve null si el PIN es correcto o el mensaje de error que hay que mostrar. */
  private synchronized String checkPin(String p) {
    long now = System.currentTimeMillis();
    if (now < lockedUntil) return "Demasiados intentos. Espera un minuto y vuelve a probar.";
    if (pin.equals(p)) { fails = 0; return null; }
    if (++fails >= 5) { fails = 0; lockedUntil = now + 60_000; return "PIN incorrecto 5 veces. Espera un minuto."; }
    return "PIN incorrecto. Míralo en la tele.";
  }

  private void handle(Socket c) {
    try (c) {
      c.setSoTimeout(15000);
      InputStream in = new BufferedInputStream(c.getInputStream());
      String line = readLine(in); if (line == null) return;
      String[] req = line.split(" ");
      int len = 0; String h;
      while ((h = readLine(in)) != null && !h.isEmpty())
        if (h.toLowerCase(Locale.ROOT).startsWith("content-length:")) len = Integer.parseInt(h.substring(15).trim());
      if (len < 0 || len > 20_000_000) return;
      String msg = null;
      if ("POST".equals(req[0])) {
        byte[] b = new byte[len]; int r = 0; while (r < len) { int k = in.read(b, r, len - r); if (k < 0) break; r += k; }
        Map<String, String> f = form(new String(b, 0, r, StandardCharsets.UTF_8));
        String data = f.getOrDefault("data", "").trim();
        msg = checkPin(f.get("pin"));
        if (msg == null) {
          if (data.isEmpty()) msg = "Pega una URL o una lista.";
          else { sink.onList(data); msg = "✅ Enviado a la tele."; }
        }
      }
      // PIN del enlace del QR: solo se aceptan 4 cifras (antes se podía colar texto en la página)
      String q = "";
      if (req.length > 1) { Matcher m = PIN_Q.matcher(req[1]); if (m.find()) q = m.group(1); }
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
