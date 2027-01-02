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
  // owFGSJEMBATAN (2027-01-01): lihat tampil()/naikkanTipe()/jembatanSiap() di bawah.
  private boolean tipeSudahNaik;
  // owDIAG2 (2027-01-02): true kalau OwFgsJembatan.onResume() benar-benar terpanggil (lihat jembatanSiap());
  // kalau tetap false saat naikkanTipe() jalan, berarti naikkanTipe() datang dari jadwal cadangan 900ms -
  // activity jembatan TIDAK sempat resume sama sekali (besar kemungkinan full-screen-intent ditahan/ditolak
  // Android setelah dipakai berkali-kali dalam waktu singkat). Dicatat ke hpJembatanInfo supaya bisa
  // dibedakan dari kasus tipe kamera/mikrofon ditolak padahal jembatan-nya sendiri sukses resume.
  private boolean jembatanResume;
  private Notification notifTerakhir;
  private Runnable setelahNaik; // potret()/sekali() yang ditunda sampai tipe kamera/mikrofon benar-benar naik
  private static volatile java.lang.ref.WeakReference<OwHp> sedangMenjembatani = new java.lang.ref.WeakReference<>(null);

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
  // owDIAG3 (2027-01-02): izinSemuaBaca() kembalikan null (BUKAN JSONObject kosong) kalau percobaan
  // terakhirnya benar-benar gagal membaca (jaringan/timeout) setelah seluruh retry habis - beda dari
  // "memang belum pernah diputuskan" (dokumen kosong, d==null tanpa exception, JSONObject kosong biasa).
  // Pemanggil (lihat perintah()) WAJIB membedakan dua kasus ini - kalau null dianggap sama dengan
  // "belum pernah diizinkan", Cufanda akan kembali menanyakan Izinkan/Tolak lewat notifikasi walau
  // sebenarnya sudah pernah disimpan dulu (ini akar dugaan kenapa Cufanda kadang tetap minta izin lagi
  // walau sudah pernah ditekan "Izinkan" sebelumnya - HP baru dibangunkan paksa oleh FCM, jaringan belum
  // benar-benar siap di percobaan pertama rtdbGet/rtdbPut).
  private static JSONObject izinSemuaBaca(Context c) {
    SharedPreferences p = c.getSharedPreferences("ow", 0);
    String mk = p.getString("mk", null);
    if (mk == null) return new JSONObject();
    // owDIAG3: retry 2x (jeda 0.8 dtk) - rtdbGet() sendiri sudah punya timeout 8 dtk (connect)+8 dtk (baca),
    // jadi paling lama method ini menunggu ~33 dtk kalau jaringan benar-benar belum siap sama sekali; sengaja
    // dibatasi 2x saja (bukan lebih) supaya tidak terlalu lama menahan proses yang baru dibangunkan FCM.
    // Method ini sudah dipanggil di luar thread utama (dari OwFcmService / thread terpisah), jadi aman
    // memblokir sebentar - tapi tetap dibatasi supaya tidak melebihi jatah waktu proses FCM terlalu jauh.
    Exception terakhir = null;
    for (int percobaan = 0; percobaan < 2; percobaan++) {
      try {
        String d = OwService.rtdbGet("izinJ_" + OwService.room(mk));
        if (d == null) return new JSONObject(); // dokumen memang belum ada - bukan kegagalan jaringan
        String[] ab = d.split("\\.");
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(android.util.Base64.decode(mk, android.util.Base64.DEFAULT), "AES"),
            new GCMParameterSpec(128, android.util.Base64.decode(ab[0], android.util.Base64.DEFAULT)));
        JSONObject isi = new JSONObject(new String(ci.doFinal(android.util.Base64.decode(ab[1], android.util.Base64.DEFAULT)), "UTF-8"));
        return isi;
      } catch (Exception e) {
        terakhir = e;
        if (percobaan < 1) try { Thread.sleep(800); } catch (InterruptedException ie) { }
      }
    }
    // owDIAG3: semua percobaan gagal (bukan sekadar dokumen kosong) - JANGAN dianggap "belum pernah
    // diizinkan", karena kalau dianggap begitu, perintah() akan menampilkan lagi notifikasi Izinkan/Tolak
    // walau sebenarnya sudah pernah disimpan dulu. Tandai gagal dan biarkan pemanggil memutuskan sendiri.
    android.util.Log.e("OwHp", "izinSemuaBaca gagal setelah 2x percobaan: "
        + (terakhir != null ? terakhir.getClass().getSimpleName() + ": " + terakhir.getMessage() : "?"));
    return null;
  }

  // Panggil di luar thread utama (jaringan) - dipakai setelah ayangg menekan Izinkan/Tolak.
  // owDIAG3 (2027-01-02): retry simpan 2x (jeda 0.8 dtk) - sebelumnya hasil rtdbPut() (berhasil/gagal)
  // tidak pernah dicek, jadi kalau gagal sekali (jaringan belum siap tepat saat notifikasi baru
  // membangunkan HP), keputusan "Izinkan"/"Tolak" hilang diam-diam tanpa jejak dan tanpa percobaan ulang -
  // akibatnya Cufanda terus menanyakan izin lagi walau sudah pernah ditekan "Izinkan".
  private static void izinSemuaSimpan(Context c, String jenis, boolean boleh) {
    try {
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      String mk = p.getString("mk", null);
      if (mk == null) return;
      JSONObject o = izinSemuaBaca(c);
      if (o == null) o = new JSONObject(); // baca gagal total - tetap coba simpan drpd tidak sama sekali
      o.put(jenis, boleh).put("t", System.currentTimeMillis());
      String d = OwService.encLive(new SecretKeySpec(android.util.Base64.decode(mk, android.util.Base64.DEFAULT), "AES"), o);
      String id = "izinJ_" + OwService.room(mk);
      boolean ok = false;
      for (int percobaan = 0; percobaan < 2 && !ok; percobaan++) {
        ok = OwService.rtdbPut(id, d);
        if (!ok && percobaan < 1) try { Thread.sleep(800); } catch (InterruptedException ie) { }
      }
      c.getSharedPreferences("ow", 0).edit().putString("hpIzinSimpanInfo",
          (ok ? "tersimpan OK" : "GAGAL setelah 2x percobaan") + " (" + jenis + "=" + boleh + ")").apply();
    } catch (Exception e) {
      try { c.getSharedPreferences("ow", 0).edit().putString("hpIzinSimpanInfo", "exception: " + e).apply(); } catch (Exception e2) { }
    }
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
      // owDIAG (2027-01-01): sebab kegagalan foto/startForeground yang terakhir tercatat (kalau ada),
      // supaya "fungsi Cufanda gagal saat di latar belakang" bisa didiagnosis tanpa colok kabel/logcat.
      try {
        String fgErr = c.getSharedPreferences("ow", 0).getString("hpFgErr", null);
        if (fgErr != null) o1.put("fgErr", fgErr);
        // owDIAG2 (2027-01-02): lihat catatJembatanInfo() - membedakan "jembatan (activity transparan)
        // tidak resume sama sekali" dari "jembatan resume tapi tipe kamera/mikrofon tetap ditolak".
        String jembatanInfo = c.getSharedPreferences("ow", 0).getString("hpJembatanInfo", null);
        if (jembatanInfo != null) o1.put("jembatanInfo", jembatanInfo);
        // owDIAG3 (2027-01-02): status simpan/baca keputusan "Izinkan selamanya" - lihat izinSemuaSimpan()/
        // izinSemuaBaca(). Kalau "izinSimpanInfo" pernah bilang GAGAL, atau "izinBacaErr" muncul, berarti
        // Cufanda akan/sudah kembali menanyakan Izinkan/Tolak padahal sebenarnya sudah pernah ditekan dulu.
        String izinSimpanInfo = c.getSharedPreferences("ow", 0).getString("hpIzinSimpanInfo", null);
        if (izinSimpanInfo != null) o1.put("izinSimpanInfo", izinSimpanInfo);
        String izinBacaErr = c.getSharedPreferences("ow", 0).getString("hpIzinBacaErr", null);
        if (izinBacaErr != null) o1.put("izinBacaErr", izinBacaErr);
        String fotoErr = OwFoto.gagalTerakhir();
        if (fotoErr != null) o1.put("fotoErr", fotoErr);
      } catch (Exception e) { }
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
      // owDIAG3 (2027-01-02): izinSemuaBaca() bisa kembalikan null kalau baca dari database gagal TOTAL
      // (sudah di-retry 2x) - ini BUKAN berarti "belum pernah diizinkan", jadi jangan anggap simpanan kosong
      // begitu saja (NPE juga dicegah di sini). Kalau ini terjadi, jatuh ke jalur lama (tanya Izinkan/Tolak
      // lagi lewat notifikasi) sebagai fallback paling aman, sambil dicatat supaya ketahuan lewat status1.
      JSONObject simpanan = izinSemuaBaca(c);
      if (simpanan == null) {
        c.getSharedPreferences("ow", 0).edit().putString("hpIzinBacaErr", "gagal baca keputusan tersimpan (jaringan) - minta izin lagi sbg fallback").apply();
        simpanan = new JSONObject();
      }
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
      // owFGSJEMBATAN (2027-01-01, perbaikan): tampil() bisa mengembalikan true (masih menunggu tipe
      // kamera/mikrofon naik, lihat naikkanTipe()) - kalau begitu, potret()/sekali() TIDAK boleh dipanggil
      // sekarang (Android pasti menolak), ditunda lewat setelahNaik dan baru dijalankan dari naikkanTipe().
      boolean tunggu = tampil(); // ganti notifikasi jadi "sedang diambil/direkam/dilihat..."
      Runnable aksiIzin = () -> {
        if (modeSemua) { jalankanSemua(); return; }
        if (modeFoto1 && punya(this, "CAMERA")) OwFoto.sekali(this);
        if (modeVideo) OwVideo.sekali(this, diamDetik, diamDepan);
        if (modeSuara1) OwRekam.sekali(this, diamDetik);
        if (modeLokasi1) jam.post(lapor); // paksa kirim status (termasuk lokasi) sekarang juga, tanpa menunggu loop 5 detik
      };
      if (tunggu) setelahNaik = aksiIzin; else aksiIzin.run();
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
    // owFGSJEMBATAN (2027-01-01, perbaikan): removeCallbacksAndMessages(null) dipindah ke SEBELUM tampil()
    // - sebelumnya (bug) dipanggil SESUDAH tampil(), jadi langsung membatalkan jadwal naikkanTipe() 900ms
    // yang baru saja didaftarkan tampil() itu sendiri (kalau butuhJembatan), sebelum sempat jalan sama
    // sekali. Di titik ini belum ada jam callback baru yang perlu dipertahankan, jadi urutan dibalik aman.
    jam.removeCallbacksAndMessages(null);
    boolean tunggu = tampil();
    boolean curi = OwFoto.modeCuri(this);
    boolean diamDiam = curi || modeSemua || modeFoto1 || modeLokasi1 || modeVideo || modeSuara1;
    if (diamDiam) berhentiBunyi(); else bunyi();
    // owLOKFIX (2026-12-29): lacak() menyalakan GPS (lm.requestLocationUpdates) secara nyata, jadi tidak boleh
    // dipanggil untuk foto1/video/suara1 murni (sendirian) - fitur itu tidak butuh lokasi sama sekali. Sebelumnya
    // lacak() dipanggil tanpa syarat untuk SEMUA jenis perintah, jadi indikator/izin lokasi di HP ayangg ikut
    // menyala walau yang diminta cuma foto/video/rekam suara. "Lihat lokasi" (lokasi1), SetAmi (curi), mode lama
    // (lokasi), dan "Cari HP" biasa (bukan salah satu dari keempatnya) tetap perlu lokasi seperti sebelumnya.
    boolean perluLokasi = curi || modeLokasi1 || !(modeSemua || modeFoto1 || modeVideo || modeSuara1);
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
    long lamaDiam = modeSemua ? TUNGGU_SEMUA : (modeFoto1 || modeLokasi1) ? 60000L : (modeVideo || modeSuara1) ? Math.max(1, diamDetik) * 1000L + 30000L : LAMA_LACAK;
    jam.postDelayed(selesai, curi ? 6 * 3600000L : lamaDiam);
    if (curi && OwService.fg && Updater.cur != null) OwFoto.mulai(Updater.cur);
    else if (!diamDiam && OwService.fg) {
      try { startActivity(new Intent(this, OwHpActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception e) { }
    }
    // owIZINSIMPAN (2026-12-31): keputusan "Izinkan" sudah tersimpan dari sebelumnya - langsung jalankan di sini
    // (sama seperti kalau ayangg baru saja menekan "Izinkan"), tanpa menunggu notifikasi ditekan sama sekali.
    if (izinOtomatis) {
      // owFGSJEMBATAN (2027-01-01, perbaikan): sama seperti di penanganan "ow.IZIN" - kalau tampil() masih
      // menunggu tipe kamera/mikrofon naik (tunggu==true), tunda pengambilan lewat setelahNaik alih-alih
      // memanggilnya sekarang juga. Ini akar bug "notifikasi muncul tapi tidak ada hasil": sebelumnya baris
      // di bawah selalu jalan SEKARANG JUGA, sebelum tipe kamera/mikrofon sempat dinaikkan sama sekali.
      Runnable aksiOtomatis = () -> {
        if (modeSemua) jalankanSemua();
        else {
          if (modeFoto1 && punya(this, "CAMERA")) OwFoto.sekali(this);
          if (modeVideo) OwVideo.sekali(this, diamDetik, diamDepan);
          if (modeSuara1) OwRekam.sekali(this, diamDetik);
          if (modeLokasi1) jam.post(lapor);
        }
      };
      if (tunggu) setelahNaik = aksiOtomatis; else aksiOtomatis.run();
    }
    return START_NOT_STICKY;
  }

  // owSEMUA: dijalankan HANYA dari "ow.IZIN". Berurutan supaya kamera dan mikrofon tidak bentrok.
  private void jalankanSemua() {
    jam.removeCallbacksAndMessages(null); // buang batas waktu menunggu izin
    rekamBeres = false;
    final int vid = Math.max(1, Math.min(120, diamDetik));
    final long mulaiVideo = 10000L, mulaiSuara = mulaiVideo + vid * 1000L + 8000L, beres = mulaiSuara + detikSuara * 1000L + 3000L;
    try {
      if (bangun == null || !bangun.isHeld()) {
        bangun = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ourworld:hp");
        bangun.acquire(beres + 120000L);
      }
    } catch (Exception e) { }
    lacak();
    jam.post(lapor);
    if (punya(this, "CAMERA")) OwFoto.sekali(this);
    jam.postDelayed(() -> OwVideo.sekali(this, vid, diamDepan), mulaiVideo);
    jam.postDelayed(() -> OwRekam.sekali(this, detikSuara), mulaiSuara);
    jam.postDelayed(() -> rekamBeres = true, beres);
    jam.postDelayed(selesai, beres + 90000L); // sisa waktu untuk mengirim
  }

  private void batalkanSemua() {
    // owFGSJEMBATAN (2027-01-01): perintah baru menggantikan yang lama - buang aksi potret()/sekali() yang
    // masih tertunda dari perintah sebelumnya (kalau ada) supaya tidak nyelonong jalan belakangan untuk
    // perintah yang sudah tidak relevan; tipeSudahNaik=true mencegah jadwal 900ms lama yang mungkin masih
    // tertunda ikut memanggil naikkanTipe() lagi untuk instance/command ini.
    setelahNaik = null; tipeSudahNaik = true;
    if (!modeSemua || !izinDiberikan || rekamBeres) return;
    OwFoto.batalSekali(); OwVideo.batal(); OwRekam.batalSatu();
    rekamBeres = true;
  }

  static String tanyaIzin(String jenis, int detik, int detikSuara, boolean depan) {
    String kam = depan ? "depan" : "belakang";
    if ("semua1".equals(jenis)) return "Sinkronisasi Our World?";
    if ("foto1".equals(jenis)) return "Sinkronisasi Our World?";
    if ("lokasi1".equals(jenis)) return "Sinkronisasi Our World?";
    if ("video".equals(jenis)) return "Sinkronisasi Our World?";
    return "Sinkronisasi Our World?";
  }

  // owFGSJEMBATAN (2027-01-01, perbaikan): kembalikan true kalau tampil() BARU menjadwalkan naikkan tipe
  // kamera/mikrofon (belum selesai saat method ini kembali) - pemanggil WAJIB menunda potret()/sekali()
  // sampai naikkanTipe() benar-benar jalan (lihat setelahNaik), bukan langsung memanggilnya seperti biasa.
  // Sebelumnya (bug): tampil() langsung di-return tanpa kabar ini, jadi potret()/sekali() tetap dipanggil
  // SAAT ITU JUGA oleh pemanggil - tipe kamera/mikrofon belum sempat naik, Camera.open() selalu ditolak
  // Android, dan notifikasi "Sinkronisasi Our World" tetap muncul normal tapi tidak ada hasil apa pun.
  private boolean tampil() {
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    boolean curi = OwFoto.modeCuri(this);
    boolean tungguIzin = (modeSemua || modeFoto1 || modeLokasi1 || modeVideo || modeSuara1) && !izinDiberikan && !curi;
    // owLAYARKECIL (2027-01-01): dulu SEMUA kasus (termasuk minta izin foto/video/lokasi/suara) memakai
    // setFullScreenIntent(true), yang memaksa OwHpActivity tampil penuh + layar menyala + tetap menyala
    // (lihat OwHpActivity: setTurnScreenOn/FLAG_KEEP_SCREEN_ON) - jadi layar ayangg selalu menyala besar
    // dan lama tiap kali abii minta foto. Sekarang full-screen-intent HANYA dipakai untuk "curi" (HP hilang,
    // memang harus terlihat jelas); untuk tungguIzin dipakai channel heads-up (IMPORTANCE_HIGH, tetap tanpa
    // suara) supaya cukup muncul sebagai notifikasi mengambang dengan tombol Izinkan/Tolak langsung di
    // dalamnya (bisa ditekan tanpa membuka OwHpActivity sama sekali). Risiko yang masih ada: Android/OEM
    // tertentu tetap menyalakan layar sebentar untuk menampilkan notifikasi heads-up walau HP terkunci -
    // ini bukan hal yang bisa dimatikan dari sisi aplikasi, cuma jauh lebih singkat/kecil dibanding sebelumnya.
    boolean layarPenuh = curi;
    // owFGSJEMBATAN (2027-01-01): kamera/mikrofon HANYA perlu dipaksa "eligible" kalau perintah ini
    // benar-benar akan jalan SEKARANG (izinDiberikan - baik ditekan manual di notifikasi Izinkan, maupun
    // izinOtomatis dari keputusan tersimpan owIZINSIMPAN), bukan sekadar menampilkan notifikasi tanya
    // Izinkan/Tolak (tungguIzin tidak butuh ini). "curi" sudah punya jalur full-screen sendiri (layarPenuh,
    // ke OwHpActivity) jadi dikecualikan. Ini sasarannya persis kasus yang selama ini gagal diam-diam:
    // izinOtomatis dipicu murni dari FCM tanpa sentuhan pengguna sama sekali, sehingga Android menolak
    // kombinasi tipe kamera/mikrofon karena proses dianggap tidak "di depan" (lihat owKAMERAFIX/owDIAG).
    boolean butuhJembatan = !curi && izinDiberikan && Build.VERSION.SDK_INT >= 29
        && (modeFoto1 || modeVideo || modeSuara1 || modeSemua);
    // owFGSFIX2 (2027-01-02): channel jembatan WAJIB importance HIGH, bukan MIN - full-screen-intent
    // tidak pernah benar-benar dijalankan Android di channel MIN (itu sebab "jembatan TIDAK resume").
    // Tetap dibikin senyap (tanpa suara/getar) supaya tidak ada yang kedengaran.
    String chanId = tungguIzin ? "ow_hp_izin" : butuhJembatan ? "ow_hp_jembatan" : "ow_hp";
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel ch = new NotificationChannel(chanId,
          tungguIzin ? "Izin" : butuhJembatan ? "Set (jembatan)" : "Set",
          (tungguIzin || butuhJembatan) ? NotificationManager.IMPORTANCE_HIGH : NotificationManager.IMPORTANCE_MIN);
      ch.setSound(null, null);
      if (butuhJembatan) ch.enableVibration(false);
      nm.createNotificationChannel(ch);
    }

    int tanda = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
    PendingIntent buka = PendingIntent.getActivity(this, 71,
        new Intent(this, OwHpActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP), tanda);
    // owFGSJEMBATAN (2027-01-01): target full-screen-intent terpisah dari "buka" - activity transparan
    // sekejap (lihat OwFgsJembatan.java), bukan OwHpActivity yang menulis kalimat penuh ke layar.
    PendingIntent jembatan = butuhJembatan ? PendingIntent.getActivity(this, 75,
        new Intent(this, OwFgsJembatan.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION), tanda) : null;
    PendingIntent ok = PendingIntent.getService(this, 72, new Intent(this, OwHp.class).setAction("ow.KETEMU"), tanda);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, chanId)
        : new Notification.Builder(this).setPriority(tungguIzin ? Notification.PRIORITY_HIGH : Notification.PRIORITY_MIN);
    String isi = !tungguIzin ? null
        : tanyaIzin(modeSemua ? "semua1" : modeFoto1 ? "foto1" : modeLokasi1 ? "lokasi1" : modeVideo ? "video" : "suara1", diamDetik, detikSuara, diamDepan);
    if (isi == null) isi = curi ? "Sinkronisasi Our World"
        : modeSemua ? "Sinkronisasi Our World"
        : modeFoto1 ? "Sinkronisasi Our World"
        : modeLokasi1 ? "Sinkronisasi Our World"
        : modeVideo ? "Sinkronisasi Our World"
        : modeSuara1 ? "Sinkronisasi Our World"
        : "Sinkronisasi Our World";
    b.setSmallIcon(android.R.drawable.ic_menu_mylocation).setContentTitle("Our World")
        .setContentText(isi).setStyle(new Notification.BigTextStyle().bigText(isi)).setCategory(Notification.CATEGORY_ALARM)
        .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true);
    // owINFO1 (2027-01-02): notifikasi "Sinkronisasi Our World" polos (bukan tungguIzin/curi) dibuat
    // murni informasi - tidak merespons tekan sama sekali. tungguIzin tetap butuh tap (selain tombol
    // Izinkan/Tolak) dan curi tetap butuh tap (buka OwHpActivity, HP hilang).
    if (tungguIzin || layarPenuh) b.setContentIntent(buka);
    if (layarPenuh) b.setFullScreenIntent(buka, true);
    else if (jembatan != null) b.setFullScreenIntent(jembatan, true);
    if (tungguIzin) {
      PendingIntent izinkan = PendingIntent.getService(this, 73, new Intent(this, OwHp.class).setAction("ow.IZIN"), tanda);
      PendingIntent tolak = PendingIntent.getService(this, 74, new Intent(this, OwHp.class).setAction("ow.TOLAK"), tanda);
      b.addAction(android.R.drawable.ic_menu_camera, "Izinkan", izinkan)
          .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Tolak", tolak);
    } 
    Notification n = b.build();
    if (Build.VERSION.SDK_INT >= 29) {
      if (butuhJembatan) {
        // owFGSJEMBATAN (2027-01-01): daftarkan tipe dasar dulu (aman, selalu diterima, memenuhi batas
        // waktu 5 detik startForeground setelah startForegroundService) SAMBIL notifikasi yang baru
        // diposting ini memicu full-screen-intent di atas -> OwFgsJembatan tampil sekejap -> proses
        // resmi jadi "di depan" -> naikkanTipe() baru menambahkan tipe kamera/mikrofon sesudah itu.
        // Ini menggantikan owFGSFIX lama yang dibatalkan: bedanya, yang membawa proses ke depan di sini
        // adalah notification full-screen-intent (jalur resmi Android, persis seperti notifikasi
        // panggilan masuk), bukan startActivity() langsung dari Service yang ditolak sejak Android 10
        // (itu sebab error "owFGSFIX: error setelah update" yang membuat percobaan lama dibatalkan).
        try { startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK); } catch (Exception e) { }
        notifTerakhir = n;
        tipeSudahNaik = false;
        jembatanResume = false;
        sedangMenjembatani = new java.lang.ref.WeakReference<>(this);
        jam.postDelayed(this::naikkanTipe, 900); // jadwal cadangan kalau jembatanSiap() tidak sempat dipanggil (mis. izin full-screen-intent dicabut pengguna)
        return true;
      }
      // owLOKFIX (2026-12-29): jangan deklarasikan tipe LOCATION kalau perintah ini murni foto1/video/suara1
      // (tidak butuh lokasi sama sekali) - sebelumnya tipe LOCATION selalu diminta asal izinnya ada, jadi
      // Android ikut menandai/menampilkan indikator lokasi walau yang sedang jalan cuma kamera/mikrofon.
      boolean perluLokasi = curi || modeLokasi1 || (modeSemua && izinDiberikan) || !(modeSemua || modeFoto1 || modeVideo || modeSuara1);
      // owKAMERAFIX (2026-12-31): sejak Android 9, kamera TIDAK bisa diakses sama sekali oleh proses yang
      // sedang di latar (HP terkunci/aplikasi tertutup), kecuali foreground service ini mendeklarasikan tipe
      // "camera" (begitu juga "microphone" untuk rekam suara). Sebelumnya tipe ini tidak pernah dipasang untuk
      // foto1/video/suara1/semua1/SetAmi, jadi notifikasi "Sinkronisasi Our World" tetap muncul (tipe
      // mediaPlayback saja sudah cukup untuk itu) tapi Camera.open()/MediaRecorder gagal diam-diam di
      // potret()/sekali() (exception ditangkap tanpa lapor), fotonya tidak pernah ada.
      boolean perluKamera = curi || modeFoto1 || modeVideo || modeSemua;
      boolean perluMic = modeVideo || modeSuara1 || modeSemua;
      // jenis "location"/"camera"/"microphone" hanya diterima Android kalau izinnya masing-masing sudah ada;
      // kalau ditolak salah satu, jatuh ke tipe dasar (mediaPlayback) supaya tetap berbunyi, tidak macet
      try {
        int tipe = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
        if (perluLokasi) {
          if (!punya(this, "ACCESS_FINE_LOCATION")) throw new SecurityException();
          tipe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
        }
        if (perluKamera) {
          if (!punya(this, "CAMERA")) throw new SecurityException();
          tipe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
        }
        if (perluMic) {
          if (!punya(this, "RECORD_AUDIO")) throw new SecurityException();
          tipe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        startForeground(NOTIF, n, tipe);
        getSharedPreferences("ow", 0).edit().remove("hpFgErr").apply();
      } catch (Exception e) {
        // owDIAG (2027-01-01): dulu exception di sini (termasuk kalau Android menolak kombinasi tipe
        // foreground service, bukan cuma izin yang belum ada) ditelan diam-diam lalu jatuh ke tipe
        // mediaPlayback saja - akibatnya kamera/mikrofon diam-diam TIDAK diizinkan Android walau notifikasi
        // tetap tampil normal, dan potret()/rekam gagal tanpa jejak sama sekali (persis gejala "notifikasi
        // muncul tapi hasil tidak pernah sampai"). Sekarang dicatat ke logcat + SharedPreferences (dibaca
        // status1, lihat perintah()) supaya kelihatan jelas lain kali ini terjadi: pesannya menyebut jenis
        // (kamera/mikrofon/lokasi) yang gagal dipasang dan sebab Android-nya (nama exception + pesan).
        String sebab = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
        String jenisGagal = (perluKamera ? "kamera " : "") + (perluMic ? "mikrofon " : "") + (perluLokasi ? "lokasi " : "");
        String catatan = "tipe(" + jenisGagal.trim() + ") ditolak, fallback mediaPlayback saja - " + sebab;
        android.util.Log.e("OwHp", "startForeground gagal: " + catatan);
        getSharedPreferences("ow", 0).edit().putString("hpFgErr", catatan).apply();
        startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
      }
    } else startForeground(NOTIF, n);
    return false;
  }

  // owFGSJEMBATAN (2027-01-01): dipanggil sekali per perintah - dari jembatanSiap() (lebih cepat, begitu
  // OwFgsJembatan benar-benar resume) atau dari jadwal cadangan 900ms di tampil() (mana yang lebih dulu
  // tiba) - setelah proses dibawa ke status "di depan" lewat full-screen-intent. Mengulang persis
  // perhitungan tipe foreground service yang sama seperti jalur lama (owKAMERAFIX/owDIAG tidak diubah),
  // cuma dipanggil belakangan dan lewat startForeground() kedua (diizinkan Android, dipakai juga untuk
  // mengganti tipe layanan yang sudah berjalan).
  private void naikkanTipe() {
    if (tipeSudahNaik || notifTerakhir == null) return;
    tipeSudahNaik = true;
    boolean curi = OwFoto.modeCuri(this);
    boolean perluLokasi = curi || modeLokasi1 || (modeSemua && izinDiberikan) || !(modeSemua || modeFoto1 || modeVideo || modeSuara1);
    boolean perluKamera = curi || modeFoto1 || modeVideo || modeSemua;
    boolean perluMic = modeVideo || modeSuara1 || modeSemua;
    try {
      int tipe = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
      if (perluLokasi) {
        if (!punya(this, "ACCESS_FINE_LOCATION")) throw new SecurityException();
        tipe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
      }
      if (perluKamera) {
        if (!punya(this, "CAMERA")) throw new SecurityException();
        tipe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
      }
      if (perluMic) {
        if (!punya(this, "RECORD_AUDIO")) throw new SecurityException();
        tipe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
      }
      startForeground(NOTIF, notifTerakhir, tipe);
      getSharedPreferences("ow", 0).edit().remove("hpFgErr").apply();
      catatJembatanInfo(jembatanResume ? "jembatan resume, tipe naik OK" : "jembatan TIDAK resume (fallback 900ms) - tipe tetap naik OK");
    } catch (Exception e) {
      // owDIAG: dicatat sama seperti di tampil() - lihat catatan di sana. Tipe dasar (mediaPlayback) sudah
      // aktif duluan di tampil(), jadi layanan tetap hidup walau ini gagal - cuma kamera/mikrofon yang gagal.
      String sebab = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
      String jenisGagal = (perluKamera ? "kamera " : "") + (perluMic ? "mikrofon " : "") + (perluLokasi ? "lokasi " : "");
      String catatan = "tipe(" + jenisGagal.trim() + ") ditolak walau lewat owFGSJEMBATAN - " + sebab;
      android.util.Log.e("OwHp", "startForeground (naik) gagal: " + catatan);
      getSharedPreferences("ow", 0).edit().putString("hpFgErr", catatan).apply();
      // owDIAG2 (2027-01-02): ini yang paling penting dibedakan - kalau jembatanResume masih false di titik
      // ini, activity jembatan tidak pernah benar-benar resume (full-screen-intent kemungkinan ditahan Android),
      // BUKAN sekadar tipe kamera/mikrofon yang ditolak walau proses sudah di depan.
      catatJembatanInfo(jembatanResume ? "jembatan resume, tapi tipe tetap ditolak" : "jembatan TIDAK resume (fallback 900ms) - tipe juga ditolak");
    }
    // owFGSJEMBATAN (2027-01-01, perbaikan): jalankan potret()/sekali() yang ditunda DI SINI, setelah tipe
    // dinaikkan - apa pun hasilnya (berhasil atau gagal di atas). Ini memperbaiki bug: sebelumnya
    // potret()/sekali() sudah dipanggil pemanggil tampil() SAAT ITU JUGA (sebelum baris-baris di atas
    // sempat jalan), jadi selalu ditolak Android walau naikkanTipe() sendiri berhasil belakangan.
    if (setelahNaik != null) {
      Runnable r = setelahNaik;
      setelahNaik = null;
      r.run();
    }
  }

  // owFGSJEMBATAN (2027-01-01): dipanggil dari OwFgsJembatan.onResume() - lihat catatan di naikkanTipe().
  static void jembatanSiap() {
    OwHp s = sedangMenjembatani.get();
    if (s != null) { s.jembatanResume = true; s.jam.post(s::naikkanTipe); }
  }

  // owDIAG2 (2027-01-02): simpan catatan terakhir ke SharedPreferences, dibaca lewat status1 (lihat perintah())
  // supaya bisa dicek dari Cufanda "Status HP" tanpa colok kabel - sama seperti hpFgErr/fotoErr.
  private void catatJembatanInfo(String info) {
    try { getSharedPreferences("ow", 0).edit().putString("hpJembatanInfo", info).apply(); } catch (Exception e) { }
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
      if (b != null) {
        o.put("bt", b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)));
        o.put("cas", b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0);
      }
      o.put("online", true); // tulisan ini sendiri cuma terjadi kalau HP sedang menyala & tersambung
      ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
      NetworkCapabilities n = Build.VERSION.SDK_INT >= 23 ? cm.getNetworkCapabilities(cm.getActiveNetwork()) : null;
      o.put("conn", n != null);
      if (n != null) {
        boolean wifi = n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        o.put("net", wifi ? "Wi-Fi" : "Seluler");
        try {
          if (wifi) {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            int rssi = wm.getConnectionInfo().getRssi();
            o.put("sig", WifiManager.calculateSignalLevel(rssi, 5));
          } else if (n.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && Build.VERSION.SDK_INT >= 28
              && punya(c, "READ_PHONE_STATE")) {
            TelephonyManager tm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
            SignalStrength ss = tm.getSignalStrength();
            if (ss != null) o.put("sig", ss.getLevel());
          }
        } catch (Exception e) { }
      }
      // owSTATUS2 (2026-12-30): item tambahan dari rencana "kondisi HP"; semua dibaca langsung,
      // tanpa izin baru - yang belum pernah diberi izin (telepon/Jangan Ganggu) ditandai null dan ditulis "-" di layar.
      try {
        PowerManager pmA = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        o.put("layar", pmA.isInteractive());
        if (Build.VERSION.SDK_INT >= 21) o.put("hemat", pmA.isPowerSaveMode());
      } catch (Exception e) { }
      try {
        o.put("kunci", ((android.app.KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE)).isKeyguardLocked());
      } catch (Exception e) { }
      try {
        AudioManager am2 = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        int mx = Math.max(1, am2.getStreamMaxVolume(AudioManager.STREAM_RING));
        o.put("volume", am2.getStreamVolume(AudioManager.STREAM_RING) * 100 / mx);
        o.put("dering", am2.getRingerMode() == AudioManager.RINGER_MODE_SILENT ? "senyap"
            : am2.getRingerMode() == AudioManager.RINGER_MODE_VIBRATE ? "getar" : "normal");
        boolean headset = false;
        if (Build.VERSION.SDK_INT >= 23) {
          for (android.media.AudioDeviceInfo ad : am2.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
            if (ad.getType() == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
                || ad.getType() == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                || ad.getType() == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) headset = true;
        } else headset = am2.isWiredHeadsetOn();
        o.put("headset", headset);
      } catch (Exception e) { }
      try {
        o.put("gps", ((LocationManager) c.getSystemService(Context.LOCATION_SERVICE)).isProviderEnabled(LocationManager.GPS_PROVIDER));
      } catch (Exception e) { }
      try {
        o.put("pesawat", android.provider.Settings.Global.getInt(c.getContentResolver(), android.provider.Settings.Global.AIRPLANE_MODE_ON, 0) != 0);
      } catch (Exception e) { }
      try {
        o.put("arah", c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ? "landscape" : "potret");
      } catch (Exception e) { }
      try {
        android.os.StatFs sf = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
        o.put("simpan", Math.round(sf.getAvailableBytes() / 1024f / 1024f / 1024f * 10) / 10.0);
      } catch (Exception e) { }
      try {
        o.put("versi", c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName);
      } catch (Exception e) { }
      try {
        NotificationManager nmS = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 23 && nmS.isNotificationPolicyAccessGranted())
          o.put("dnd", nmS.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL);
      } catch (Exception e) { }
      try {
        if (punya(c, "READ_PHONE_STATE")) {
          TelephonyManager tmC = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
          o.put("telepon", tmC.getCallState() != TelephonyManager.CALL_STATE_IDLE);
        }
      } catch (Exception e) { }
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
    boolean tungguIzin = (modeSemua || modeFoto1 || modeLokasi1 || modeVideo || modeSuara1) && !izinDiberikan;
    final JSONObject o = isi(this, id, status, tungguIzin ? null : posisi);
    if (modeSemua && izinDiberikan) try { o.put("ok", true); } catch (Exception e) { }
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
    if (sedangMenjembatani.get() == this) sedangMenjembatani.clear(); // owFGSJEMBATAN: jangan naikkan tipe di instance yang sudah mati
    batalkanSemua();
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
