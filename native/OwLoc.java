package com.kita.ourworld;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/**
 * "Brum brum": berbagi lokasi ke pasangan. Hanya jalan kalau pemilik HP menekan Mulai.
 * Selama aktif selalu ada notifikasi dengan tombol Berhenti. Yang disimpan di database hanya posisi
 * terakhir (terenkripsi), dan posisinya dihapus saat berbagi dihentikan.
 */
public class OwLoc extends Service implements LocationListener {
  static volatile boolean aktif = false;
  private static volatile long mulai = 0, sampai = 0; // sampai = 0: sampai dimatikan
  private static volatile Location akhir;
  private static volatile String alasan = "selesai";
  private static final ExecutorService antre = Executors.newSingleThreadExecutor(); // tulisan database berurutan

  private final Handler ui = new Handler(Looper.getMainLooper());
  private LocationManager lm;
  private PowerManager.WakeLock kunci;
  private long terkirim = 0;
  private Location posKirim; // posisi & keadaan yang terakhir dikirim
  private boolean hilangKirim, jalanKirim;

  // Tidak ada posisi baru lebih dari 45 detik = sinyal GPS hilang (bukan berhenti).
  private static boolean hilang(Location l) {
    return (android.os.SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1000000L > 45000;
  }
  private static boolean jalan(Location l) { return l.hasSpeed() && l.getSpeed() * 3.6f > 2; }

  static boolean boleh(Context c) {
    return Build.VERSION.SDK_INT < 23
        || c.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == PackageManager.PERMISSION_GRANTED
        || c.checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION") == PackageManager.PERMISSION_GRANTED;
  }

  static boolean mulaiBagi(Context c, int menit) {
    try {
      if (!boleh(c)) return false;
      Intent in = new Intent(c, OwLoc.class).setAction("ow.MULAI").putExtra("menit", menit);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(in); else c.startService(in);
      return true;
    } catch (Exception e) { return false; }
  }

  static void berhenti(Context c, String why) {
    if (!aktif) return;
    alasan = why;
    try { c.stopService(new Intent(c, OwLoc.class)); } catch (Exception e) { }
  }

  private static final java.util.ArrayList<double[]> jejak = new java.util.ArrayList<>();

  // kecepatan (km/j), baterai (%), dan jejak rute [lat, lng, detik]
  private static void tambahan(Context c, JSONObject o, Location l) throws Exception {
    o.put("v", System.currentTimeMillis() - l.getTime() > 30000 ? 0 : l.hasSpeed() ? Math.round(l.getSpeed() * 3.6f) : -1);
    if (hilang(l)) o.put("g", 0);
    if (c != null && Build.VERSION.SDK_INT >= 21)
      o.put("b", ((android.os.BatteryManager) c.getSystemService(Context.BATTERY_SERVICE))
          .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY));
    org.json.JSONArray a = new org.json.JSONArray();
    synchronized (jejak) {
      for (double[] t : jejak) a.put(new org.json.JSONArray().put(t[0]).put(t[1]).put((long) t[2]));
    }
    o.put("j", a);
    if (c != null) jaringan(c, o);
  }

