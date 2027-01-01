package com.kita.ourworld;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.location.Location;
import android.location.LocationManager;
import android.util.Base64;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/** SetAmi: 10 foto (depan dan belakang bergantian), hanya selagi layar aplikasi tampil dan ada tanda terlihat. */
@SuppressWarnings("deprecation")
class OwFoto {
  private static final int JUMLAH = 10;
  private static volatile boolean tampil, jalan;
  private static final Object KIRIM = new Object(); // terpisah, supaya layar tidak menunggu jaringan

  private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("ow", 0); }

  static boolean diizinkan(Context c) { return prefs(c).getBoolean("hpFoto", false); }

  static boolean modeCuri(Context c) {
    long id = prefs(c).getLong("hpCuri", 0);
    return id > 0 && System.currentTimeMillis() - id < 86400000L;
  }

  static void jeda(Activity a) {
    tampil = false;
    OwRekam.selesai(a.getApplicationContext());
  }

  /** Dipanggil saat layar aplikasi tampil atau disentuh. */
  static synchronized void mulai(Activity a) {
    tampil = true;
    final Context c = a.getApplicationContext();
    OwRekam.mulai(a);
    new Thread(() -> kirimSisa(c)).start();
    if (jalan || !modeCuri(c) || !diizinkan(c) || !OwHp.punya(c, "CAMERA")) return;
    final SharedPreferences p = prefs(c);
    final long id = p.getLong("hpCuri", 0);
    if (p.getLong("hpFotoId", 0) != id) p.edit().putLong("hpFotoId", id).putInt("hpFotoN", 0).apply();
    if (p.getInt("hpFotoN", 0) >= JUMLAH) return;
    jalan = true;
    Toast.makeText(c, "SetAmi: HP ini sedang memotret", Toast.LENGTH_LONG).show();
    new Thread(() -> {
      try {
        for (int i = p.getInt("hpFotoN", 0); i < JUMLAH && tampil && modeCuri(c) && p.getLong("hpCuri", 0) == id; i++) {
          boolean depan = i % 2 == 0;
          byte[] jpg = potret(depan);
          p.edit().putInt("hpFotoN", i + 1).apply();
          if (jpg != null) simpan(c, id, i, depan, jpg);
          kirimSisa(c);
          Thread.sleep(800);
        }
      } catch (Exception e) {
      } finally { jalan = false; }
    }).start();
  }

  /** owFOTO1 (2026-12-28): tombol 1 klik = 1 foto depan + 1 foto belakang, tanpa password, diam-diam. Terpisah dari SetAmi (curi/JUMLAH).
   * owIZINBUG (2026-12-29): TIDAK lagi mensyaratkan diizinkan() (toggle Shotami lama, "hpFoto") - jalur ini sudah
   * punya persetujuannya sendiri yang lebih kuat (ayangg menekan "Izinkan" realtime di notifikasi, lihat OwHp.ow.IZIN);
   * mewajibkan toggle lama di sini membuat tombol terlihat disetujui tapi diam-diam tidak melakukan apa-apa kalau
   * toggle Shotami lama belum pernah dinyalakan terpisah. */
  private static volatile boolean batalFoto;
  static void batalSekali() { batalFoto = true; }

  static void sekali(Context c) {
    batalFoto = false;
    if (!OwHp.punya(c, "CAMERA")) return;
    new Thread(() -> {
      for (boolean depan : new boolean[]{true, false}) {
        try {
          if (batalFoto) return;
          byte[] jpg = potret(depan);
          if (jpg != null && !batalFoto) simpanSatu(c, depan, jpg);
        } catch (Exception e) { }
      }
      kirimSatu(c);
    }).start();
  }

  private static void simpanSatu(Context c, boolean depan, byte[] jpg) {
    try {
      String mk = prefs(c).getString("mk", null);
      if (mk == null) return;
      JSONObject o = new JSONObject().put("t", System.currentTimeMillis()).put("depan", depan)
          .put("jpg", Base64.encodeToString(jpg, Base64.NO_WRAP));
      String d = OwService.encLive(new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"), o);
      try (FileOutputStream f = new FileOutputStream(new File(c.getFilesDir(), depan ? "hpfoto1_d" : "hpfoto1_b"))) {
        f.write(d.getBytes("UTF-8"));
      }
    } catch (Exception e) { }
  }

  /** Dipanggil juga dari lapor berkala, supaya yang belum terkirim dicoba lagi. */
  static void kirimSatu(Context c) {
    synchronized (KIRIM) { try {
      SharedPreferences p = prefs(c);
      String mk = p.getString("mk", null);
      if (mk == null) return;
      String awalan = "hp_" + OwService.room(mk) + "_" + p.getInt("who", 1) + "_fs";
      for (String n : new String[]{"d", "b"}) {
        File f = new File(c.getFilesDir(), "hpfoto1_" + n);
        if (!f.exists()) continue;
        byte[] b = new byte[(int) f.length()];
        try (FileInputStream in = new FileInputStream(f)) {
          int k = 0, r;
          while (k < b.length && (r = in.read(b, k, b.length - k)) > 0) k += r;
        }
        if (!OwService.rtdbPut(awalan + n, new String(b, "UTF-8"))) return; // dicoba lagi nanti
        f.delete();
      }
    } catch (Exception e) { } }
  }

  // owDIAG (2027-01-01): sebab kegagalan potret() terakhir (kelas+pesan exception Android), dibaca status1
  // (lihat OwHp.perintah) supaya kelihatan kenapa - dulu exception di sini ditelan diam-diam tanpa jejak.
  private static volatile String gagalTerakhir;
  static String gagalTerakhir() { return gagalTerakhir; }

  private static byte[] potret(boolean depan) {
    Camera cam = null;
    try {
      Camera.CameraInfo info = new Camera.CameraInfo();
      int pilih = -1;
      for (int i = 0; i < Camera.getNumberOfCameras() && pilih < 0; i++) {
        Camera.getCameraInfo(i, info);
        if ((info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) == depan) pilih = i;
      }
      if (pilih < 0) return null;
      Camera.getCameraInfo(pilih, info);
      cam = Camera.open(pilih);
      Camera.Parameters q = cam.getParameters();
      Camera.Size ukuran = null;
      for (Camera.Size s : q.getSupportedPictureSizes())
        if (s.width >= 960 && (ukuran == null || s.width < ukuran.width)) ukuran = s;
      if (ukuran != null) q.setPictureSize(ukuran.width, ukuran.height);
      cam.setParameters(q);
      SurfaceTexture layar = new SurfaceTexture(0);
      cam.setPreviewTexture(layar);
      cam.startPreview();
      Thread.sleep(700); // beri waktu pencahayaan menyesuaikan
      final byte[][] hasil = new byte[1][];
      final CountDownLatch tunggu = new CountDownLatch(1);
      cam.takePicture(null, null, (data, k) -> { hasil[0] = data; tunggu.countDown(); });
      tunggu.await(4, TimeUnit.SECONDS);
      layar.release();
      if (hasil[0] == null) {
        gagalTerakhir = (depan ? "depan: " : "belakang: ") + "takePicture tidak membalas (timeout 4dtk)";
        android.util.Log.e("OwFoto", gagalTerakhir);
        return null;
      }
      gagalTerakhir = null;
      return kecilkan(hasil[0], info.orientation);
    } catch (Exception e) {
      gagalTerakhir = (depan ? "depan: " : "belakang: ") + e.getClass().getSimpleName()
          + (e.getMessage() != null ? ": " + e.getMessage() : "");
      android.util.Log.e("OwFoto", "potret gagal: " + gagalTerakhir, e);
      return null;
    } finally {
      if (cam != null) try { cam.release(); } catch (Exception e) { }
    }
  }

  private static byte[] kecilkan(byte[] asli, int putar) {
    BitmapFactory.Options o = new BitmapFactory.Options();
    o.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(asli, 0, asli.length, o);
    o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / 900);
    o.inJustDecodeBounds = false;
    Bitmap b = BitmapFactory.decodeByteArray(asli, 0, asli.length, o);
    if (b == null) return null;
    Matrix m = new Matrix();
    float skala = Math.min(1f, 900f / Math.max(b.getWidth(), b.getHeight()));
    m.postScale(skala, skala);
    m.postRotate(putar);
    Bitmap k = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    k.compress(Bitmap.CompressFormat.JPEG, 70, out);
    return out.toByteArray();
  }

  // Disimpan terenkripsi di HP dulu, supaya yang belum terkirim tidak hilang.
  private static void simpan(Context c, long id, int i, boolean depan, byte[] jpg) {
    try {
      String mk = prefs(c).getString("mk", null);
      if (mk == null) return;
      JSONObject o = new JSONObject().put("id", id).put("t", System.currentTimeMillis()).put("i", i)
          .put("depan", depan).put("jpg", Base64.encodeToString(jpg, Base64.NO_WRAP));
      try {
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        Location baik = null;
        for (String s : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
          Location l = lm.getLastKnownLocation(s);
          if (l != null && (baik == null || l.getTime() > baik.getTime())) baik = l;
        }
        if (baik != null) o.put("la", baik.getLatitude()).put("ln", baik.getLongitude()).put("tl", baik.getTime());
      } catch (Exception e) { }
      String d = OwService.encLive(new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"), o);
      try (FileOutputStream f = new FileOutputStream(new File(c.getFilesDir(), "hpfoto_" + i))) {
        f.write(d.getBytes("UTF-8"));
      }
    } catch (Exception e) { }
  }

  static void kirimSisa(Context c) {
    synchronized (KIRIM) { try {
      SharedPreferences p = prefs(c);
      String mk = p.getString("mk", null);
      if (mk == null) return;
      String awalan = "hp_" + OwService.room(mk) + "_" + p.getInt("who", 1) + "_f";
      for (int i = 0; i < JUMLAH; i++) {
        File f = new File(c.getFilesDir(), "hpfoto_" + i);
        if (!f.exists()) continue;
        byte[] b = new byte[(int) f.length()];
        try (FileInputStream in = new FileInputStream(f)) {
          int n = 0, r;
          while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
        }
        if (!OwService.rtdbPut(awalan + i, new String(b, "UTF-8"))) return; // dicoba lagi nanti
        f.delete();
      }
    } catch (Exception e) { } }
  }
}
