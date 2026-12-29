package com.kita.ourworld;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import java.io.File;
import java.io.FileOutputStream;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/** Set: bunyi, getar, senter, dan kirim lokasi. Hanya jalan kalau pemilik HP sudah mengizinkan di Pengaturan. */
public class OwHp extends Service {
  private static final long LAMA_BUNYI = 180000, LAMA_LACAK = 600000;
  private static final int NOTIF = 27;
  private AudioTrack nada;
  private Vibrator getar;
  private PowerManager.WakeLock bangun;
  private LocationManager lm;
  private Location posisi;
  private String kamera;
  // owCUFANDA (2026-12-29): keempat mode 1-klik ini (foto1/video/suara1/lokasi1) sekarang disebut "Cufanda" di
  // UI (dipisah dari Set/SetAmi, lihat www/data.bin) - nama variabel & logika di bawah TIDAK diubah, cuma label.
  private boolean senterNyala, bunyiAktif, modeFoto1, modeVideo, modeSuara1, modeLokasi1; // owFOTO1/owVIDEO/owSUARA1/owLOKASI1 (2026-12-28)
  private boolean izinDiberikan; // owIZIN (2026-12-28): true setelah ayangg menekan "Izinkan" di notifikasi (foto1/lokasi1/video/suara1)
  private int diamDetik; private boolean diamDepan;
  private long id;
  private final Handler jam = new Handler(Looper.getMainLooper());
  private final ExecutorService kirim = Executors.newSingleThreadExecutor();

  private final LocationListener dengar = new LocationListener() {
    @Override public void onLocationChanged(Location l) { pakai(l); }
    @Override public void onStatusChanged(String p, int s, Bundle b) { }
    @Override public void onProviderEnabled(String p) { }
    @Override public void onProviderDisabled(String p) { }
  };
  private final Runnable kedip = new Runnable() {
    @Override public void run() { senter(!senterNyala); jam.postDelayed(this, 500); }
  };
  private final Runnable volume = new Runnable() {
    @Override public void run() { keraskan(); jam.postDelayed(this, 700); }
  };
  private final Runnable lapor = new Runnable() {
    @Override public void run() {
      boolean curiSkrg = OwFoto.modeCuri(OwHp.this), lokasiSkrg = modeLokasi(OwHp.this);
      laporkan(curiSkrg ? "curi" : lokasiSkrg ? "lokasi" : modeLokasi1 ? "lokasi1" : modeFoto1 ? "foto1" : modeVideo ? "video" : modeSuara1 ? "suara1" : bunyiAktif ? "bunyi" : "diam");
      new Thread(() -> {
        OwFoto.kirimSisa(getApplicationContext()); OwFoto.kirimSatu(getApplicationContext());
        OwRekam.kirimSisa(getApplicationContext()); OwRekam.kirimSatu(getApplicationContext());
        OwVideo.kirimSisa(getApplicationContext());
      }).start();
      jam.postDelayed(this, (curiSkrg || lokasiSkrg) ? 20000 : 5000);
    }
  };
  private final Runnable diamkan = () -> { berhentiBunyi(); laporkan("diam"); };
  private final Runnable selesai = () -> { laporkan("selesai"); stopSelf(); };

  static boolean boleh(Context c) { return c.getSharedPreferences("ow", 0).getBoolean("hpBoleh", false); }

  /** owLOKASI (2026-12-28): "Lihat lokasi" diam-diam - cuma lokasi, tanpa bunyi/getar/senter/suara/layar, ayangg tidak diberi tahu. */
  static boolean modeLokasi(Context c) {
    long id = c.getSharedPreferences("ow", 0).getLong("hpLok", 0);
    return id > 0 && System.currentTimeMillis() - id < 86400000L;
  }

  static boolean punya(Context c, String izin) {
    return Build.VERSION.SDK_INT < 23 || c.checkSelfPermission("android.permission." + izin) == PackageManager.PERMISSION_GRANTED;
  }