  // jenis jaringan (n) dan batang sinyal 0-4 (s)
  private static void jaringan(Context c, JSONObject o) {
    if (Build.VERSION.SDK_INT < 23) return;
    try {
      android.net.ConnectivityManager cm = (android.net.ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
      android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
      if (nc == null) return;
      if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) {
        o.put("n", "Wi-Fi");
        if (Build.VERSION.SDK_INT >= 29) {
          int d = nc.getSignalStrength();
          if (d > Integer.MIN_VALUE) o.put("s", d >= -55 ? 4 : d >= -65 ? 3 : d >= -75 ? 2 : 1);
        }
        return;
      }
      o.put("n", "Seluler");
      android.telephony.TelephonyManager tm = (android.telephony.TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
      if (Build.VERSION.SDK_INT >= 28 && tm.getSignalStrength() != null) o.put("s", tm.getSignalStrength().getLevel());
      if (Build.VERSION.SDK_INT >= 24) {
        int t = tm.getDataNetworkType(); // butuh izin READ_PHONE_STATE
        if (t == 20) o.put("n", "5G");
        else if (t == 13) o.put("n", "4G");
        else if (t == 3 || (t >= 8 && t <= 10) || t == 15) o.put("n", "3G");
      }
    } catch (Exception e) { /* tanpa izin: tetap "Seluler" */ }
  }

  // petunjuk suara: [lat, lng, teks] dari halaman; tetap dibacakan saat aplikasi di latar
  private static volatile org.json.JSONArray pandu = new org.json.JSONArray();
  private static final java.util.HashSet<String> sudah = new java.util.HashSet<>();
  private android.speech.tts.TextToSpeech suara;

  static void setPandu(String json) {
    try { pandu = new org.json.JSONArray(json); } catch (Exception e) { pandu = new org.json.JSONArray(); }
  }

  private void bicara(Location l) {
    org.json.JSONArray a = pandu;
    if (suara == null) return;
    float[] m = new float[1];
    // mulai dari belokan pertama yang belum dilewati, supaya tetap jalan walau daftar dari halaman tidak diperbarui
    int awal = 0;
    while (awal < a.length() && sudah.contains(kunciBelok(a, awal) + "d")) awal++;
    for (int i = awal; i < Math.min(awal + 3, a.length()); i++) {
      org.json.JSONArray s = a.optJSONArray(i);
      if (s == null) continue;
      Location.distanceBetween(l.getLatitude(), l.getLongitude(), s.optDouble(0), s.optDouble(1), m);
      String k = kunciBelok(a, i), teks = s.optString(2);
      if (m[0] < 45) {
        if (sudah.add(k + "d")) {
          for (int h = awal; h < i; h++) sudah.add(kunciBelok(a, h) + "d");
          sudah.add(k + "j");
          ucap(teks);
        }
        return;
      }
      if (i != awal) continue;
      if (m[0] < 250) {
        if (sudah.add(k + "j")) ucap(Math.round(m[0] / 10) * 10 + " meter lagi, " + teks);
      } else if (sudah.contains(k + "j")) sudah.add(k + "d"); // sudah diperingatkan lalu menjauh = terlewati
    }
  }

  private static String kunciBelok(org.json.JSONArray a, int i) {
    org.json.JSONArray s = a.optJSONArray(i);
    return s == null ? "-" + i : s.optDouble(0) + "," + s.optDouble(1);
  }

  // posisi terakhir (null kalau belum terbaca), untuk melengkapi SOS
  static Location posisi() { return aktif ? akhir : null; }

  private void ucap(String t) {
    try { suara.speak(t, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "ow"); } catch (Exception e) { }
  }

  // diam = GPS sendiri melaporkan hampir tidak ada kecepatan
  private static boolean diam(Location l) { return l.hasSpeed() && l.getSpeed() < 0.8f; }

  private static void catat(Location l) {
    // jejak hanya dari GPS yang cukup teliti; posisi jaringan sering melompat ke atas rumah
    if (!"gps".equals(l.getProvider()) || (l.hasAccuracy() && l.getAccuracy() > 30)) return;
    synchronized (jejak) {
      if (!jejak.isEmpty()) {
        if (diam(l)) return;
        double[] t = jejak.get(jejak.size() - 1);
        float[] m = new float[1];
        Location.distanceBetween(t[0], t[1], l.getLatitude(), l.getLongitude(), m);
        float min = l.hasSpeed() ? Math.max(15f, l.getAccuracy()) : Math.max(40f, l.getAccuracy() * 2);
        if (m[0] < min) return;
      }
      jejak.add(new double[]{Math.round(l.getLatitude() * 1e5) / 1e5, Math.round(l.getLongitude() * 1e5) / 1e5,
          System.currentTimeMillis() / 1000});
      if (jejak.size() > 300) pangkas(260);
    }
  }

  // terlalu panjang: buang titik yang paling lurus dulu, supaya belokan tetap utuh
  private static void pangkas(int sisa) {
    while (jejak.size() > sisa) {
      int buang = 1;
      double kecil = Double.MAX_VALUE;
      for (int i = 1; i < jejak.size() - 1; i++) {
        double[] a = jejak.get(i - 1), b = jejak.get(i), c = jejak.get(i + 1);
        double luas = Math.abs((b[0] - a[0]) * (c[1] - a[1]) - (c[0] - a[0]) * (b[1] - a[1]));
        if (luas < kecil) { kecil = luas; buang = i; }
      }
      jejak.remove(buang);
    }
  }

  // salinan jejak di HP, supaya riwayat tetap utuh walau halaman aplikasi sudah ditutup
  private static void simpanJejak(Context c) {
    try {
      org.json.JSONArray a = new org.json.JSONArray();
      synchronized (jejak) {
        for (double[] t : jejak) a.put(new org.json.JSONArray().put(t[0]).put(t[1]).put((long) t[2]));
      }
      if (a.length() > 1) c.getSharedPreferences("ow", 0).edit()
          .putString("brumAkhir", new JSONObject().put("start", mulai).put("j", a).toString()).apply();
    } catch (Exception e) { }
  }

  static String status() {
    try {
      JSONObject o = new JSONObject().put("on", aktif).put("start", mulai).put("until", sampai);
      Location l = akhir;
      if (aktif && l != null) o.put("lat", l.getLatitude()).put("lng", l.getLongitude()).put("t", l.getTime())
          .put("h", l.hasBearing() ? l.getBearing() : -1);
      if (aktif && l != null) tambahan(null, o, l);
      return o.toString();
    } catch (Exception e) { return "{}"; }
  }

  @Override public int onStartCommand(Intent in, int flags, int startId) {
    String aksi = in == null ? null : in.getAction();
    if ("ow.STOP".equals(aksi)) { alasan = "selesai"; stopSelf(); return START_NOT_STICKY; }
    if (!"ow.MULAI".equals(aksi)) { stopSelf(); return START_NOT_STICKY; }
    int menit = in.getIntExtra("menit", 0);
    mulai = System.currentTimeMillis();
    sampai = menit > 0 ? mulai + menit * 60000L : 0;
    alasan = "selesai";
    synchronized (jejak) { jejak.clear(); }
    getSharedPreferences("ow", 0).edit().remove("brumOff").apply(); // sesi baru: kabar "berhenti" lama dibuang
    posKirim = null;
    sudah.clear();
    pandu = new org.json.JSONArray();
    if (suara == null) suara = new android.speech.tts.TextToSpeech(getApplicationContext(), st -> {
      try { if (st == android.speech.tts.TextToSpeech.SUCCESS) suara.setLanguage(new java.util.Locale("id", "ID")); } catch (Exception e) { }
    });
    try {
      Notification n = notif();
      if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
      else startForeground(7, n);
      aktif = true;
      pasang();
    } catch (Exception e) { stopSelf(); return START_NOT_STICKY; }
    if (kunci == null) {
      kunci = ((PowerManager) getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ourworld:brum");
      kunci.setReferenceCounted(false);
    }
    kunci.acquire(menit > 0 ? menit * 60000L + 60000L : 12 * 60 * 60 * 1000L);
    ui.removeCallbacks(detak);
    ui.postDelayed(detak, 15000);
    return START_NOT_STICKY;
  }

  private void pasang() throws SecurityException {
    lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
    lm.removeUpdates(this);
    Location terbaik = null;
    for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
      try {
        if (!lm.getAllProviders().contains(p)) continue;
        lm.requestLocationUpdates(p, 8000, 0f, this, Looper.getMainLooper());
        Location l = lm.getLastKnownLocation(p);
        if (l != null && System.currentTimeMillis() - l.getTime() < 120000 && (terbaik == null || l.getTime() > terbaik.getTime())) terbaik = l;
      } catch (Exception e) { }
    }
    akhir = terbaik;
    if (terbaik != null) catat(terbaik);
    if (terbaik != null) kirim();
  }

  // cek batas waktu, dan kirim ulang tiap menit supaya pasangan tahu masih aktif walau sedang diam
  private final Runnable detak = new Runnable() {
    @Override public void run() {
      if (!aktif) return;
      long kini = System.currentTimeMillis();
      if (sampai > 0 && kini >= sampai) { alasan = "selesai"; stopSelf(); return; }
      if (akhir != null && (kini - terkirim >= 60000 || hilang(akhir) != hilangKirim)) kirim();
      simpanJejak(getApplicationContext());
      // kabar otomatis: halaman yang menilai, di sini cukup membangunkannya tiap 15 detik
      Location p = akhir;
      if (p != null && !hilang(p)) MainActivity.js("window.owAuto&&owAuto(" + p.getLatitude() + "," + p.getLongitude() + ","
          + (kini - p.getTime() > 30000 ? 0 : p.hasSpeed() ? Math.round(p.getSpeed() * 3.6f) : -1) + ")");
      ui.postDelayed(this, 15000);
    }
  };

  @Override public void onLocationChanged(Location l) {
    if (!aktif || l == null) return;
    Location a = akhir;
    // posisi kasar dari jaringan tidak boleh menimpa posisi GPS yang masih baru
    if (a != null && l.getAccuracy() > a.getAccuracy() * 2 && l.getTime() - a.getTime() < 30000) return;
    // sedang diam: titik di peta ditahan supaya tidak bergeser-geser
    if (a != null && diam(l) && l.getAccuracy() >= a.getAccuracy() * 0.7f && l.distanceTo(a) < Math.max(30f, l.getAccuracy())) {
      Location tahan = new Location(a);
      tahan.setTime(l.getTime());
      tahan.setElapsedRealtimeNanos(l.getElapsedRealtimeNanos());
      tahan.setSpeed(0f);
      akhir = tahan;
    } else {
      akhir = l;
      catat(l);
    }
    bicara(l);
    if (System.currentTimeMillis() - terkirim < 8000) return;
    if (posKirim == null || l.distanceTo(posKirim) >= 8f || jalan(l) != jalanKirim || hilangKirim
        || System.currentTimeMillis() - terkirim >= 60000) kirim();
  }

  @Override public void onProviderEnabled(String p) { }
  @Override public void onProviderDisabled(String p) { }
  @Override public void onStatusChanged(String p, int s, Bundle b) { }

  private void kirim() {
    Location l = akhir;
    if (l == null) return;
    terkirim = System.currentTimeMillis();
    posKirim = l;
    hilangKirim = hilang(l);
    jalanKirim = jalan(l);
    try {
      JSONObject o = new JSONObject().put("on", true).put("start", mulai).put("until", sampai)
          .put("lat", l.getLatitude()).put("lng", l.getLongitude()).put("acc", Math.round(l.getAccuracy()))
          .put("h", l.hasBearing() ? Math.round(l.getBearing()) : -1).put("t", terkirim);
      tambahan(getApplicationContext(), o, l);
      tulis(getApplicationContext(), o, 1);
    } catch (Exception e) { }
  }

  private static void tulis(final Context c, final JSONObject o, final int coba) {
    antre.execute(() -> {
      try {
        SharedPreferences p = c.getSharedPreferences("ow", 0);
        String mk = p.getString("mk", null);
        if (mk == null) return;
        String id = "loc_" + OwService.room(mk) + "_" + p.getInt("who", 1);
        String d = OwService.encLive(new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"), o);
        for (int i = 0; i < coba; i++) {
          if (OwService.rtdbPut(id, d)) return;
          Thread.sleep(3000);
        }
      } catch (Exception e) { }
    });
  }

  /** Kirim kabar "berhenti" yang masih tertunda. true = tidak ada lagi yang perlu dikirim. */
  static synchronized boolean kirimOff(Context c) {
    try {
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      String isi = p.getString("brumOff", null), mk = p.getString("mk", null);
      if (isi == null || mk == null || aktif) return true;
      String id = "loc_" + OwService.room(mk) + "_" + p.getInt("who", 1);
      String d = OwService.encLive(new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"), new JSONObject(isi));
      if (!OwService.rtdbPut(id, d)) return false;
      if (isi.equals(p.getString("brumOff", null))) p.edit().remove("brumOff").apply();
      return true;
    } catch (Exception e) { return false; }
  }

  private Notification notif() {
    NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26)
      nm.createNotificationChannel(new NotificationChannel("ow_brum", "Brum brum aktif", NotificationManager.IMPORTANCE_LOW));
    Intent buka = new Intent(this, MainActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("ow_brum", true);
    PendingIntent bi = PendingIntent.getActivity(this, 51, buka, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    PendingIntent si = PendingIntent.getService(this, 52, new Intent(this, OwLoc.class).setAction("ow.STOP"),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "ow_brum") : new Notification.Builder(this);
    return b.setSmallIcon(android.R.drawable.ic_menu_mylocation).setContentTitle("🛵 Brum brum aktif")
        .setContentText("Pasanganmu bisa melihat lokasimu").setContentIntent(bi).setOngoing(true)
        .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Berhenti", si).build();
  }

  @Override public void onDestroy() {
    boolean tadi = aktif;
    aktif = false;
    ui.removeCallbacks(detak);
    try { if (lm != null) lm.removeUpdates(this); } catch (Exception e) { }
    try { if (kunci != null && kunci.isHeld()) kunci.release(); } catch (Exception e) { }
    if (tadi) simpanJejak(getApplicationContext());
    if (tadi) OwKirim.batalkan(getApplicationContext(), "brum", "mulai"); // sudah berhenti: kabar "mulai" tidak perlu lagi
    akhir = null;
    pandu = new org.json.JSONArray();
    try { if (suara != null) { suara.shutdown(); suara = null; } } catch (Exception e) { }
    if (tadi) try { // posisi dihapus: hanya catatan "sudah berhenti" yang tersisa
      getSharedPreferences("ow", 0).edit().putString("brumOff", new JSONObject().put("on", false).put("why", alasan)
          .put("start", mulai).put("t", System.currentTimeMillis()).toString()).apply();
      final Context c = getApplicationContext();
      antre.execute(() -> { if (!kirimOff(c)) OwLocOff.jadwalkan(c); });
    } catch (Exception e) { }
    stopForeground(true);
    super.onDestroy();
  }

  @Override public IBinder onBind(Intent i) { return null; }
}
