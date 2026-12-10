package com.kita.ourworld;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Base64;
import androidx.core.app.NotificationCompat;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONObject;

public class OwService extends Service {
  static volatile boolean fg = false;
  private volatile boolean run = false;
  private PowerManager.WakeLock wl;

  @Override public IBinder onBind(Intent i) { return null; }

  @Override public int onStartCommand(Intent i, int f, int id) {
    ensureChannels(this);
    Notification n = new NotificationCompat.Builder(this, "ow_live").setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle("Our World").setContentText("Menunggu pesan baru").setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_MIN).build();
    if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
    else startForeground(1, n);
    if (!run) {
      run = true;
      try {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ow:poll");
        wl.acquire();
      } catch (Exception e) { }
      new Thread(this::loop).start();
    }
    return START_STICKY;
  }

  @Override public void onDestroy() {
    run = false;
    try { if (wl != null && wl.isHeld()) wl.release(); } catch (Exception e) { }
    super.onDestroy();
  }

  private void loop() {
    while (run) {
      try { pollOnce(this); } catch (Exception e) { }
      try { Thread.sleep(fg ? 12000 : 6000); } catch (Exception e) { }
    }
  }

  static void ensureChannels(Context c) {
    if (Build.VERSION.SDK_INT < 26) return;
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    nm.createNotificationChannel(new NotificationChannel("ow_live", "Layanan Our World", NotificationManager.IMPORTANCE_MIN));
    nm.createNotificationChannel(new NotificationChannel("ow_chat", "Pesan chat", NotificationManager.IMPORTANCE_HIGH));
  }

  private static byte[] b64(String s) { return Base64.decode(s, Base64.DEFAULT); }

  private static String http(String u) throws Exception {
    HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
    c.setConnectTimeout(8000);
    c.setReadTimeout(8000);
    c.setUseCaches(false);
    c.setRequestProperty("Cache-Control", "no-cache");
    try {
      if (c.getResponseCode() != 200) return null;
      StringBuilder sb = new StringBuilder();
      BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
      String ln;
      while ((ln = r.readLine()) != null) sb.append(ln);
      r.close();
      return sb.toString();
    } finally { c.disconnect(); }
  }

  // PATCH lewat POST + X-HTTP-Method-Override, karena HttpURLConnection bawaan Android tidak mengizinkan method PATCH langsung.
  private static boolean httpPatch(String u, String jsonBody) {
    HttpURLConnection c = null;
    try {
      c = (HttpURLConnection) new URL(u).openConnection();
      c.setConnectTimeout(8000);
      c.setReadTimeout(8000);
      c.setDoOutput(true);
      c.setRequestMethod("POST");
      c.setRequestProperty("X-HTTP-Method-Override", "PATCH");
      c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
      byte[] b = jsonBody.getBytes("UTF-8");
      c.setFixedLengthStreamingMode(b.length);
      OutputStream os = c.getOutputStream();
      os.write(b);
      os.close();
      int code = c.getResponseCode();
      return code >= 200 && code < 300;
    } catch (Exception e) {
      return false;
    } finally {
      if (c != null) c.disconnect();
    }
  }

  static String room(String mk) throws Exception {
    byte[] h = MessageDigest.getInstance("SHA-256").digest((mk + "room").getBytes("UTF-8"));
    StringBuilder hx = new StringBuilder();
    for (byte x : h) hx.append(String.format("%02x", x));
    return hx.substring(0, 32);
  }

  static void pollOnce(Context c) throws Exception { pollOnce(c, false); }

  // viaPush: true kalau dipanggil dari OwFcmService (sinyal push), false kalau dari loop polling biasa.
  // TANDA SEMENTARA UNTUK TES: dipakai cuma untuk tahu notifikasi ini datang dari push atau dari polling lama.
  // Minta dihapus/dimatikan kalau sudah yakin push-nya stabil.
  static void pollOnce(Context c, boolean viaPush) throws Exception {
    SharedPreferences p = c.getSharedPreferences("ow", 0);
    String mk = p.getString("mk", null);
    if (mk == null) return;
    int who = p.getInt("who", 1);
    String pid = p.getString("pid", ""), key = p.getString("key", ""), name = p.getString("name", "Pasangan");
    String room = room(mk);
    String url = "https://firestore.googleapis.com/v1/projects/" + pid + "/databases/(default)/documents/r/c_" + room + "_" + (3 - who) + "?key=" + key;
    String meta = http(url + "&mask.fieldPaths=zz");
    if (meta == null) return;
    String ut = new JSONObject(meta).optString("updateTime", "");
    if (ut.length() > 0 && ut.equals(p.getString("ut", ""))) return;
    String body = http(url);
    if (body == null) return;
    if (ut.length() > 0) p.edit().putString("ut", ut).apply();
    String d = new JSONObject(body).getJSONObject("fields").getJSONObject("d").getString("stringValue");
    String[] ab = d.split("\\.");
    Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(b64(mk), "AES"), new GCMParameterSpec(128, b64(ab[0])));
    JSONArray ms = new JSONObject(new String(ci.doFinal(b64(ab[1])), "UTF-8")).optJSONArray("msgs");
    if (ms == null) return;
    long last = p.getLong("last", -1), max = Math.max(0, last);
    int cnt = 0;
    String prev = "";
    for (int i = 0; i < ms.length(); i++) {
      JSONObject m = ms.getJSONObject(i);
      long t = m.optLong("t", 0);
      if (t > max) max = t;
      if (m.optInt("del", 0) != 0) continue;
      if (last >= 0 && t > last) { cnt++; prev = preview(m); }
    }
    if (last < 0 || fg) { p.edit().putLong("last", max).apply(); return; }
    if (cnt > 0) {
      p.edit().putLong("last", max).apply();
      notifyMsg(c, (viaPush ? "⚡ " : "") + name, cnt > 1 ? cnt + " pesan baru: " + prev : prev);
    }
  }

  private static String preview(JSONObject m) {
    String k = m.optString("k", "tx");
    switch (k) {
      case "im": return "📷 Foto";
      case "vd": return "🎬 Video";
      case "au": return "🎤 Pesan suara";
      case "fl": return "📎 " + m.optString("nm", "File");
      case "st": return "🧸 Stiker";
      default:
        String x = m.optString("x", "Pesan baru");
        return x.length() > 120 ? x.substring(0, 120) : x;
    }
  }

  static void notifyMsg(Context c, String title, String text) {
    ensureChannels(c);
    Intent li = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
    PendingIntent pi = PendingIntent.getActivity(c, 0, li, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    Notification nn = new NotificationCompat.Builder(c, "ow_chat").setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle(title).setContentText(text).setStyle(new NotificationCompat.BigTextStyle().bigText(text))
        .setAutoCancel(true).setContentIntent(pi).setPriority(NotificationCompat.PRIORITY_HIGH)
        .setDefaults(NotificationCompat.DEFAULT_ALL).build();
    ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(2, nn);
  }

  // ---------- Push notifikasi (FCM): simpan & kirim token perangkat ke Firestore ----------

  /** Dipanggil dari OwFcmService saat token baru didapat (biasanya sekali, langsung setelah instal). */
  static void onToken(Context c, String token) {
    c.getSharedPreferences("ow", 0).edit().putString("fcmTok", token).apply();
    trySendToken(c);
  }

  /** Coba kirim token yang sudah tersimpan ke Firestore (kalau mk/who sudah ada & token belum pernah terkirim). */
  static void trySendToken(Context ctx) {
    final Context c = ctx.getApplicationContext();
    new Thread(() -> {
      try {
        SharedPreferences p = c.getSharedPreferences("ow", 0);
        String mk = p.getString("mk", null), tok = p.getString("fcmTok", null);
        if (mk == null || tok == null) return;
        if (tok.equals(p.getString("tokSent", ""))) return;
        int who = p.getInt("who", 1);
        String pid = p.getString("pid", ""), key = p.getString("key", "");
        String room = room(mk);

        JSONObject payload = new JSONObject();
        payload.put("tok", tok);
        payload.put("ts", System.currentTimeMillis());
        byte[] pt = payload.toString().getBytes("UTF-8");

        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(b64(mk), "AES"), new GCMParameterSpec(128, iv));
        byte[] ct = ci.doFinal(pt);
        String d = Base64.encodeToString(iv, Base64.NO_WRAP) + "." + Base64.encodeToString(ct, Base64.NO_WRAP);

        JSONObject body = new JSONObject();
        JSONObject fields = new JSONObject();
        fields.put("d", new JSONObject().put("stringValue", d));
        body.put("fields", fields);

        String url = "https://firestore.googleapis.com/v1/projects/" + pid
            + "/databases/(default)/documents/r/fcm_" + room + "_" + who
            + "?key=" + key + "&updateMask.fieldPaths=d";
        if (httpPatch(url, body.toString())) {
          p.edit().putString("tokSent", tok).apply();
        }
      } catch (Exception e) { }
    }).start();
  }
}
