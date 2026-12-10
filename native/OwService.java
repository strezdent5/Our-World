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
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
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
    NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26) {
      nm.createNotificationChannel(new NotificationChannel("ow_live", "Layanan Our World", NotificationManager.IMPORTANCE_MIN));
      nm.createNotificationChannel(new NotificationChannel("ow_chat", "Pesan chat", NotificationManager.IMPORTANCE_HIGH));
    }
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
      try { poll(); } catch (Exception e) { }
      try { Thread.sleep(fg ? 12000 : 6000); } catch (Exception e) { }
    }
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

  private void poll() throws Exception {
    SharedPreferences p = getSharedPreferences("ow", 0);
    String mk = p.getString("mk", null);
    if (mk == null) return;
    int who = p.getInt("who", 1);
    String pid = p.getString("pid", ""), key = p.getString("key", ""), name = p.getString("name", "Pasangan");
    byte[] h = MessageDigest.getInstance("SHA-256").digest((mk + "room").getBytes("UTF-8"));
    StringBuilder hx = new StringBuilder();
    for (byte x : h) hx.append(String.format("%02x", x));
    String room = hx.substring(0, 32);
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
      notifyMsg(name, cnt > 1 ? cnt + " pesan baru: " + prev : prev);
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

  private void notifyMsg(String title, String text) {
    Intent li = getPackageManager().getLaunchIntentForPackage(getPackageName());
    PendingIntent pi = PendingIntent.getActivity(this, 0, li, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    Notification nn = new NotificationCompat.Builder(this, "ow_chat").setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle(title).setContentText(text).setStyle(new NotificationCompat.BigTextStyle().bigText(text))
        .setAutoCancel(true).setContentIntent(pi).setPriority(NotificationCompat.PRIORITY_HIGH)
        .setDefaults(NotificationCompat.DEFAULT_ALL).build();
    ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(2, nn);
  }
}
