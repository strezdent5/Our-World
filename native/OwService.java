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
    tembusOtomatis(c, nm);
  }

  // Tembus Jangan Ganggu diatur lewat kode (channel.setBypassDnd), bukan lewat toggle manual
  // di halaman pengaturan notifikasi: sebagian ROM (MIUI) tidak menampilkan toggle itu sama sekali
  // di halaman channel, jadi user tidak pernah bisa menyalakannya walau halamannya sudah benar.
  // Cukup izin "Akses Jangan Ganggu" aktif, sisanya otomatis di sini, tidak perlu Settings lagi.
  static void tembusOtomatis(Context c, NotificationManager nm) {
    try {
      if (Build.VERSION.SDK_INT >= 23 && nm.isNotificationPolicyAccessGranted()) {
        NotificationChannel ch = nm.getNotificationChannel("ow_chat");
        if (ch != null && !ch.canBypassDnd()) {
          ch.setBypassDnd(true);
          nm.createNotificationChannel(ch); // NotificationManager tidak punya updateNotificationChannel
        }
      }
    } catch (Exception e) { }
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

  static final String DB = "https://cufanda-default-rtdb.asia-southeast1.firebasedatabase.app";

  // Baca satu dokumen terenkripsi dari Realtime Database (null kalau belum ada).
  static String rtdbGet(String id) throws Exception {
    String body = http(DB + "/r/" + id + ".json");
    if (body == null) return null;
    body = body.trim();
    if (body.length() == 0 || body.equals("null")) return null;
    Object o = new org.json.JSONTokener(body).nextValue();
    return o instanceof String ? (String) o : null;
  }

  // Tulis satu dokumen terenkripsi ke Realtime Database.
  // owVIDEOBUG (2026-12-29): timeout dulu tetap 8 detik berapapun ukuran isinya - cukup untuk foto (dikecilkan ke
  // <=900px) dan suara (AAC 32kbps), tapi video 480p (bisa beberapa MB, + ~37% lagi dari base64+enkripsi) sering
  // tidak selesai diunggah dalam 8 detik di koneksi seluler yang lambat, jadi selalu timeout dan gagal terus
  // (bukan sesaat, jadi percobaan ulang otomatis pun ikut gagal). Sekarang timeout menyesuaikan ukuran isi:
  // minimal 8 detik, ditambah 1 detik per 20KB (asumsi upload paling lambat 20KB/detik), dibatasi maksimal 3 menit.
  static boolean rtdbPut(String id, String d) {
    HttpURLConnection c = null;
    try {
      byte[] b = JSONObject.quote(d).getBytes("UTF-8");
      int tmo = (int) Math.min(180000L, 8000L + b.length / 20L);
      c = (HttpURLConnection) new URL(DB + "/r/" + id + ".json").openConnection();
      c.setConnectTimeout(8000);
      c.setReadTimeout(tmo);
      c.setDoOutput(true);
      c.setRequestMethod("PUT");
      c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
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

  static String encLive(SecretKeySpec k, JSONObject live) throws Exception {
    byte[] iv = new byte[12];
    new SecureRandom().nextBytes(iv);
    Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, iv));
    return Base64.encodeToString(iv, Base64.NO_WRAP) + "." + Base64.encodeToString(ci.doFinal(live.toString().getBytes("UTF-8")), Base64.NO_WRAP);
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

    // owIZINLATAR: pulihkan status izin manual (mulai otomatis / pop-up di latar / tidak pernah tidur)
    // dari Firebase di latar belakang, supaya siap dipakai begitu aplikasi dibuka lagi - termasuk saat
    // HP sedang terkunci, karena dipanggil dari OwFcmService tiap proses dibangunkan oleh push FCM
    // (jalur yang sama dengan panggilan masuk, yang memang sudah bisa tampil walau HP terkunci).
    // Tidak menggantikan "Sudah saya aktifkan" di halaman web, cuma mempercepat pemulihan catatan lama.
    static void syncIzinManual(Context c) {
      try {
        SharedPreferences p = c.getSharedPreferences("ow", 0);
        String mk = p.getString("mk", null);
        if (mk == null) return;
        int who = p.getInt("who", 1);
        String room = room(mk);
        String d = rtdbGet("izinman_" + room + "_" + who);
        if (d == null) return;
        String[] ab = d.split("\\.");
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(b64(mk), "AES"), new GCMParameterSpec(128, b64(ab[0])));
        JSONObject isi = new JSONObject(new String(ci.doFinal(b64(ab[1])), "UTF-8"));
        p.edit().putString("izinManCloud", isi.toString()).apply();
      } catch (Exception e) { }
    }

    static void pollOnce(Context c) throws Exception {
    SharedPreferences p = c.getSharedPreferences("ow", 0);
    String mk = p.getString("mk", null);
    if (mk == null) return;
    int who = p.getInt("who", 1);
    String pid = p.getString("pid", ""), key = p.getString("key", ""), name = p.getString("name", "Pasangan");
    String room = room(mk);
    String d = rtdbGet("c_" + room + "_" + (3 - who));
    if (d == null) return;
    String ut = Integer.toString(d.hashCode());
    if (ut.equals(p.getString("ut", ""))) return;
    p.edit().putString("ut", ut).apply();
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
    if (mk == null) return;
    String[] ab = d.split("\\.");
    Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(b64(mk), "AES"), new GCMParameterSpec(128, b64(ab[0])));
    JSONObject isi = new JSONObject(new String(ci.doFinal(b64(ab[1])), "UTF-8"));
    if ("hp".equals(isi.optString("bb"))) { // cari HP
      OwHp.perintah(c, isi);
      return;
    }
    if (fg && !"sos".equals(isi.optString("bb")) && !"aman".equals(isi.optString("bb"))) return; // SOS tetap berbunyi walau aplikasi terbuka
    if ("sos".equals(isi.optString("bb"))) { // darurat: berbunyi berapa pun telatnya
      OwSosData.masuk(c, isi.optLong("t", 0), isi.optDouble("la", 0), isi.optDouble("ln", 0));
      return;
    }
    if ("aman".equals(isi.optString("bb"))) { OwSosData.aman(c, isi.optLong("id", 0)); return; }
    if ("batre".equals(isi.optString("bb"))) { // owHP2: peringatan baterai pasangan menipis
      if (Math.abs(System.currentTimeMillis() - isi.optLong("t", 0)) < 1800000)
        notifyBatre(c, p.getString("name", "Pasangan"), isi.optInt("bt", -1));
      return;
    }
    if ("online".equals(isi.optString("bb"))) { // HP pasangan yang dicari tersambung lagi
      notifyOnline(c, p.getString("name", "Pasangan"));
      return;
    }
    if ("notif".equals(isi.optString("bb"))) { // owCUFNOTIF: notifikasi HP pasangan diteruskan ke sini
      notifForward(c, p, isi);
      return;
    }
    if (isi.has("bb")) { // brum brum: "mulai" atau "sampai"
      String bb = isi.optString("bb"), tx = isi.optString("tx");
      long umur = Math.abs(System.currentTimeMillis() - isi.optLong("t", 0));
      // kiriman yang diulang bisa datang terlambat: tetap ditampilkan, dengan jamnya
      long batas = "sampai".equals(bb) ? 21600000L : "mulai".equals(bb) ? 600000L : 1800000L;
      if (umur >= 600000 && umur < batas) tx = (tx.length() > 0 ? tx + " · " : "") + "dikirim pukul "
          + new java.text.SimpleDateFormat("HH.mm", java.util.Locale.US).format(new java.util.Date(isi.optLong("t", 0)));
      if (umur < batas)
        notifyBrum(c, p.getString("name", "Pasangan"), bb, tx);
      return;
    }
    if (isi.has("m")) { // musik: "ajak" = diajak dengerin bareng, "gabung" = pasangan sudah Join
      if (Math.abs(System.currentTimeMillis() - isi.optLong("t", 0)) < 600000)
        notifyMusik(c, p.getString("name", "Pasangan"), isi.optString("m"));
      return;
    }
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

  // Catat "pesan sudah sampai" di dokumen status milik HP ini (dibaca HP pengirim secara realtime).
  private static void ackDelivered(SharedPreferences p, String mk, long t) throws Exception {
    if (t <= 0) return;
    String id = "live_" + room(mk) + "_" + p.getInt("who", 1);
    String dd = rtdbGet(id);
    if (dd == null) return;
    String[] ab = dd.split("\\.");
    SecretKeySpec k = new SecretKeySpec(b64(mk), "AES");
    Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, b64(ab[0])));
    JSONObject live = new JSONObject(new String(ci.doFinal(b64(ab[1])), "UTF-8"));
    if (live.optLong("cd", 0) >= t) return;
    live.put("cd", t);
    live.put("on", false);
    rtdbPut(id, encLive(k, live));
  }

  private static void ackRing(SharedPreferences p, String mk, String callId) throws Exception {
    String id = "live_" + room(mk) + "_" + p.getInt("who", 1);
    String dd = rtdbGet(id);
    if (dd == null) return;
    String[] ab = dd.split("\\.");
    SecretKeySpec k = new SecretKeySpec(b64(mk), "AES");
    Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, b64(ab[0])));
    JSONObject live = new JSONObject(new String(ci.doFinal(b64(ab[1])), "UTF-8"));
    live.put("call", new JSONObject().put("id", callId).put("s", "seen").put("t", System.currentTimeMillis()));
    live.put("on", false);
    rtdbPut(id, encLive(k, live));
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

  private static PendingIntent bukaApp(Context c, String extra, int kode) {
    Intent in = new Intent(c, MainActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(extra, true);
    return PendingIntent.getActivity(c, kode, in, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  static void notifyBrum(Context c, String nama, String jenis, String teks) {
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26)
      nm.createNotificationChannel(new NotificationChannel("ow_brum_kabar", "Kabar brum brum", NotificationManager.IMPORTANCE_HIGH));
    boolean sampai = "sampai".equals(jenis);
    nm.notify(16, new NotificationCompat.Builder(c, "ow_brum_kabar").setSmallIcon(android.R.drawable.ic_menu_mylocation)
        .setContentTitle("sos".equals(jenis) ? "🆘 " + nama + " menekan SOS" : "depan".equals(jenis) ? "👋 " + nama + " sudah di depan" : "status".equals(jenis) ? "🛵 Kabar dari " + nama : sampai ? "🏠 " + nama + " sudah sampai" : "🛵 " + nama + " mulai brum brum")
        .setContentText("sos".equals(jenis) ? "Buka sekarang dan hubungi dia" : sampai ? "Sampai dengan selamat 💙" + (teks.isEmpty() ? "" : " · " + teks) : "status".equals(jenis) && !teks.isEmpty() ? teks : "Ketuk untuk lihat di peta")
        .setAutoCancel(true).setContentIntent(bukaApp(c, "ow_brum", 53))
        .setPriority(NotificationCompat.PRIORITY_HIGH).setDefaults(NotificationCompat.DEFAULT_ALL).build());
  }

  static void notifySosAman(Context c, String nama, long t) {
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26)
      nm.createNotificationChannel(new NotificationChannel("ow_brum_kabar", "Kabar brum brum", NotificationManager.IMPORTANCE_HIGH));
    String jam = new java.text.SimpleDateFormat("HH.mm", java.util.Locale.US).format(new java.util.Date(t));
    nm.notify(18, new NotificationCompat.Builder(c, "ow_brum_kabar").setSmallIcon(android.R.drawable.stat_sys_warning)
        .setContentTitle(nama + " sudah aman")
        .setContentText("Tadi menekan SOS pukul " + jam)
        .setAutoCancel(true).setContentIntent(bukaApp(c, "ow_brum", 54))
        .setPriority(NotificationCompat.PRIORITY_HIGH).setDefaults(NotificationCompat.DEFAULT_ALL).build());
  }

  // Cadangan kalau Android menolak layanan sirene: notifikasi berbunyi terus di jalur alarm.
  static void notifySosKeras(Context c, String nama) {
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    android.net.Uri snd = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM);
    android.media.AudioAttributes aa = new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build();
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel ch = new NotificationChannel("ow_sos_cadangan", "SOS darurat (cadangan)", NotificationManager.IMPORTANCE_HIGH);
      ch.setSound(snd, aa);
      ch.enableVibration(true);
      nm.createNotificationChannel(ch);
    }
    NotificationCompat.Builder b = new NotificationCompat.Builder(c, "ow_sos_cadangan").setSmallIcon(android.R.drawable.stat_sys_warning)
        .setContentTitle("SOS: " + nama + " butuh bantuan").setContentText("Buka sekarang dan hubungi dia")
        .setAutoCancel(true).setContentIntent(bukaApp(c, "ow_brum", 55)).setPriority(NotificationCompat.PRIORITY_MAX);
    if (Build.VERSION.SDK_INT < 26) b.setSound(snd, android.media.AudioManager.STREAM_ALARM);
    Notification n = b.build();
    n.flags |= Notification.FLAG_INSISTENT;
    nm.notify(19, n);
  }

  // owHP2: baterai pasangan menipis; lokasi terakhirnya sudah tersimpan (lihat OwHp.simpanBaterai)
  static void notifyBatre(Context c, String nama, int persen) {
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26)
      nm.createNotificationChannel(new NotificationChannel("ow_brum_kabar", "Kabar brum brum", NotificationManager.IMPORTANCE_HIGH));
    nm.notify(20, new NotificationCompat.Builder(c, "ow_brum_kabar").setSmallIcon(android.R.drawable.ic_lock_idle_low_battery)
        .setContentTitle("🔋 Baterai " + nama + (persen >= 0 ? " tinggal " + persen + "%" : " menipis"))
        .setContentText("Lokasi terakhirnya sudah disimpan, buka Set kalau perlu")
        .setAutoCancel(true).setContentIntent(bukaApp(c, "ow_brum", 56))
        .setPriority(NotificationCompat.PRIORITY_HIGH).setDefaults(NotificationCompat.DEFAULT_ALL).build());
  }

  static void notifyOnline(Context c, String nama) {
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26)
      nm.createNotificationChannel(new NotificationChannel("ow_brum_kabar", "Kabar brum brum", NotificationManager.IMPORTANCE_HIGH));
    nm.notify(21, new NotificationCompat.Builder(c, "ow_brum_kabar").setSmallIcon(android.R.drawable.ic_menu_mylocation)
        .setContentTitle("📶 HP " + nama + " online lagi").setContentText("Buka Set untuk mencoba lagi")
        .setAutoCancel(true).setContentIntent(bukaApp(c, "ow_brum", 57))
        .setPriority(NotificationCompat.PRIORITY_HIGH).setDefaults(NotificationCompat.DEFAULT_ALL).build());
  }

  // owCUFNOTIF: simpan notifikasi yang diteruskan pasangan ke "Logbook notifikasi" Cufanda (maks 150, terbaru di depan),
  // dan tampilkan juga sebagai notifikasi biasa di HP ini.
  private static void notifForward(Context c, SharedPreferences p, JSONObject isi) {
    try {
      String app = isi.optString("app", "Aplikasi"), judul = isi.optString("judul", ""), teks = isi.optString("isi", "");
      long t = isi.optLong("t", System.currentTimeMillis());
      JSONArray log;
      try { log = new JSONArray(p.getString("notifLog", "[]")); } catch (Exception e) { log = new JSONArray(); }
      JSONArray baru = new JSONArray();
      baru.put(new JSONObject().put("app", app).put("judul", judul).put("isi", teks).put("t", t));
      for (int i = 0; i < log.length() && baru.length() < 150; i++) baru.put(log.get(i));
      p.edit().putString("notifLog", baru.toString()).apply();
      notifyNotif(c, p.getString("name", "Pasangan"), app, judul, teks);
    } catch (Exception e) { }
  }

  static void notifyNotif(Context c, String nama, String app, String judul, String teks) {
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26)
      nm.createNotificationChannel(new NotificationChannel("ow_notif", "Notifikasi pasangan", NotificationManager.IMPORTANCE_HIGH));
    String isi = judul.length() > 0 ? judul + (teks.length() > 0 ? ": " + teks : "") : teks;
    nm.notify(29, new NotificationCompat.Builder(c, "ow_notif").setSmallIcon(android.R.drawable.ic_popup_reminder)
        .setContentTitle(nama + " · " + app).setContentText(isi).setStyle(new NotificationCompat.BigTextStyle().bigText(isi))
        .setAutoCancel(true).setContentIntent(bukaApp(c, "ow_notif", 58))
        .setPriority(NotificationCompat.PRIORITY_HIGH).setDefaults(NotificationCompat.DEFAULT_ALL).build());
  }

  static void notifyMusik(Context c, String nama, String jenis) {
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26)
      nm.createNotificationChannel(new NotificationChannel("ow_ajak", "Ajakan dengerin bareng", NotificationManager.IMPORTANCE_HIGH));
    boolean ajak = "ajak".equals(jenis);
    String judul = ajak ? "🎧 " + nama + " lagi dengerin musik" : "💙 " + nama + " Join";
    String isi = ajak ? "Mau dengerin bareng?" : "Sekarang dengerin bareng kamu";
    NotificationCompat.Builder b = new NotificationCompat.Builder(c, "ow_ajak").setSmallIcon(android.R.drawable.ic_media_play)
        .setContentTitle(judul).setContentText(isi).setAutoCancel(true).setContentIntent(bukaApp(c, "ow_musik", 41))
        .setPriority(NotificationCompat.PRIORITY_HIGH).setDefaults(NotificationCompat.DEFAULT_ALL);
    if (ajak) {
      PendingIntent nanti = PendingIntent.getBroadcast(c, 43, new Intent(c, OwAjak.class),
          PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      b.addAction(android.R.drawable.ic_media_play, "Join", bukaApp(c, "ow_join", 42))
          .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Nanti", nanti)
          .setTimeoutAfter(600000);
    }
    nm.notify(ajak ? 14 : 15, b.build());
  }

  // ---------- Push notifikasi (FCM): simpan & kirim token perangkat ke Realtime Database ----------

  /** Dipanggil dari OwFcmService saat token baru didapat (biasanya sekali, langsung setelah instal). */
  static void onToken(Context c, String token) {
    c.getSharedPreferences("ow", 0).edit().putString("fcmTok", token).apply();
    trySendToken(c);
  }

  /** Coba kirim token yang sudah tersimpan ke database (kalau mk/who sudah ada & token belum pernah terkirim). */
  static void trySendToken(Context ctx) {
    final Context c = ctx.getApplicationContext();
    new Thread(() -> {
      try {
        SharedPreferences p = c.getSharedPreferences("ow", 0);
        String mk = p.getString("mk", null), tok = p.getString("fcmTok", null);
        if (mk == null || tok == null) return;
        if (tok.equals(p.getString("tokSentDb", ""))) return;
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

        if (rtdbPut("fcm_" + room + "_" + who, d)) {
          p.edit().putString("tokSentDb", tok).apply();
        }
      } catch (Exception e) { }
    }).start();
  }
}
