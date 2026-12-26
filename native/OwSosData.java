package com.kita.ourworld;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/** Catatan SOS: bunyi sekali per SOS, batal kalau pengirim sudah aman, dan tanda "sudah dilihat". */
class OwSosData {
  private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("ow", 0); }

  static String kapan(long t) {
    long m = Math.max(0, (System.currentTimeMillis() - t) / 60000);
    String jam = new java.text.SimpleDateFormat("HH.mm", java.util.Locale.US).format(new java.util.Date(t));
    String lalu = m < 1 ? "baru saja" : m < 60 ? m + " menit lalu" : m / 60 + " jam lalu";
    return lalu + " (pukul " + jam + ")";
  }

  // Dokumen terenkripsi: sos_ / sosack_ milik akun "who"; null kalau belum ada.
  private static JSONObject baca(SharedPreferences p, String awalan, int who) throws Exception {
    String mk = p.getString("mk", null);
    if (mk == null) return null;
    String d = OwService.rtdbGet(awalan + OwService.room(mk) + "_" + who);
    if (d == null) return null;
    String[] ab = d.split("\\.");
    Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"),
        new GCMParameterSpec(128, Base64.decode(ab[0], Base64.DEFAULT)));
    return new JSONObject(new String(ci.doFinal(Base64.decode(ab[1], Base64.DEFAULT)), "UTF-8"));
  }

  // true hanya sekali untuk tiap SOS (push dan pemeriksa berkala bisa datang bersamaan).
  private static synchronized boolean klaim(SharedPreferences p, long t) {
    if (t <= 0 || t == p.getLong("sosT", 0) || t == p.getLong("sosLihat", 0)) return false;
    p.edit().putLong("sosT", t).apply();
    return true;
  }

  /** SOS datang lewat push. Dipanggil di luar thread utama. */
  static void masuk(Context c, long t, double la, double ln) {
    SharedPreferences p = prefs(c);
    boolean aman = t == p.getLong("sosAman", 0);
    try { // sudah dibatalkan? Kalau tidak bisa dicek, anggap belum: lebih aman berbunyi
      JSONObject d = baca(p, "sos_", 3 - p.getInt("who", 1));
      if (d != null && d.optLong("t", 0) == t && d.optLong("aman", 0) > 0) aman = true;
    } catch (Exception e) { }
    if (!klaim(p, t)) return;
    String nama = p.getString("name", "Pasangan");
    if (aman) OwService.notifySosAman(c, nama, t);
    else OwSos.mulai(c, nama, t, la, ln);
  }

  static void aman(Context c, long t) {
    if (t <= 0) return;
    SharedPreferences p = prefs(c);
    p.edit().putLong("sosAman", t).apply();
    if (t == p.getLong("sosT", 0)) {
      OwSos.berhenti(c);
      OwSosActivity.tutup(t);
      ((android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(19);
    }
    OwService.notifySosAman(c, p.getString("name", "Pasangan"), t);
  }

  static void tandai(Context c, long t) {
    if (t <= 0) return;
    prefs(c).edit().putLong("sosLihat", t).apply();
    ((android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(19);
  }

  /** Tombol di layar SOS: tandai dan beri tahu pengirim. */
  static void lihat(Context c, final long t) {
    tandai(c, t);
    final Context app = c.getApplicationContext();
    new Thread(() -> kirimAck(app)).start();
  }

  private static void kirimAck(Context c) {
    try {
      SharedPreferences p = prefs(c);
      String mk = p.getString("mk", null);
      long t = p.getLong("sosLihat", 0);
      if (mk == null || t <= 0 || t == p.getLong("sosAck", 0)) return;
      JSONObject o = new JSONObject().put("id", t).put("lihat", System.currentTimeMillis());
      String d = OwService.encLive(new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"), o);
      if (OwService.rtdbPut("sosack_" + OwService.room(mk) + "_" + p.getInt("who", 1), d))
        p.edit().putLong("sosAck", t).apply();
    } catch (Exception e) { }
  }

  /** Jaring pengaman kalau push tidak pernah sampai. */
  static void periksa(Context c) {
    try {
      kirimAck(c);
      SharedPreferences p = prefs(c);
      int who = p.getInt("who", 1);
      JSONObject d = baca(p, "sos_", 3 - who);
      if (d == null || d.optLong("aman", 0) > 0) return;
      long t = d.optLong("t", 0);
      JSONObject a = baca(p, "sosack_", who);
      if (a != null && a.optLong("id", 0) == t) return;
      if (klaim(p, t)) OwSos.mulai(c, p.getString("name", "Pasangan"), t, d.optDouble("la", 0), d.optDouble("ln", 0));
    } catch (Exception e) { }
  }
}