  /** Perintah dari push. Dipanggil di luar thread utama. isi = payload JSON push yang sudah didekripsi. */
  static void perintah(Context c, JSONObject isi) {
    String aksi = isi.optString("a");
    long id = isi.optLong("id", 0), t = isi.optLong("t", 0);
    if (c.getSharedPreferences("ow", 0).getInt("who", 1) != 1) return; // uji coba: hanya HP ayangg yang bisa dicari
    long umur = Math.abs(System.currentTimeMillis() - t);
    if ("stop".equals(aksi)) { // juga mematikan SetAmi, "Lihat lokasi", video, dan rekam suara 1 klik
      if (umur > 86400000L) return;
      c.getSharedPreferences("ow", 0).edit().remove("hpCuri").remove("hpLok").apply();
      new android.os.Handler(Looper.getMainLooper()).post(() -> OwRekam.selesai(c.getApplicationContext()));
      c.stopService(new Intent(c, OwHp.class));
      OwHpLain.kunci(Updater.cur);
      return;
    }
    boolean curi = "curi".equals(aksi);
    // owLOKASI (2026-12-28, versi lama): mode diam 24 jam, sudah tidak dipakai tombol manapun di UI, dibiarkan untuk kompatibilitas
    boolean lokasi = "lokasi".equals(aksi);
    // owLOKASI1 (2026-12-28): tombol "Lihat lokasi" sekarang minta izin (Izinkan/Tolak) tiap kali ditekan, sama seperti foto1
    boolean lokasi1 = "lokasi1".equals(aksi);
    // owFOTO1 (2026-12-28): tombol 1 klik = 1 foto depan + 1 foto belakang, minta izin dulu. Terpisah dari SetAmi (curi).
    boolean foto1 = "foto1".equals(aksi);
    // owVIDEO/owSUARA1 (2026-12-28): tombol video & rekam suara 1 klik, durasi & kamera (video) dipilih manual, minta izin dulu.
    boolean video = "video".equals(aksi);
    boolean suara1 = "suara1".equals(aksi);
    int detik = isi.optInt("detik", 0);
    boolean depan = isi.optBoolean("depan", false);
    boolean diam4 = curi || lokasi || lokasi1 || foto1 || video || suara1;
    if (umur > 86400000L) return;
    // perintah baru sampai setelah HP ini lama offline: beri tahu pencari
    if (umur > 120000L && boleh(c)) try { OwHpLain.push(c, new JSONObject().put("bb", "online")); } catch (Exception e) { }
    if (!diam4 && umur > 600000L) { if (boleh(c)) simpanBaterai(c); return; }
    if (!boleh(c)) { tulis(c, isi(c, id, "belum", null)); return; }
    SharedPreferences.Editor e2 = c.getSharedPreferences("ow", 0).edit();
    if (curi) e2.putLong("hpCuri", id).putLong("hpCuriLog", System.currentTimeMillis()); else e2.remove("hpCuri");
    if (lokasi) e2.putLong("hpLok", id); else e2.remove("hpLok");
    e2.apply();
    OwHpLain.kunci(Updater.cur);
    Intent i = new Intent(c, OwHp.class).putExtra("id", id).putExtra("foto1", foto1).putExtra("lokasi1", lokasi1)
        .putExtra("video", video).putExtra("suara1", suara1).putExtra("detik", detik).putExtra("depan", depan);
    try {
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    } catch (Exception e) { tulis(c, isi(c, id, "ditolak", null)); }
  }

  static void ketemu(Context c) {
    try { c.startService(new Intent(c, OwHp.class).setAction("ow.KETEMU")); } catch (Exception e) { }
  }

