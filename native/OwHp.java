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
import android.net.wifi.WifiManager;
import android.telephony.SignalStrength;
import android.telephony.TelephonyManager;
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
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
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
  // owSEMUA (2026-12-29): satu permintaan untuk lokasi + foto + video + suara, satu kali Izinkan/Tolak
  private boolean modeSemua, rekamBeres;
  private int detikSuara;
  private static final long TUNGGU_SEMUA = 180000;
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
      boolean curiSkrg = OwFoto.modeCuri(OwHp.this);
      laporkan(curiSkrg ? "curi" : modeSemua ? "semua1" : modeLokasi1 ? "lokasi1" : modeFoto1 ? "foto1" : modeVideo ? "video" : modeSuara1 ? "suara1" : bunyiAktif ? "bunyi" : "diam");
      new Thread(() -> {
        OwFoto.kirimSisa(getApplicationContext()); OwFoto.kirimSatu(getApplicationContext());
        OwRekam.kirimSisa(getApplicationContext()); OwRekam.kirimSatu(getApplicationContext());
        OwVideo.kirimSisa(getApplicationContext());
      }).start();
      jam.postDelayed(this, curiSkrg ? 20000 : 5000);
    }
  };
  private final Runnable diamkan = () -> { berhentiBunyi(); laporkan("diam"); };
  private final Runnable selesai = () -> { laporkan("selesai"); stopSelf(); };

  static boolean boleh(Context c) { return c.getSharedPreferences("ow", 0).getBoolean("hpBoleh", false); }

  // owIZINSIMPAN (2026-12-31): keputusan Izinkan/Tolak foto/video/lokasi/suara/semua disimpan SELAMANYA
  // di database (bukan cuma lokal) - supaya tidak ditanya ulang lagi, dan tetap ada walau APK dipasang ulang
  // (room dihitung dari sandi/mk, jadi sama persis walau aplikasinya diinstal ulang dari nol).
  private static JSONObject izinSemuaBaca(Context c) {
    try {
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      String mk = p.getString("mk", null);
      if (mk == null) return new JSONObject();
      String d = OwService.rtdbGet("izinJ_" + OwService.room(mk));
      if (d == null) return new JSONObject();
      String[] ab = d.split("\\.");
      Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
      ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(android.util.Base64.decode(mk, android.util.Base64.DEFAULT), "AES"),
          new GCMParameterSpec(128, android.util.Base64.decode(ab[0], android.util.Base64.DEFAULT)));
      return new JSONObject(new String(ci.doFinal(android.util.Base64.decode(ab[1], android.util.Base64.DEFAULT)), "UTF-8"));
    } catch (Exception e) { return new JSONObject(); }
  }

  // Panggil di luar thread utama (jaringan) - dipakai setelah ayangg menekan Izinkan/Tolak.
  private static void izinSemuaSimpan(Context c, String jenis, boolean boleh) {
    try {
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      String mk = p.getString("mk", null);
      if (mk == null) return;
      JSONObject o = izinSemuaBaca(c);
      o.put(jenis, boleh).put("t", System.currentTimeMillis());
      OwService.rtdbPut("izinJ_" + OwService.room(mk),
          OwService.encLive(new SecretKeySpec(android.util.Base64.decode(mk, android.util.Base64.DEFAULT), "AES"), o));
    } catch (Exception e) { }
  }

  // "semua1"->"semua", "foto1"->"foto", "lokasi1"->"lokasi", "video"->"video", "suara1"->"suara"
  private static String jenisKey(String aksiAtauJenis) {
    if ("semua1".equals(aksiAtauJenis)) return "semua";
    if ("foto1".equals(aksiAtauJenis)) return "foto";
    if ("lokasi1".equals(aksiAtauJenis)) return "lokasi";
    if ("video".equals(aksiAtauJenis)) return "video";
    if ("suara1".equals(aksiAtauJenis)) return "suara";
    return null;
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
    // Mode diam lama "lokasi" (tanpa izin ayangg) sudah dihapus; perintahnya diabaikan.
    if ("lokasi".equals(aksi)) return;
    // owSTATUS1 (2026-12-30): baterai/jaringan/online - tidak menyentuh kamera/mikrofon/lokasi,
    // jadi langsung dijawab tanpa notifikasi Izinkan/Tolak seperti laporan baterai otomatis.
    if ("status1".equals(aksi)) {
      if (umur > 86400000L) return;
      if (!boleh(c)) { tulis(c, isi(c, id, "belum", null)); return; }
      // owGERAK (2026-12-30): dijalankan di thread FCM/worker (bukan main thread), jadi aman
      // memblokir sebentar (maks 350ms) menunggu sampel akselometer sebelum menjawab.
      JSONObject o1 = isi(c, id, "status1", null);
      double[] gerak = OwGerak.ukur(c, 350);
      if (gerak != null) {
        try {
          o1.put("gerakMaks", Math.round(gerak[0] * 100) / 100.0);
          o1.put("gerakRerata", Math.round(gerak[1] * 100) / 100.0);
          o1.put("gerak", gerak[0] > OwGerak.AMBANG_BERGERAK);
        } catch (Exception e) { }
      }
      tulis(c, o1);
      return;
    }
    boolean semua1 = "semua1".equals(aksi);
    int detikSuara = isi.optInt("detikSuara", 10);
    // owLOKASI1 (2026-12-28): tombol "Lihat lokasi" sekarang minta izin (Izinkan/Tolak) tiap kali ditekan, sama seperti foto1
    boolean lokasi1 = "lokasi1".equals(aksi);
    // owFOTO1 (2026-12-28): tombol 1 klik = 1 foto depan + 1 foto belakang, minta izin dulu. Terpisah dari SetAmi (curi).
    boolean foto1 = "foto1".equals(aksi);
    // owVIDEO/owSUARA1 (2026-12-28): tombol video & rekam suara 1 klik, durasi & kamera (video) dipilih manual, minta izin dulu.
    boolean video = "video".equals(aksi);
    boolean suara1 = "suara1".equals(aksi);
    int detik = isi.optInt("detik", 0);
    boolean depan = isi.optBoolean("depan", false);
    boolean diam4 = curi || semua1 || lokasi1 || foto1 || video || suara1;
    if (umur > 86400000L) return;
    // perintah baru sampai setelah HP ini lama offline: beri tahu pencari
    if (umur > 120000L && boleh(c)) try { OwHpLain.push(c, new JSONObject().put("bb", "online")); } catch (Exception e) { }
    if (!diam4 && umur > 600000L) { if (boleh(c)) simpanBaterai(c); return; }
    if (!boleh(c)) { tulis(c, isi(c, id, "belum", null)); return; }
    // owIZINSIMPAN (2026-12-31): kalau jenis ini sudah pernah diputuskan sebelumnya (tersimpan di database),
    // jangan tanya popup Izinkan/Tolak lagi - langsung jalankan (kalau dulu Izinkan) atau tolak diam-diam
    // (kalau dulu Tolak), apa pun jenisnya (termasuk "Minta semua").
    if (diam4) {
      String jk = jenisKey(semua1 ? "semua1" : foto1 ? "foto1" : lokasi1 ? "lokasi1" : video ? "video" : "suara1");
      JSONObject simpanan = izinSemuaBaca(c);
      if (jk != null && simpanan.has(jk)) {
        if (!simpanan.optBoolean(jk, false)) { tulis(c, isi(c, id, "izin_ditolak", null)); return; } // tolak diam-diam, tanpa popup
        SharedPreferences.Editor e2o = c.getSharedPreferences("ow", 0).edit();
        if (curi) e2o.putLong("hpCuri", id).putLong("hpCuriLog", System.currentTimeMillis()); else e2o.remove("hpCuri");
        e2o.remove("hpLok").apply();
        OwHpLain.kunci(Updater.cur);
        Intent iO = new Intent(c, OwHp.class).putExtra("id", id).putExtra("foto1", foto1).putExtra("lokasi1", lokasi1)
            .putExtra("video", video).putExtra("suara1", suara1).putExtra("detik", detik).putExtra("depan", depan)
            .putExtra("semua1", semua1).putExtra("detikSuara", detikSuara).putExtra("izinOtomatis", true);
        try {
          if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(iO); else c.startService(iO);
        } catch (Exception e) { tulis(c, isi(c, id, "ditolak", null)); }
        return;
      }
    }
    SharedPreferences.Editor e2 = c.getSharedPreferences("ow", 0).edit();
    if (curi) e2.putLong("hpCuri", id).putLong("hpCuriLog", System.currentTimeMillis()); else e2.remove("hpCuri");
    e2.remove("hpLok");
    e2.apply();
    OwHpLain.kunci(Updater.cur);
    Intent i = new Intent(c, OwHp.class).putExtra("id", id).putExtra("foto1", foto1).putExtra("lokasi1", lokasi1)
        .putExtra("video", video).putExtra("suara1", suara1).putExtra("detik", detik).putExtra("depan", depan)
        .putExtra("semua1", semua1).putExtra("detikSuara", detikSuara);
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
      if ("semua1".equals(jenis) && System.currentTimeMillis() - menunggu > TUNGGU_SEMUA + 60000L) return START_NOT_STICKY;
      pIz.edit().putBoolean("hpIzOk", true).apply();
      id = menunggu; izinDiberikan = true;
      modeFoto1 = "foto1".equals(jenis); modeLokasi1 = "lokasi1".equals(jenis);
      modeVideo = "video".equals(jenis); modeSuara1 = "suara1".equals(jenis);
      diamDetik = pIz.getInt("hpIzDetik", 0); diamDepan = pIz.getBoolean("hpIzDepan", false);
      modeSemua = "semua1".equals(jenis); detikSuara = pIz.getInt("hpIzDetikSuara", 10);
      // owIZINSIMPAN (2026-12-31): simpan keputusan "Izinkan" SELAMANYA, supaya jenis ini tidak ditanya lagi
      final String jkIzin = jenisKey(jenis);
      if (jkIzin != null) new Thread(() -> izinSemuaSimpan(getApplicationContext(), jkIzin, true)).start();
      tampil(); // ganti notifikasi jadi "sedang diambil/direkam/dilihat..."
      if (modeSemua) { jalankanSemua(); return START_NOT_STICKY; }
      if (modeFoto1 && punya(this, "CAMERA")) OwFoto.sekali(this);
      if (modeVideo) OwVideo.sekali(this, diamDetik, diamDepan);
      if (modeSuara1) OwRekam.sekali(this, diamDetik);
      if (modeLokasi1) jam.post(lapor); // paksa kirim status (termasuk lokasi) sekarang juga, tanpa menunggu loop 5 detik
      return START_NOT_STICKY;
    }
    // owSEMUA: ayangg menghentikan di tengah jalan -> rekaman yang belum selesai dibuang (lihat onDestroy)
    if ("ow.HENTIKAN".equals(in.getAction())) {
      id = pIz.getLong("hpIzId", id);
      jam.removeCallbacksAndMessages(null);
      laporkan("dihentikan");
      stopSelf();
      return START_NOT_STICKY;
    }
    // owIZIN (2026-12-28): ayangg menekan "Tolak" di notifikasi (foto1/lokasi1/video/suara1) -> batal, abii diberi tahu
    if ("ow.TOLAK".equals(in.getAction())) {
      long menunggu = pIz.getLong("hpIzId", 0);
      String jenisTolak = pIz.getString("hpIzJenis", null);
      if (jenisTolak == null || menunggu == 0) return START_NOT_STICKY;
      pIz.edit().remove("hpIzJenis").remove("hpIzId").remove("hpIzOk").remove("hpIzDetik").remove("hpIzDepan").apply();
      // owIZINSIMPAN (2026-12-31): simpan keputusan "Tolak" SELAMANYA, supaya jenis ini tidak ditanya lagi (langsung ditolak diam-diam)
      final String jkTolak = jenisKey(jenisTolak);
      if (jkTolak != null) new Thread(() -> izinSemuaSimpan(getApplicationContext(), jkTolak, false)).start();
      id = menunggu;
      laporkan("izin_ditolak"); // nama beda dari status "ditolak" (Android menolak foreground service) di bawah, supaya tidak tertukar
      jam.removeCallbacksAndMessages(null);
      stopSelf();
      return START_NOT_STICKY;
    }
    batalkanSemua(); // perintah baru menggantikan yang sedang berjalan
    id = in.getLongExtra("id", 0);
    modeSemua = in.getBooleanExtra("semua1", false);
    detikSuara = Math.max(1, Math.min(1800, in.getIntExtra("detikSuara", 10)));
    modeFoto1 = in.getBooleanExtra("foto1", false); // owFOTO1 (2026-12-28): 1 klik = 1 foto depan + 1 belakang, minta izin dulu
    modeLokasi1 = in.getBooleanExtra("lokasi1", false); // owLOKASI1 (2026-12-28): tombol "Lihat lokasi", minta izin dulu
    // owIZINSIMPAN (2026-12-31): kalau keputusan jenis ini sudah tersimpan (Izinkan) dari sebelumnya, perintah()
    // sudah menitipkan izinOtomatis=true - langsung dianggap sudah di-Izinkan, tidak usah menunggu lagi.
    boolean izinOtomatis = in.getBooleanExtra("izinOtomatis", false);
    izinDiberikan = izinOtomatis; // owIZIN (2026-12-28): perintah baru -> menunggu izin lagi dari awal (kecuali sudah tersimpan)
    // owVIDEO/owSUARA1 (2026-12-28): tombol video & rekam suara 1 klik, durasi & kamera (video) dipilih manual dari HP abii, minta izin dulu
    modeVideo = in.getBooleanExtra("video", false);
    modeSuara1 = in.getBooleanExtra("suara1", false);
    diamDetik = in.getIntExtra("detik", 0);
    diamDepan = in.getBooleanExtra("depan", false);
    if (!izinOtomatis && (modeSemua || modeFoto1 || modeLokasi1 || modeVideo || modeSuara1)) {
      String jenis = modeSemua ? "semua1" : modeFoto1 ? "foto1" : modeLokasi1 ? "lokasi1" : modeVideo ? "video" : "suara1";
      pIz.edit().putString("hpIzJenis", jenis).putLong("hpIzId", id).putBoolean("hpIzOk", false)
          .putInt("hpIzDetik", diamDetik).putBoolean("hpIzDepan", diamDepan).putInt("hpIzDetikSuara", detikSuara).apply();
    } else {
      pIz.edit().remove("hpIzJenis").remove("hpIzId").remove("hpIzOk").remove("hpIzDetik").remove("hpIzDepan").apply();
    }
    tampil();
    jam.removeCallbacksAndMessages(null);
    boolean curi = OwFoto.modeCuri(this);
    boolean diamDiam = curi || modeSemua || modeFoto1 || modeLokasi1 || modeVideo || modeSuara1;