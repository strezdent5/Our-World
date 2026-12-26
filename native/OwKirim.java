package com.kita.ourworld;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/** Antrean kiriman (SOS, sudah sampai, kabar) yang tetap dikirim walau aplikasi sudah ditutup.
 *  Alamat dan kunci kirim diberikan halaman saat berjalan, tidak ditulis di sini. */
public class OwKirim extends JobService {
  private static final Object DATA = new Object(), KIRIM = new Object();

  private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("owKirim", 0); }

  static void tambah(Context c, String kunci, String isi) {
    final Context app = c.getApplicationContext();
    synchronized (DATA) { prefs(app).edit().putString(kunci, isi).apply(); }
    jadwalkan(app); // halaman mencoba dulu; Android mengambil alih kalau belum terkirim
  }

  static void hapus(Context c, String kunci, String id) {
    synchronized (DATA) {
      try {
        String s = prefs(c).getString(kunci, null);
        if (s != null && id.equals(new JSONObject(s).optString("id"))) prefs(c).edit().remove(kunci).apply();
      } catch (Exception e) { }
    }
  }

  static void batalkan(Context c, String kunci, String jenis) {
    synchronized (DATA) {
      try {
        String s = prefs(c).getString(kunci, null);
        if (s != null && jenis.equals(new JSONObject(s).optString("jenis"))) prefs(c).edit().remove(kunci).apply();
      } catch (Exception e) { }
    }
  }

  static boolean ada(Context c, String kunci, String id) {
    try {
      String s = prefs(c).getString(kunci, null);
      return s != null && id.equals(new JSONObject(s).optString("id"));
    } catch (Exception e) { return false; }
  }

  static void jadwalkan(Context c) {
    try {
      ((JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE)).schedule(
          new JobInfo.Builder(73, new ComponentName(c, OwKirim.class))
              .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
              .setMinimumLatency(20000)
              .setBackoffCriteria(30000, JobInfo.BACKOFF_POLICY_LINEAR)
              .setPersisted(true)
              .build());
    } catch (Exception e) { }
  }

  /** true = antrean sudah kosong. Harus dipanggil di luar thread utama. */
  static boolean kirimSemua(Context c) {
    synchronized (KIRIM) {
      boolean beres = true;
      for (String kunci : new java.util.ArrayList<>(prefs(c).getAll().keySet())) {
        String s = prefs(c).getString(kunci, null);
        if (s == null) continue;
        try {
          JSONObject o = new JSONObject(s);
          if (System.currentTimeMillis() > o.optLong("sampai")) { hapus(c, kunci, o.optString("id")); continue; }
          boolean simpan = simpanDok(c, o), dorong = dorong(o);
          if (simpan && dorong) hapus(c, kunci, o.optString("id"));
          else beres = false;
        } catch (Exception e) { beres = false; }
      }
      return beres;
    }
  }

  // Dokumen sos_ milik akun ini (kosong untuk kiriman yang hanya notifikasi).
  private static boolean simpanDok(Context c, JSONObject o) throws Exception {
    JSONObject isi = o.optJSONObject("isi");
    if (isi == null) return true;
    android.location.Location l = OwLoc.posisi();
    if (l != null && !isi.has("la") && isi.optLong("aman") == 0) isi.put("la", l.getLatitude()).put("ln", l.getLongitude());
    SharedPreferences p = c.getSharedPreferences("ow", 0);
    String mk = p.getString("mk", null);
    if (mk == null) return false;
    String d = OwService.encLive(new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"), isi);
    return OwService.rtdbPut(o.optString("doc") + OwService.room(mk) + "_" + p.getInt("who", 1), d);
  }

  private static boolean dorong(JSONObject o) {
    String url = o.optString("url");
    if (url.length() == 0) return true;
    HttpURLConnection h = null;
    try {
      h = (HttpURLConnection) new URL(url).openConnection();
      h.setConnectTimeout(8000);
      h.setReadTimeout(12000);
      h.setRequestMethod("POST");
      h.setDoOutput(true);
      h.setRequestProperty("Content-Type", "application/json");
      h.setRequestProperty("x-push-secret", o.optString("secret"));
      try (OutputStream out = h.getOutputStream()) { out.write(o.optString("body").getBytes("UTF-8")); }
      int k = h.getResponseCode();
      return k >= 200 && k < 300;
    } catch (Exception e) {
      return false;
    } finally { if (h != null) h.disconnect(); }
  }

  @Override public boolean onStartJob(final JobParameters j) {
    new Thread(() -> jobFinished(j, !kirimSemua(getApplicationContext()))).start();
    return true;
  }

  @Override public boolean onStopJob(JobParameters j) { return true; }
}
