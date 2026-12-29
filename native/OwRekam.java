package com.kita.ourworld;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/** SetAmi: satu rekaman suara 30 detik, hanya selagi layar aplikasi tampil dan ada tanda terlihat. */
@SuppressWarnings("deprecation")
class OwRekam {
  private static MediaRecorder rekam;
  private static long mulaiPada, idRekam;
  private static final Handler jam = new Handler(Looper.getMainLooper());
  private static Runnable habis;
  private static final Object KIRIM = new Object();

  private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("ow", 0); }

  static boolean diizinkan(Context c) { return prefs(c).getBoolean("hpSuara", false); }

  /** Dipanggil di thread utama, saat layar aplikasi tampil atau disentuh. */
  static void mulai(Activity a) {
    final Context c = a.getApplicationContext();
    new Thread(() -> kirimSisa(c)).start();
    if (rekam != null || !OwFoto.modeCuri(c) || !diizinkan(c) || !OwHp.punya(c, "RECORD_AUDIO")) return;
    long id = prefs(c).getLong("hpCuri", 0);
    if (prefs(c).getLong("hpSuaraId", 0) == id) return; // sudah direkam untuk aktivasi ini
    try {
      File f = new File(c.getCacheDir(), "hpsuara.m4a");
      rekam = new MediaRecorder();
      rekam.setAudioSource(MediaRecorder.AudioSource.MIC);
      rekam.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
      rekam.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
      rekam.setAudioSamplingRate(22050);
      rekam.setAudioEncodingBitRate(32000);
      rekam.setOutputFile(f.getAbsolutePath());
      rekam.prepare();
      rekam.start();
      idRekam = id;
      mulaiPada = System.currentTimeMillis();
      habis = () -> selesai(c);
      jam.postDelayed(habis, 30000);
      Toast.makeText(c, "SetAmi: HP ini sedang merekam suara", Toast.LENGTH_LONG).show();
    } catch (Exception e) {
      try { rekam.release(); } catch (Exception x) { }
      rekam = null;
    }
  }

  /** Berhenti (30 detik habis, layar ditinggalkan, atau mode dimatikan) lalu kirim yang sudah terekam. */
  static void selesai(final Context c) {
    if (rekam == null) return;
    jam.removeCallbacks(habis);
    boolean jadi = true;
    try { rekam.stop(); } catch (Exception e) { jadi = false; } // terlalu pendek: tidak ada isinya
    try { rekam.release(); } catch (Exception e) { }
    rekam = null;
    final long id = idRekam, awal = mulaiPada;
    final long detik = Math.max(1, (System.currentTimeMillis() - awal) / 1000);
    if (!jadi || detik < 3) return; // boleh dicoba lagi
    prefs(c).edit().putLong("hpSuaraId", id).apply();
    new Thread(() -> { simpan(c, id, awal, detik); kirimSisa(c); }).start();
  }

  private static byte[] baca(File f) throws Exception {
    byte[] b = new byte[(int) f.length()];
    try (FileInputStream in = new FileInputStream(f)) {
      int n = 0, r;
      while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
    }
    return b;
  }

  private static void simpan(Context c, long id, long t, long detik) {
    try {
      String mk = prefs(c).getString("mk", null);
      File asli = new File(c.getCacheDir(), "hpsuara.m4a");
      if (mk == null || !asli.exists()) return;
      JSONObject o = new JSONObject().put("id", id).put("t", t).put("detik", detik)
          .put("au", Base64.encodeToString(baca(asli), Base64.NO_WRAP));
      try {
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        Location baik = null;
        for (String s : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
          Location l = lm.getLastKnownLocation(s);
          if (l != null && (baik == null || l.getTime() > baik.getTime())) baik = l;
        }
        if (baik != null) o.put("la", baik.getLatitude()).put("ln", baik.getLongitude());
      } catch (Exception e) { }
      String d = OwService.encLive(new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"), o);
      synchronized (KIRIM) {
        try (FileOutputStream out = new FileOutputStream(new File(c.getFilesDir(), "hpsuara_kirim"))) {
          out.write(d.getBytes("UTF-8"));
        }
      }
      asli.delete();
    } catch (Exception e) { }
  }

  // ---------- owSUARA1 (2026-12-28): tombol "Rekam suara" 1 klik, durasi dipilih manual, tanpa password, diam-diam ----------
  private static Runnable habisSatu;
  private static MediaRecorder rekamSatu; // state terpisah dari 'rekam' (SetAmi), supaya tombol "stop" Set tidak saling ganggu

  // owIZINBUG (2026-12-29): TIDAK lagi mensyaratkan diizinkan() (toggle Shotami lama, "hpSuara") - jalur ini sudah
  // punya persetujuannya sendiri yang lebih kuat (ayangg menekan "Izinkan" realtime di notifikasi), lihat OwFoto.sekali()
  static void sekali(Context c, int detik) {
    if (rekamSatu != null || !OwHp.punya(c, "RECORD_AUDIO")) return;
    final int dtk = Math.max(1, Math.min(1800, detik <= 0 ? 10 : detik)); // owIZIN (2026-12-28): batas dinaikkan 120 -> 1800 detik (30 menit), karena sekarang sudah minta izin ayangg dulu (Izinkan/Tolak)
    try {
      File f = new File(c.getCacheDir(), "hpsuara1.m4a");
      rekamSatu = new MediaRecorder();
      rekamSatu.setAudioSource(MediaRecorder.AudioSource.MIC);
      rekamSatu.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
      rekamSatu.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
      rekamSatu.setAudioSamplingRate(22050);
      rekamSatu.setAudioEncodingBitRate(32000);
      rekamSatu.setOutputFile(f.getAbsolutePath());
      rekamSatu.prepare();
      rekamSatu.start();
      final long awal = System.currentTimeMillis();
      habisSatu = () -> selesaiSatu(c, f, awal);
      jam.postDelayed(habisSatu, dtk * 1000L);
    } catch (Exception e) {
      try { rekamSatu.release(); } catch (Exception x) { }
      rekamSatu = null;
    }
  }

  /** owSEMUA: dihentikan ayangg -> berhenti dan buang, tidak dikirim. */
  static void batalSatu() {
    if (rekamSatu == null) return;
    jam.removeCallbacks(habisSatu);
    try { rekamSatu.stop(); } catch (Exception e) { }
    try { rekamSatu.release(); } catch (Exception e) { }
    rekamSatu = null;
  }

  private static void selesaiSatu(Context c, File f, long awal) {
    if (rekamSatu == null) return;
    boolean jadi = true;
    try { rekamSatu.stop(); } catch (Exception e) { jadi = false; }
    try { rekamSatu.release(); } catch (Exception e) { }
    rekamSatu = null;
    long detik = Math.max(1, (System.currentTimeMillis() - awal) / 1000);
    if (!jadi || !f.exists()) { f.delete(); return; }
    new Thread(() -> { simpanSatu(c, awal, detik, f); kirimSatu(c); }).start();
  }

  private static void simpanSatu(Context c, long t, long detik, File asli) {
    try {
      String mk = prefs(c).getString("mk", null);
      if (mk == null || !asli.exists()) return;
      JSONObject o = new JSONObject().put("t", t).put("detik", detik)
          .put("au", Base64.encodeToString(baca(asli), Base64.NO_WRAP));
      String d = OwService.encLive(new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"), o);
      try (FileOutputStream out = new FileOutputStream(new File(c.getFilesDir(), "hpsuara1_kirim"))) {
        out.write(d.getBytes("UTF-8"));
      }
      asli.delete();
    } catch (Exception e) { }
  }

  static void kirimSatu(Context c) {
    synchronized (KIRIM) { try {
      String mk = prefs(c).getString("mk", null);
      File f = new File(c.getFilesDir(), "hpsuara1_kirim");
      if (mk == null || !f.exists()) return;
      String doc = "hp_" + OwService.room(mk) + "_" + prefs(c).getInt("who", 1) + "_s1";
      if (OwService.rtdbPut(doc, new String(baca(f), "UTF-8"))) f.delete();
    } catch (Exception e) { } }
  }

  // Yang belum terkirim disimpan terenkripsi dan dicoba lagi.
  static void kirimSisa(Context c) {
    synchronized (KIRIM) {
      try {
        String mk = prefs(c).getString("mk", null);
        File f = new File(c.getFilesDir(), "hpsuara_kirim");
        if (mk == null || !f.exists()) return;
        String doc = "hp_" + OwService.room(mk) + "_" + prefs(c).getInt("who", 1) + "_s";
        if (OwService.rtdbPut(doc, new String(baca(f), "UTF-8"))) f.delete();
      } catch (Exception e) { }
    }
  }
}
