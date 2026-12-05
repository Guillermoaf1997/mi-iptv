package com.guille.miiptv;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.net.Socket;
import java.security.KeyStore;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * Certificados https. Se valida siempre de la forma normal (con los certificados raíz del sistema y los
 * que trae la app). Solo si falla, y solo para los servidores que el usuario ha aprobado expresamente
 * ("Confiar en este servidor"), se acepta igualmente. Vale para las listas y para el reproductor.
 */
final class Tls {
  private static final Set<String> allowed = ConcurrentHashMap.newKeySet();
  private static SharedPreferences prefs;
  private static boolean installed;

  /** Error de certificado de un servidor concreto. */
  static final class CertError extends IOException {
    final String host;
    CertError(String host, Throwable cause) { super(cause); this.host = host; }
  }

  static synchronized void install(Context c) {
    if (installed) return;
    if (c != null) {
      prefs = c.getApplicationContext().getSharedPreferences("tls", Context.MODE_PRIVATE);
      allowed.addAll(prefs.getStringSet("hosts", Collections.<String>emptySet()));
    }
    try {
      TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      f.init((KeyStore) null);
      X509ExtendedTrustManager sys = null;
      for (TrustManager t : f.getTrustManagers())
        if (t instanceof X509ExtendedTrustManager) { sys = (X509ExtendedTrustManager) t; break; }
      if (sys == null) return;
      SSLContext ctx = SSLContext.getInstance("TLS");
      ctx.init(null, new TrustManager[]{ new Tm(sys) }, null);
      HttpsURLConnection.setDefaultSSLSocketFactory(ctx.getSocketFactory());
      final HostnameVerifier def = HttpsURLConnection.getDefaultHostnameVerifier();
      HttpsURLConnection.setDefaultHostnameVerifier((h, s) -> def.verify(h, s) || isAllowed(h));
      installed = true;
    } catch (Exception ignored) {}
  }

  static boolean isAllowed(String host) {
    return host != null && allowed.contains(host.toLowerCase(Locale.ROOT));
  }

  static void allow(String host) {
    if (host == null || host.trim().isEmpty()) return;
    allowed.add(host.trim().toLowerCase(Locale.ROOT));
    if (prefs != null) prefs.edit().putStringSet("hosts", new HashSet<>(allowed)).apply();
  }

  /** ¿El fallo se debe al certificado del servidor (no reconocido, caducado, autofirmado o de otro nombre)? */
  static boolean isCertError(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof CertError || t instanceof CertificateException || t instanceof CertPathValidatorException
          || t instanceof SSLPeerUnverifiedException) return true;
      String m = t.getMessage();
      if (m != null && m.contains("Hostname") && m.contains("not verified")) return true;
    }
    return false;
  }

  private static final class Tm extends X509ExtendedTrustManager {
    private final X509ExtendedTrustManager sys;
    Tm(X509ExtendedTrustManager s) { sys = s; }

    private static String host(Socket s) {
      try {
        if (s instanceof SSLSocket) {
          SSLSession hs = ((SSLSocket) s).getHandshakeSession();
          if (hs != null) return hs.getPeerHost();
        }
      } catch (Exception ignored) {}
      return null;
    }

    @Override public void checkServerTrusted(X509Certificate[] c, String a, Socket s) throws CertificateException {
      try { sys.checkServerTrusted(c, a, s); } catch (CertificateException e) { if (!isAllowed(host(s))) throw e; }
    }
    @Override public void checkServerTrusted(X509Certificate[] c, String a, SSLEngine e) throws CertificateException {
      try { sys.checkServerTrusted(c, a, e); } catch (CertificateException x) { if (e == null || !isAllowed(e.getPeerHost())) throw x; }
    }
    @Override public void checkServerTrusted(X509Certificate[] c, String a) throws CertificateException { sys.checkServerTrusted(c, a); }
    @Override public void checkClientTrusted(X509Certificate[] c, String a, Socket s) throws CertificateException { sys.checkClientTrusted(c, a, s); }
    @Override public void checkClientTrusted(X509Certificate[] c, String a, SSLEngine e) throws CertificateException { sys.checkClientTrusted(c, a, e); }
    @Override public void checkClientTrusted(X509Certificate[] c, String a) throws CertificateException { sys.checkClientTrusted(c, a); }
    @Override public X509Certificate[] getAcceptedIssuers() { return sys.getAcceptedIssuers(); }
  }
}
