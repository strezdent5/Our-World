package com.kita.ourworld;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Base64;
import androidx.core.app.NotificationCompat;
import androidx.core.app.Person;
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

// Bukan layanan lagi: cuma berisi fungsi cek pesan & token yang dipakai saat push masuk.
public class OwService {
  static volatile boolean fg = false;
  static void ensureChannels(Context c) {
    if (Build.VERSION.SDK_INT < 26) return;
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    nm.deleteNotificationChannel("ow_live"); // sisa layanan lama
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

    static void pollOnce(Context c) throws Exception {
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
      notifyMsg(c, name, cnt > 1 ? cnt + " pesan baru: " + prev : prev);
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

  // Tampilkan isi chat yang dititipkan (terenkripsi) di push, tanpa membaca database sama sekali.
  static void showPush(Context c, String d) throws Exception {
    SharedPreferences p = c.getSharedPreferences("ow", 0);
    String mk = p.getString("mk", null);
    if (mk == null || fg) return;
    String[] ab = d.split("\\.");
    Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(b64(mk), "AES"), new GCMParameterSpec(128, b64(ab[0])));
    JSONObject isi = new JSONObject(new String(ci.doFinal(b64(ab[1])), "UTF-8"));
    if (isi.has("c")) { // panggilan: c = waktu mulai, 0 = dibatalkan
      long mulai = isi.optLong("c", 0);
      if (mulai > 0 && Math.abs(System.currentTimeMillis() - mulai) < 60000) {
        OwCall.incoming(c, p.getString("name", "Pasangan"), isi.optBoolean("v"));
        try { ackRing(p, mk, isi.optString("id")); } catch (Exception e) { } // penelepon melihat "berdering"
      } else { OwCall.cancel(c); OwCall.forget(c); }
      return;
    }
    JSONArray l = isi.getJSONArray("l");
    // Gabungkan dengan pesan yang notifikasinya masih tampil
    String lama = "";
    if (Build.VERSION.SDK_INT >= 23) {
      NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
      for (android.service.notification.StatusBarNotification sb : nm.getActiveNotifications())
        if (sb.getId() == 2) lama = p.getString("lines", "");
    }
    StringBuilder sbText = new StringBuilder(lama);
    for (int i = 0; i < l.length(); i++) sbText.append(sbText.length() > 0 ? "\n" : "").append(l.getString(i).replace('\n', ' '));
    String[] baris = sbText.toString().split("\n");
    StringBuilder text = new StringBuilder();
    for (int i = Math.max(0, baris.length - 6); i < baris.length; i++) text.append(text.length() > 0 ? "\n" : "").append(baris[i]);
    p.edit().putString("lines", text.toString()).apply();
    notifyMsg(c, p.getString("name", "Pasangan"), text.toString());
    try { ackDelivered(p, mk, isi.optLong("t", 0)); } catch (Exception e) { } // centang dua abu di HP pengirim
  }

  // Catat "pesan sudah sampai" di dokumen status milik HP ini (dibaca HP pengirim lewat pengecekan yang sudah ada).
  private static void ackDelivered(SharedPreferences p, String mk, long t) throws Exception {
    if (t <= 0) return;
    String url = "https://firestore.googleapis.com/v1/projects/" + p.getString("pid", "")
        + "/databases/(default)/documents/r/live_" + room(mk) + "_" + p.getInt("who", 1) + "?key=" + p.getString("key", "");
    String body = http(url);
    if (body == null) return;
    String[] ab = new JSONObject(body).getJSONObject("fields").getJSONObject("d").getString("stringValue").split("\\.");
    SecretKeySpec k = new SecretKeySpec(b64(mk), "AES");
    Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, b64(ab[0])));
    JSONObject live = new JSONObject(new String(ci.doFinal(b64(ab[1])), "UTF-8"));
    if (live.optLong("cd", 0) >= t) return;
    live.put("cd", t);
    live.put("on", false);
    byte[] iv = new byte[12];
    new SecureRandom().nextBytes(iv);
    ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, iv));
    String d = Base64.encodeToString(iv, Base64.NO_WRAP) + "."
        + Base64.encodeToString(ci.doFinal(live.toString().getBytes("UTF-8")), Base64.NO_WRAP);
    JSONObject out = new JSONObject().put("fields", new JSONObject().put("d", new JSONObject().put("stringValue", d)));
    httpPatch(url + "&updateMask.fieldPaths=d", out.toString());
  }

  private static void ackRing(SharedPreferences p, String mk, String id) throws Exception {
    String url = "https://firestore.googleapis.com/v1/projects/" + p.getString("pid", "")
        + "/databases/(default)/documents/r/live_" + room(mk) + "_" + p.getInt("who", 1) + "?key=" + p.getString("key", "");
    String body = http(url);
    if (body == null) return;
    String[] ab = new JSONObject(body).getJSONObject("fields").getJSONObject("d").getString("stringValue").split("\\.");
    SecretKeySpec k = new SecretKeySpec(b64(mk), "AES");
    Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, b64(ab[0])));
    JSONObject live = new JSONObject(new String(ci.doFinal(b64(ab[1])), "UTF-8"));
    live.put("call", new JSONObject().put("id", id).put("s", "seen").put("t", System.currentTimeMillis()));
    live.put("on", false);
    byte[] iv = new byte[12];
    new SecureRandom().nextBytes(iv);
    ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, iv));
    String d = Base64.encodeToString(iv, Base64.NO_WRAP) + "."
        + Base64.encodeToString(ci.doFinal(live.toString().getBytes("UTF-8")), Base64.NO_WRAP);
    JSONObject out = new JSONObject().put("fields", new JSONObject().put("d", new JSONObject().put("stringValue", d)));
    httpPatch(url + "&updateMask.fieldPaths=d", out.toString());
  }

  static void notifyMsg(Context c, String title, String text) {
    ensureChannels(c);
    Intent li = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
    PendingIntent pi = PendingIntent.getActivity(c, 0, li, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    // Gaya chat: tiap pesan satu baris, yang baru muncul di bawah
    Person dia = new Person.Builder().setName(title).build();
    NotificationCompat.MessagingStyle gaya = new NotificationCompat.MessagingStyle(new Person.Builder().setName("Kamu").build());
    String[] baris = text.split("\n");
    long kini = System.currentTimeMillis();
    for (int i = 0; i < baris.length; i++) gaya.addMessage(baris[i], kini - (baris.length - 1 - i), dia);
    Notification nn = new NotificationCompat.Builder(c, "ow_chat").setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle(title).setContentText(baris[baris.length - 1]).setStyle(gaya)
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
