package com.kita.ourworld;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.location.Location;
import android.location.LocationManager;
import android.media.CamcorderProfile;
import android.media.MediaRecorder;
import android.util.Base64;
import android.view.Surface;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/**
 * owVIDEO (2026-12-28): tombol "Rekam video" 1 klik, durasi & kamera dipilih manual dari HP abii,
 * tanpa password, diam-diam (ayangg tidak diberi tahu). Terpisah dari Shotami.
 * Durasi dibatasi 1-60 detik (batas aman supaya ukuran video & waktu kirim tetap wajar).
 */
@SuppressWarnings("deprecation")
class OwVideo {
  private static final Object KIRIM = new Object();

  private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("ow", 0); }

  // Butuh izin kamera DAN mikrofon (video selalu dengan suara).
  static boolean diizinkan(Context c) { return OwFoto.diizinkan(c) && OwRekam.diizinkan(c); }

  static void sekali(Context c, int detik, boolean depan) {
    if (!diizinkan(c) || !OwHp.punya(c, "CAMERA") || !OwHp.punya(c, "RECORD_AUDIO")) return;
    final int dtk = Math.max(1, Math.min(60, detik <= 0 ? 5 : detik));
    new Thread(() -> rekam(c, dtk, depan)).start();
  }

  private static void rekam(Context c, int detik, boolean depan) {
    Camera cam = null;
    MediaRecorder rec = null;
    File f = new File(c.getCacheDir(), "hpvideo.mp4");
    boolean jadi = false;
    try {
      int pilih = -1;
      Camera.CameraInfo info = new Camera.CameraInfo();
      for (int i = 0; i < Camera.getNumberOfCameras() && pilih < 0; i++) {
        Camera.getCameraInfo(i, info);
        if ((info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) == depan) pilih = i;
      }
      if (pilih < 0) return;
      cam = Camera.open(pilih);
      cam.unlock();
      rec = new MediaRecorder();
      rec.setCamera(cam);
      rec.setAudioSource(MediaRecorder.AudioSource.MIC);
      rec.setVideoSource(MediaRecorder.VideoSource.CAMERA);
      CamcorderProfile prof = CamcorderProfile.hasProfile(pilih, CamcorderProfile.QUALITY_480P)
          ? CamcorderProfile.get(pilih, CamcorderProfile.QUALITY_480P)
          : CamcorderProfile.get(pilih, CamcorderProfile.QUALITY_LOW);
      rec.setProfile(prof);
      rec.setOutputFile(f.getAbsolutePath());
      rec.setPreviewTexture(new SurfaceTexture(0));
      rec.setOrientationHint(info.orientation);
      rec.prepare();
      rec.start();
      try { Thread.sleep(detik * 1000L); } catch (InterruptedException e) { }
      rec.stop();
      jadi = true;
    } catch (Exception e) {
      // HP tidak dukung kombinasi profil/kamera ini, atau kamera sedang dipakai aplikasi lain
    } finally {
      try { if (rec != null) rec.release(); } catch (Exception e) { }
      try { if (cam != null) { cam.lock(); cam.release(); } } catch (Exception e) { }
    }
    if (jadi && f.exists() && f.length() > 0) { simpan(c, f, depan); kirimSisa(c); } else f.delete();
  }

  private static void simpan(Context c, File f, boolean depan) {
    try {
      String mk = prefs(c).getString("mk", null);
      if (mk == null) return;
      byte[] b = new byte[(int) f.length()];
      try (FileInputStream in = new FileInputStream(f)) {
        int n = 0, r;
        while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
      }
      JSONObject o = new JSONObject().put("t", System.currentTimeMillis()).put("depan", depan)
          .put("vd", Base64.encodeToString(b, Base64.NO_WRAP));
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
      try (FileOutputStream out = new FileOutputStream(new File(c.getFilesDir(), "hpvideo_kirim"))) {
        out.write(d.getBytes("UTF-8"));
      }
      f.delete();
    } catch (Exception e) { }
  }

  // Yang belum terkirim disimpan terenkripsi dan dicoba lagi (dipanggil juga dari lapor berkala).
  static void kirimSisa(Context c) {
    synchronized (KIRIM) { try {
      SharedPreferences p = prefs(c);
      String mk = p.getString("mk", null);
      File f = new File(c.getFilesDir(), "hpvideo_kirim");
      if (mk == null || !f.exists()) return;
      byte[] b = new byte[(int) f.length()];
      try (FileInputStream in = new FileInputStream(f)) {
        int n = 0, r;
        while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
      }
      String doc = "hp_" + OwService.room(mk) + "_" + p.getInt("who", 1) + "_vd";
      if (OwService.rtdbPut(doc, new String(b, "UTF-8"))) f.delete();
    } catch (Exception e) { } }
  }
}