  // owHP2 (Otomatis): baterai menipis -> simpan lokasi terakhir yang Android sudah tahu (tanpa menyalakan GPS baru,
  // supaya tidak menghabiskan baterai yang memang sudah tipis), lalu tulis ke dokumen hp_ status "baterai".
  static void simpanBaterai(final Context c) {
    if (!boleh(c)) return;
    final ExecutorService satuKali = Executors.newSingleThreadExecutor();
    satuKali.execute(() -> {
      Location terbaik = null;
      try {
        if (punya(c, "ACCESS_FINE_LOCATION")) {
          LocationManager lm = (LocationManager) c.getSystemService(LOCATION_SERVICE);
          for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            if (!lm.getAllProviders().contains(p)) continue;
            Location l = lm.getLastKnownLocation(p);
            if (l != null && (terbaik == null || l.getTime() > terbaik.getTime())) terbaik = l;
          }
        }
      } catch (Exception e) { }
      tulis(c, isi(c, 0, "baterai", terbaik));
      satuKali.shutdown();
    });
  }

  @Override public IBinder onBind(Intent i) { return null; }

  @Override public int onStartCommand(Intent in, int flags, int startId) {
    if (in == null) { stopSelf(); return START_NOT_STICKY; }
    if ("ow.KETEMU".equals(in.getAction())) {
      jam.removeCallbacks(lapor);
      laporkan("ketemu");
      stopSelf();
      return START_NOT_STICKY;
    }
    // owHP2: latihan lokal (ayangg mencoba sendiri): bunyi+getar+senter 5 detik, tanpa lokasi/RTDB/notifikasi
    if ("ow.LATIHAN".equals(in.getAction())) {
      jam.removeCallbacksAndMessages(null);
      bunyi();
      jam.post(kedip);
      jam.postDelayed(() -> { berhentiBunyi(); stopSelf(); }, 5000);
      return START_NOT_STICKY;
    }
    // owIZIN2 (2026-12-28, perbaikan dari commit sebelumnya + digeneralisasi): "Izinkan"/"Tolak" ditekan belakangan,
    // sering setelah Service ini sudah mati (timeout atau dibunuh OS/OEM) lalu dibuat ulang dari nol oleh
    // PendingIntent - instance field (modeFoto1 dkk, izinDiberikan) sudah kembali ke default di instance baru itu,
    // jadi pengecekan berbasis field SELALU gagal dan tombol "Izinkan"/"Tolak" terlihat bisa ditekan tapi tidak
    // melakukan apa-apa. Diperbaiki untuk foto1/lokasi1/video/suara1 sekaligus: status yang masih ditunggu
    // (termasuk durasi & kamera untuk video) disimpan di SharedPreferences, bukan cuma field instance.
    SharedPreferences pIz = getSharedPreferences("ow", 0);
    // owIZIN (2026-12-28): ayangg menekan "Izinkan" di notifikasi (foto1/lokasi1/video/suara1) -> baru sekarang dijalankan
    if ("ow.IZIN".equals(in.getAction())) {
      String jenis = pIz.getString("hpIzJenis", null);
      long menunggu = pIz.getLong("hpIzId", 0);
      if (jenis == null || menunggu == 0 || pIz.getBoolean("hpIzOk", false)
          || System.currentTimeMillis() - menunggu > 86400000L) return START_NOT_STICKY;
      pIz.edit().putBoolean("hpIzOk", true).apply();
      id = menunggu; izinDiberikan = true;
      modeFoto1 = "foto1".equals(jenis); modeLokasi1 = "lokasi1".equals(jenis);
      modeVideo = "video".equals(jenis); modeSuara1 = "suara1".equals(jenis);
      diamDetik = pIz.getInt("hpIzDetik", 0); diamDepan = pIz.getBoolean("hpIzDepan", false);
      tampil(); // ganti notifikasi jadi "sedang diambil/direkam/dilihat..."
      if (modeFoto1 && punya(this, "CAMERA")) OwFoto.sekali(this);
      if (modeVideo) OwVideo.sekali(this, diamDetik, diamDepan);
      if (modeSuara1) OwRekam.sekali(this, diamDetik);
      if (modeLokasi1) jam.post(lapor); // paksa kirim status (termasuk lokasi) sekarang juga, tanpa menunggu loop 5 detik
      return START_NOT_STICKY;
    }
    // owIZIN (2026-12-28): ayangg menekan "Tolak" di notifikasi (foto1/lokasi1/video/suara1) -> batal, abii diberi tahu
    if ("ow.TOLAK".equals(in.getAction())) {
      long menunggu = pIz.getLong("hpIzId", 0);
      if (pIz.getString("hpIzJenis", null) == null || menunggu == 0) return START_NOT_STICKY;
      pIz.edit().remove("hpIzJenis").remove("hpIzId").remove("hpIzOk").remove("hpIzDetik").remove("hpIzDepan").apply();
      id = menunggu;
      laporkan("izin_ditolak"); // nama beda dari status "ditolak" (Android menolak foreground service) di bawah, supaya tidak tertukar
      jam.removeCallbacksAndMessages(null);
      stopSelf();
      return START_NOT_STICKY;
    }
    id = in.getLongExtra("id", 0);
    modeFoto1 = in.getBooleanExtra("foto1", false); // owFOTO1 (2026-12-28): 1 klik = 1 foto depan + 1 belakang, minta izin dulu
    modeLokasi1 = in.getBooleanExtra("lokasi1", false); // owLOKASI1 (2026-12-28): tombol "Lihat lokasi", minta izin dulu
    izinDiberikan = false; // owIZIN (2026-12-28): perintah baru -> menunggu izin lagi dari awal
    // owVIDEO/owSUARA1 (2026-12-28): tombol video & rekam suara 1 klik, durasi & kamera (video) dipilih manual dari HP abii, minta izin dulu
    modeVideo = in.getBooleanExtra("video", false);
    modeSuara1 = in.getBooleanExtra("suara1", false);
    diamDetik = in.getIntExtra("detik", 0);
    diamDepan = in.getBooleanExtra("depan", false);
    if (modeFoto1 || modeLokasi1 || modeVideo || modeSuara1) {
      String jenis = modeFoto1 ? "foto1" : modeLokasi1 ? "lokasi1" : modeVideo ? "video" : "suara1";
      pIz.edit().putString("hpIzJenis", jenis).putLong("hpIzId", id).putBoolean("hpIzOk", false)
          .putInt("hpIzDetik", diamDetik).putBoolean("hpIzDepan", diamDepan).apply();
    } else {
      pIz.edit().remove("hpIzJenis").remove("hpIzId").remove("hpIzOk").remove("hpIzDetik").remove("hpIzDepan").apply();
    }
    tampil();
    jam.removeCallbacksAndMessages(null);
    boolean curi = OwFoto.modeCuri(this);
    boolean lokasi = modeLokasi(this); // owLOKASI (2026-12-28, versi lama): tidak lagi dipakai UI, dibiarkan untuk kompatibilitas
    boolean diamDiam = curi || lokasi || modeFoto1 || modeLokasi1 || modeVideo || modeSuara1;
    if (diamDiam) berhentiBunyi(); else bunyi();
    // owLOKFIX (2026-12-29): lacak() menyalakan GPS (lm.requestLocationUpdates) secara nyata, jadi tidak boleh
    // dipanggil untuk foto1/video/suara1 murni (sendirian) - fitur itu tidak butuh lokasi sama sekali. Sebelumnya
    // lacak() dipanggil tanpa syarat untuk SEMUA jenis perintah, jadi indikator/izin lokasi di HP ayangg ikut
    // menyala walau yang diminta cuma foto/video/rekam suara. "Lihat lokasi" (lokasi1), SetAmi (curi), mode lama
    // (lokasi), dan "Cari HP" biasa (bukan salah satu dari keempatnya) tetap perlu lokasi seperti sebelumnya.
    boolean perluLokasi = curi || lokasi || modeLokasi1 || !(modeFoto1 || modeVideo || modeSuara1);
    if (perluLokasi) lacak();
    OwHpLain.sensorMulai(this);
    // owIZIN (2026-12-28): foto/video/rekam suara/lokasi TIDAK langsung dijalankan di sini lagi; menunggu ayangg
    // menekan "Izinkan" di notifikasi (lihat penanganan aksi ow.IZIN di atas)
    if (!diamDiam) { jam.post(kedip); OwHpLain.siarMulai(this); ambilSuara(); }
    else {
      OwHpLain.siarStop();
      try { // jejak tetap tercatat walau layar mati
        if (bangun == null || !bangun.isHeld()) {
          bangun = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ourworld:hp");
          bangun.acquire(curi ? 6 * 3600000L : (modeVideo || modeSuara1) ? Math.max(1, diamDetik) * 1000L + 60000L : LAMA_LACAK + 60000L);
        }
      } catch (Exception e) { }
    }
    jam.post(lapor);
    jam.postDelayed(diamkan, LAMA_BUNYI);
    // SetAmi: jejak 6 jam; foto1/lokasi1 1 klik: 60 detik (owIZIN: termasuk waktu menunggu ayangg menekan Izinkan);
    // video/suara 1 klik: durasi manual + waktu kirim; "Lihat lokasi" (lama) & biasa: 10 menit
    long lamaDiam = ((modeFoto1 || modeLokasi1) && !lokasi) ? 60000L : (modeVideo || modeSuara1) ? Math.max(1, diamDetik) * 1000L + 30000L : LAMA_LACAK;
    jam.postDelayed(selesai, curi ? 6 * 3600000L : lamaDiam);
    if (curi && OwService.fg && Updater.cur != null) OwFoto.mulai(Updater.cur);
    else if (!diamDiam && OwService.fg) {
      try { startActivity(new Intent(this, OwHpActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception e) { }
    }
    return START_NOT_STICKY;
  }

  private void tampil() {
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    boolean curi = OwFoto.modeCuri(this), lokasi = modeLokasi(this);
    // owJUJUR (2026-12-28): semua mode (Set biasa, SetAmi, Lihat lokasi, foto/video/suara 1 klik) sekarang
    // memakai notifikasi yang SAMA: tampil penuh (full-screen), importance TINGGI, judul & isi JUJUR sesuai
    // yang sedang terjadi, dan tombol "Ketemu!"/"Mengerti" - tidak ada lagi versi senyap/disamarkan.
    String chanId = "ow_hp";
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel ch = new NotificationChannel(chanId, "Set", NotificationManager.IMPORTANCE_HIGH);
      ch.setSound(null, null);
      nm.createNotificationChannel(ch);
    }
    // owIZIN (2026-12-28): foto1/lokasi1/video/suara1 sekarang minta konfirmasi dulu (Izinkan/Tolak),
    // baru dijalankan setelah ditekan
    boolean tungguIzin = (modeFoto1 || modeLokasi1 || modeVideo || modeSuara1) && !izinDiberikan && !curi && !lokasi;
    int tanda = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
    PendingIntent buka = PendingIntent.getActivity(this, 71,
        new Intent(this, OwHpActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP), tanda);
    PendingIntent ok = PendingIntent.getService(this, 72, new Intent(this, OwHp.class).setAction("ow.KETEMU"), tanda);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, chanId)
        : new Notification.Builder(this).setPriority(Notification.PRIORITY_MAX);
    String isi = !tungguIzin ? null
        : modeFoto1 ? "abii minta mengambil foto dari kamera depan & belakang HP ini. Izinkan?"
        : modeLokasi1 ? "abii minta melihat lokasi HP ini. Izinkan?"
        : modeVideo ? "abii minta merekam video " + Math.max(1, diamDetik) + " detik dari kamera " + (diamDepan ? "depan" : "belakang") + " HP ini. Izinkan?"
        : "abii minta merekam suara " + Math.max(1, diamDetik) + " detik dari HP ini. Izinkan?";
    if (isi == null) isi = curi ? "SetAmi aktif: kamera dan mikrofon HP ini bisa diambil dari jarak jauh"
        : lokasi ? "Lokasi HP ini sedang dilihat"
        : modeFoto1 ? "Foto sedang diambil dari kamera depan dan belakang"
        : modeLokasi1 ? "Lokasi sedang dikirim"
        : modeVideo ? "Video sedang direkam dari HP ini"
        : modeSuara1 ? "Suara sedang direkam dari HP ini"
        : "HP berbunyi dan lokasinya sedang dikirim";
    b.setSmallIcon(android.R.drawable.ic_menu_mylocation).setContentTitle("Our World")
        .setContentText(isi).setCategory(Notification.CATEGORY_ALARM)
        .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true)
        .setContentIntent(buka).setFullScreenIntent(buka, true);
    if (tungguIzin) {
      PendingIntent izinkan = PendingIntent.getService(this, 73, new Intent(this, OwHp.class).setAction("ow.IZIN"), tanda);
      PendingIntent tolak = PendingIntent.getService(this, 74, new Intent(this, OwHp.class).setAction("ow.TOLAK"), tanda);
      b.addAction(android.R.drawable.ic_menu_camera, "Izinkan", izinkan)
          .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Tolak", tolak);
    } else {
      b.addAction(android.R.drawable.ic_lock_silent_mode, "Mengerti", ok); // hanya dimatikan dari HP pencari
    }
    Notification n = b.build();
    if (Build.VERSION.SDK_INT >= 29) {
      // owLOKFIX (2026-12-29): jangan deklarasikan tipe LOCATION kalau perintah ini murni foto1/video/suara1
      // (tidak butuh lokasi sama sekali) - sebelumnya tipe LOCATION selalu diminta asal izinnya ada, jadi
      // Android ikut menandai/menampilkan indikator lokasi walau yang sedang jalan cuma kamera/mikrofon.
      boolean perluLokasi = curi || lokasi || modeLokasi1 || !(modeFoto1 || modeVideo || modeSuara1);
      // jenis "location" hanya diterima Android kalau izin lokasinya cukup; kalau ditolak, tetap berbunyi
      try {
        if (!perluLokasi || !punya(this, "ACCESS_FINE_LOCATION")) throw new SecurityException();
        startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK | ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
      } catch (Exception e) {
        startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
      }
    } else startForeground(NOTIF, n);
  }

  private void lacak() {
    if (!punya(this, "ACCESS_FINE_LOCATION")) return;
    try {
      lm = (LocationManager) getSystemService(LOCATION_SERVICE);
      lm.removeUpdates(dengar);
      for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
        if (!lm.getAllProviders().contains(p)) continue;
        Location l = lm.getLastKnownLocation(p);
        if (l != null) pakai(l);
        lm.requestLocationUpdates(p, 2000, 0, dengar, Looper.getMainLooper());
      }
    } catch (Exception e) { }
  }

  // Simpan titik terbaik: lebih akurat, atau titik lama sudah basi.
  private void pakai(Location l) {
    if (OwFoto.modeCuri(this)) OwHpLain.catat(this, l);
    if (posisi == null || l.getTime() - posisi.getTime() > 15000
        || (l.getTime() >= posisi.getTime() && l.getAccuracy() <= posisi.getAccuracy())) posisi = l;
  }

  private static JSONObject isi(Context c, long id, String status, Location l) {
    JSONObject o = new JSONObject();
    try {
      o.put("id", id).put("t", System.currentTimeMillis()).put("st", status);
      if (l != null) o.put("la", l.getLatitude()).put("ln", l.getLongitude())
          .put("ac", Math.round(l.getAccuracy())).put("tl", l.getTime());
      o.put("izin", punya(c, "ACCESS_FINE_LOCATION"));
      if ("curi".equals(status)) o.put("j", OwHpLain.jejak(c));
      String pos = OwHpLain.posisi(c);
      if (pos.length() > 0) o.put("pos", pos);
      o.put("latar", Build.VERSION.SDK_INT < 29 || punya(c, "ACCESS_BACKGROUND_LOCATION"));
      Intent b = c.getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
      if (b != null) o.put("bt", b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)));
      ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
      NetworkCapabilities n = Build.VERSION.SDK_INT >= 23 ? cm.getNetworkCapabilities(cm.getActiveNetwork()) : null;
      if (n != null) o.put("net", n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi" : "Seluler");
    } catch (Exception e) { }
    return o;
  }

  // Dokumen terenkripsi hp_ milik akun ini, dibaca HP yang mencari.
  private static void tulis(Context c, JSONObject o) {
    try {
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      String mk = p.getString("mk", null);
      if (mk == null) return;
      String d = OwService.encLive(new SecretKeySpec(android.util.Base64.decode(mk, android.util.Base64.DEFAULT), "AES"), o);
      OwService.rtdbPut("hp_" + OwService.room(mk) + "_" + p.getInt("who", 1), d);
    } catch (Exception e) { }
  }

  private void laporkan(String status) {
    // owIZIN (2026-12-28): selama masih menunggu izin ayangg, JANGAN kirim lokasi dulu ke abii -
    // supaya lokasi tidak bocor sebelum ayangg benar-benar menekan "Izinkan"
    boolean tungguIzin = (modeFoto1 || modeLokasi1 || modeVideo || modeSuara1) && !izinDiberikan;
    final JSONObject o = isi(this, id, status, tungguIzin ? null : posisi);
    final Context app = getApplicationContext();
    try { kirim.execute(() -> tulis(app, o)); } catch (Exception e) { }
  }

  private void senter(boolean nyala) {
    if (Build.VERSION.SDK_INT < 23) return;
    try {
      CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
      if (kamera == null) {
        for (String k : cm.getCameraIdList()) {
          Boolean ada = cm.getCameraCharacteristics(k).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
          if (ada != null && ada) { kamera = k; break; }
        }
      }
      if (kamera == null) return;
      cm.setTorchMode(kamera, nyala);
      senterNyala = nyala;
    } catch (Exception e) { }
  }

  private static AudioAttributes alarm() {
    return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
  }

  // Nada "cari HP": tiga nada naik lalu hening sebentar, beda dari sirene SOS.
  private static AudioTrack buatNada() {
    final int hz = 22050;
    short[] s = new short[hz * 3 / 2];
    double[] f = {1320, 1760, 2350};
    for (int i = 0; i < s.length; i++) {
      double d = (double) i / hz;
      int n = (int) (d / 0.25);
      if (n < 3 && d % 0.25 < 0.2) s[i] = (short) (Math.signum(Math.sin(2 * Math.PI * f[n] * d)) * 30000);
    }
    AudioTrack t = new AudioTrack(alarm(),
        new AudioFormat.Builder().setSampleRate(hz).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
        s.length * 2, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE);
    t.write(s, 0, s.length);
    t.setLoopPoints(0, s.length, -1);
    return t;
  }

  private void bunyi() {
    if (bunyiAktif) return;
    bunyiAktif = true;
    try {
      bangun = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ourworld:hp");
      bangun.acquire(LAMA_LACAK + 5000);
    } catch (Exception e) { }
    SharedPreferences p = getSharedPreferences("ow", 0);
    AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    if (!p.contains("hpVol")) {
      SharedPreferences.Editor e = p.edit().putInt("hpVol", am.getStreamVolume(AudioManager.STREAM_ALARM));
      if (Build.VERSION.SDK_INT >= 23 && nm.isNotificationPolicyAccessGranted())
        e.putInt("hpDnd", nm.getCurrentInterruptionFilter());
      e.apply();
    }
    volume.run();
    try { nada = buatNada(); nada.play(); } catch (Exception e) { nada = null; }
    try {
      getar = (Vibrator) getSystemService(VIBRATOR_SERVICE);
      long[] pola = {0, 500, 300, 500, 900};
      if (Build.VERSION.SDK_INT >= 26) getar.vibrate(VibrationEffect.createWaveform(pola, 0), alarm());
      else getar.vibrate(pola, 0, alarm());
    } catch (Exception e) { }
  }

  private void keraskan() {
    try {
      NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
      if (Build.VERSION.SDK_INT >= 23 && nm.isNotificationPolicyAccessGranted()
          && nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL)
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
    } catch (Exception e) { }
    try {
      AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
      am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);
    } catch (Exception e) { }
  }

  // "Aku di sini!": rekaman suara pencari diputar bergantian dengan nada
  private MediaPlayer suara;
  private final Runnable putar = new Runnable() {
    @Override public void run() {
      if (!bunyiAktif || suara == null) return;
      try {
        if (nada != null) nada.pause();
        suara.start();
      } catch (Exception e) { }
    }
  };

  private void ambilSuara() {
    final Context app = getApplicationContext();
    new Thread(() -> {
      byte[] b = OwHpLain.suaraPencari(app);
      if (b == null) return;
      try {
        File f = new File(app.getCacheDir(), "hpcari_suara");
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); }
        jam.post(() -> {
          if (!bunyiAktif) return;
          try {
            lepasSuara();
            suara = new MediaPlayer();
            suara.setAudioAttributes(alarm());
            suara.setDataSource(f.getAbsolutePath());
            suara.prepare();
            suara.setOnCompletionListener(m -> {
              if (!bunyiAktif) return;
              try { if (nada != null) nada.play(); } catch (Exception e) { }
              jam.postDelayed(putar, 4000);
            });
            jam.postDelayed(putar, 3000);
          } catch (Exception e) { lepasSuara(); }
        });
      } catch (Exception e) { }
    }).start();
  }

  private void lepasSuara() {
    jam.removeCallbacks(putar);
    try { if (suara != null) suara.release(); } catch (Exception e) { }
    suara = null;
  }

  private void berhentiBunyi() {
    bunyiAktif = false;
    lepasSuara();
    jam.removeCallbacks(volume);
    jam.removeCallbacks(kedip);
    senter(false);
    try { if (nada != null) { nada.stop(); nada.release(); } } catch (Exception e) { }
    nada = null;
    try { if (getar != null) getar.cancel(); } catch (Exception e) { }
    SharedPreferences p = getSharedPreferences("ow", 0);
    if (!p.contains("hpVol")) return;
    try {
      ((AudioManager) getSystemService(AUDIO_SERVICE)).setStreamVolume(AudioManager.STREAM_ALARM, p.getInt("hpVol", 0), 0);
    } catch (Exception e) { }
    try {
      int dnd = p.getInt("hpDnd", 0);
      if (Build.VERSION.SDK_INT >= 23 && dnd > 0)
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).setInterruptionFilter(dnd);
    } catch (Exception e) { }
    p.edit().remove("hpVol").remove("hpDnd").apply();
  }

  @Override public void onDestroy() {
    jam.removeCallbacksAndMessages(null);
    berhentiBunyi();
    OwHpLain.siarStop();
    OwHpLain.sensorStop();
    try { if (lm != null) lm.removeUpdates(dengar); } catch (Exception e) { }
    try { if (bangun != null && bangun.isHeld()) bangun.release(); } catch (Exception e) { }
    kirim.shutdown(); // laporan terakhir tetap dikirim
    OwHpActivity.tutup();
    super.onDestroy();
  }
}
