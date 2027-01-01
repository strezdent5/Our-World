package com.kita.ourworld;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import androidx.activity.OnBackPressedCallback;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
  // diisi saat tombol "Join" di notifikasi ditekan; dibaca halaman sesudah login
  static volatile boolean mauJoin;
  static volatile boolean mauBrum;
  static volatile boolean mauTelp; // tombol "Telepon sekarang" di layar SOS
  // dipakai layanan musik untuk meneruskan tombol notifikasi (putar/jeda/berikutnya/sebelumnya) ke halaman
  static MainActivity inst;
  static void js(final String kode) {
    final MainActivity a = inst;
    if (a == null) return;
    a.runOnUiThread(() -> {
      try { a.getBridge().getWebView().evaluateJavascript(kode, null); } catch (Exception e) { }
    });
  }
  // Selama call: layar tetap menyala. Call suara lewat earpiece: sensor telinga mematikan layar (seperti WhatsApp).
  private boolean callAktif, callVideo, pandu;
  private volatile int atasDp = -1; // berapa bagian WebView yang tertutup status bar (satuan CSS px)
  private android.os.PowerManager.WakeLock sensorTelinga;

  private void aturLayar() {
    if (callAktif || pandu) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    try {
      if (sensorTelinga == null) {
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
        if (!pm.isWakeLockLevelSupported(android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return;
        sensorTelinga = pm.newWakeLock(android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "ourworld:call");
        sensorTelinga.setReferenceCounted(false);
      }
      boolean pakai = callAktif && !callVideo && !OwCall.speakerOn;
      if (pakai && !sensorTelinga.isHeld()) sensorTelinga.acquire(3 * 60 * 60 * 1000L);
      else if (!pakai && sensorTelinga.isHeld()) sensorTelinga.release();
    } catch (Exception e) { }
  }

  public static class Js {
    private final Context c;
    Js(Context c) { this.c = c; }

    @JavascriptInterface public void start(String mk, int who, String pid, String key, String name) {
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      p.edit().putString("mk", mk).putInt("who", who).putString("pid", pid).putString("key", key).putString("name", name).apply();
      OwSosCek.jadwalkan(c);
      try { // ambil token FCM dan daftarkan ulang setiap aplikasi dibuka
        p.edit().remove("tokSentDb").apply();
        OwService.trySendToken(c);
        com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken()
            .addOnSuccessListener(t -> OwService.onToken(c.getApplicationContext(), t));
      } catch (Exception e) { }
    }

    @JavascriptInterface public int atas() { return ((MainActivity) c).atasDp; }
    // Musik tetap jalan di latar belakang (layanan latar depan + notifikasi)
    @JavascriptInterface public void musikMulai(String judul) { OwMusic.mulai(c, judul); }
    @JavascriptInterface public boolean ambilJoin() { boolean x = mauJoin; mauJoin = false; return x; }
    // Brum brum (berbagi lokasi)
    @JavascriptInterface public boolean brumBoleh() { return OwLoc.boleh(c); }
    @JavascriptInterface public void brumIzin() {
      final MainActivity a = (MainActivity) c;
      a.runOnUiThread(() -> {
        if (android.os.Build.VERSION.SDK_INT >= 23)
          a.requestPermissions(new String[]{"android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"}, 78);
      });
    }
    @JavascriptInterface public boolean brumMulai(int menit) {
      boolean ok = OwLoc.mulaiBagi(c, menit);
      final MainActivity a = (MainActivity) c;
      if (ok && android.os.Build.VERSION.SDK_INT >= 23
          && a.checkSelfPermission("android.permission.READ_PHONE_STATE") != android.content.pm.PackageManager.PERMISSION_GRANTED)
        a.runOnUiThread(() -> a.requestPermissions(new String[]{"android.permission.READ_PHONE_STATE"}, 79));
      return ok;
    }
    @JavascriptInterface public void brumStop(String why) { OwLoc.berhenti(c, why); }
    @JavascriptInterface public void brumPandu(String json) { OwLoc.setPandu(json); }
    @JavascriptInterface public void layarNyala(boolean nyala) {
      final MainActivity a = (MainActivity) c;
      a.runOnUiThread(() -> { a.pandu = nyala; a.aturLayar(); });
    }
    @JavascriptInterface public void antre(String kunci, String isi) { OwKirim.tambah(c, kunci, isi); }
    @JavascriptInterface public void antreHapus(String kunci, String id) { OwKirim.hapus(c, kunci, id); }
    @JavascriptInterface public boolean antreAda(String kunci, String id) { return OwKirim.ada(c, kunci, id); }
    @JavascriptInterface public void antreFoto(String doc, String isiJson) { OwFotoKirim.tambah(c, doc, isiJson); }
    @JavascriptInterface public void antreFotoHapus(String doc) { OwFotoKirim.hapus(c, doc); }
    @JavascriptInterface public String brumAkhir() { return c.getSharedPreferences("ow", 0).getString("brumAkhir", ""); }
    @JavascriptInterface public void brumAkhirHapus() { c.getSharedPreferences("ow", 0).edit().remove("brumAkhir").apply(); }
    @JavascriptInterface public String brumStatus() { return OwLoc.status(); }
    @JavascriptInterface public boolean ambilBrum() { boolean x = mauBrum; mauBrum = false; return x; }
    @JavascriptInterface public void sosSudah(String t) {
      try { OwSos.berhenti(c); OwSosData.tandai(c, Long.parseLong(t)); } catch (Exception e) { }
    }
    @JavascriptInterface public String sosTerlihat() { return Long.toString(c.getSharedPreferences("ow", 0).getLong("sosLihat", 0)); }
    @JavascriptInterface public void sosDiam() { OwSos.berhenti(c); }
    // Set: pemilik HP menyalakan/mematikan sendiri "bisa dicari"
    @JavascriptInterface public String hpStatus() {
      try {
        android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
        boolean baterai = android.os.Build.VERSION.SDK_INT < 23 || pm.isIgnoringBatteryOptimizations(c.getPackageName());
        return new org.json.JSONObject().put("boleh", OwHp.boleh(c)).put("lokasi", punya("ACCESS_FINE_LOCATION"))
            .put("latar", android.os.Build.VERSION.SDK_INT < 29 || punya("ACCESS_BACKGROUND_LOCATION"))
            .put("baterai", baterai).put("foto", OwFoto.diizinkan(c)).put("bt", android.os.Build.VERSION.SDK_INT < 31 || punya("BLUETOOTH_ADVERTISE")).put("kamera", punya("CAMERA")).put("suara", OwRekam.diizinkan(c)).put("mikrofon", punya("RECORD_AUDIO"))
            .put("curiLog", c.getSharedPreferences("ow", 0).getLong("hpCuriLog", 0)).toString();
      } catch (Exception e) { return ""; }
    }
    @JavascriptInterface public void hpAtur(boolean boleh) {
      c.getSharedPreferences("ow", 0).edit().putBoolean("hpBoleh", boleh).apply();
      if (boleh) OwBatre.jadwalkan(c);
      if (!boleh) {
        c.getSharedPreferences("ow", 0).edit().remove("hpCuri").apply();
        c.stopService(new Intent(c, OwHp.class));
        OwHpLain.kunci((MainActivity) c);
      }
    }
    @JavascriptInterface public void hpIzin() {
      final MainActivity a = (MainActivity) c;
      a.runOnUiThread(() -> {
        android.net.Uri paket = android.net.Uri.parse("package:" + a.getPackageName());
        try {
          if (!punya("ACCESS_FINE_LOCATION")) minta(a, paket, "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION");
          else if (android.os.Build.VERSION.SDK_INT >= 29 && !punya("ACCESS_BACKGROUND_LOCATION"))
            a.startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", paket));
          else if (android.os.Build.VERSION.SDK_INT >= 31 && !punya("BLUETOOTH_ADVERTISE"))
            minta(a, paket, "BLUETOOTH_ADVERTISE");
          else if (android.os.Build.VERSION.SDK_INT >= 23) {
            android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (!pm.isIgnoringBatteryOptimizations(c.getPackageName()))
              a.startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, paket));
          }
        } catch (Exception e) { }
      });
    }
    // SetAmi: pemilik HP mengizinkan foto sendiri
    @JavascriptInterface public void hpFotoAtur(boolean boleh) {
      c.getSharedPreferences("ow", 0).edit().putBoolean("hpFoto", boleh).apply();
      final MainActivity a = (MainActivity) c;
      if (boleh && !punya("CAMERA"))
        a.runOnUiThread(() -> minta(a, android.net.Uri.parse("package:" + a.getPackageName()), "CAMERA"));
    }
    @JavascriptInterface public void hpSuaraAtur(boolean boleh) {
      c.getSharedPreferences("ow", 0).edit().putBoolean("hpSuara", boleh).apply();
      final MainActivity a = (MainActivity) c;
      if (boleh && !punya("RECORD_AUDIO"))
        a.runOnUiThread(() -> minta(a, android.net.Uri.parse("package:" + a.getPackageName()), "RECORD_AUDIO"));
    }
    @JavascriptInterface public boolean hpSimpanSuara(String nama, String base64) {
      if (android.os.Build.VERSION.SDK_INT < 29) return false;
      try {
        android.content.ContentValues v = new android.content.ContentValues();
        v.put("_display_name", nama);
        v.put("mime_type", "audio/mp4");
        v.put("relative_path", "Music/OurWorld Bukti");
        android.net.Uri u = c.getContentResolver().insert(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v);
        try (java.io.OutputStream o = c.getContentResolver().openOutputStream(u)) {
          o.write(android.util.Base64.decode(base64, android.util.Base64.DEFAULT));
        }
        return true;
      } catch (Exception e) { return false; }
    }
    @JavascriptInterface public void hpPushSiap(String url, String secret, String body) {
      try {
        c.getSharedPreferences("ow", 0).edit().putString("hpPush",
            new org.json.JSONObject().put("url", url).put("secret", secret).put("body", body).toString()).apply();
      } catch (Exception e) { }
    }
    // Panas-dingin Bluetooth (HP pencari)
    @JavascriptInterface public boolean hpPanasMulai() {
      final MainActivity a = (MainActivity) c;
      if (android.os.Build.VERSION.SDK_INT >= 31 && !punya("BLUETOOTH_SCAN")) {
        a.runOnUiThread(() -> minta(a, android.net.Uri.parse("package:" + a.getPackageName()), "BLUETOOTH_SCAN"));
        return false;
      }
      return OwHpLain.pindaiMulai(c);
    }
    @JavascriptInterface public int hpPanas() { return OwHpLain.sinyal(); }
    @JavascriptInterface public void hpPanasStop() { OwHpLain.pindaiStop(); }
    // simpan foto bukti ke galeri (Android 10 ke atas, tanpa izin tambahan)
    @JavascriptInterface public boolean hpSimpan(String nama, String base64) {
      if (android.os.Build.VERSION.SDK_INT < 29) return false;
      try {
        android.content.ContentValues v = new android.content.ContentValues();
        v.put("_display_name", nama);
        v.put("mime_type", "image/jpeg");
        v.put("relative_path", "Pictures/OurWorld Bukti");
        android.net.Uri u = c.getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        try (java.io.OutputStream o = c.getContentResolver().openOutputStream(u)) {
          o.write(android.util.Base64.decode(base64, android.util.Base64.DEFAULT));
        }
        return true;
      } catch (Exception e) { return false; }
    }
    // owHP2: latihan lokal (bunyi+getar+senter 5 detik, tanpa internet/RTDB) supaya ayangg bisa coba sendiri
    @JavascriptInterface public void hpLatihan() {
      try { c.startService(new Intent(c, OwHp.class).setAction("ow.LATIHAN")); } catch (Exception e) { }
    }
    // owHP2: baterai HP ini sekarang (0-100), dibaca ayangg sendiri untuk cek sebelum peringatan dikirim
    @JavascriptInterface public int battLevel() {
      try {
        Intent b = c.getApplicationContext().registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return -1;
        return b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) * 100
            / Math.max(1, b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100));
      } catch (Exception e) { return -1; }
    }
    // owHP2: simpan lokasi terakhir (sekali, dari lokasi terakhir diketahui Android) saat baterai menipis
    @JavascriptInterface public void battSimpanLokasi() { OwHp.simpanBaterai(c.getApplicationContext()); }
    @JavascriptInterface public boolean ambilTelp() { boolean x = mauTelp; mauTelp = false; return x; }
    @JavascriptInterface public void musikBerhenti() { OwMusic.berhenti(c); }
    // true selagi telepon berdering / tersambung: musik tidak boleh dipaksa bunyi
    @JavascriptInterface public boolean sibuk() {
      android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
      return am != null && am.getMode() != android.media.AudioManager.MODE_NORMAL;
    }
    @JavascriptInterface public void musikInfo(String judul, String penyanyi, String id, boolean main, int pos, int dur) {
      OwMusic.info(c, judul, penyanyi, id, main, pos, dur);
    }
    @JavascriptInterface public void callSound(int mode) { OwCall.sound(c, mode); }
    @JavascriptInterface public void speaker(boolean on) { OwCall.speaker(c, on); layar(null, false); }
    @JavascriptInterface public void callState(boolean aktif, boolean video) { layar(aktif, video); }
    private void layar(final Boolean aktif, final boolean video) {
      final MainActivity a = (MainActivity) c;
      a.runOnUiThread(() -> {
        if (aktif != null) { a.callAktif = aktif; a.callVideo = video; }
        a.aturLayar();
      });
    }
    @JavascriptInterface public void callEnd() { OwCall.sound(c, 0); OwCall.audioEnd(c); OwCall.cancel(c); OwCall.forget(c); layar(false, false); }
    @JavascriptInterface public String callBoot() { return OwCall.boot(c); }
    // Selesai panggilan dari layar kunci: jangan tampil lagi di atas kunci, lalu sembunyikan
    @JavascriptInterface public void callClose() {
      final MainActivity a = (MainActivity) c;
      a.runOnUiThread(() -> {
        if (android.os.Build.VERSION.SDK_INT >= 27) { a.setShowWhenLocked(false); a.setTurnScreenOn(false); }
        a.getIntent().removeExtra("ow_call");
        a.moveTaskToBack(true);
      });
    }

    // Izin Android diminta SESUDAH cek update dan login, tidak saat aplikasi baru dibuka.
    @JavascriptInterface public void mintaIzin() {
      final MainActivity a = (MainActivity) c;
      a.runOnUiThread(() -> {
        // Mikrofon dan kamera TIDAK diminta di sini: Android memintanya sendiri saat VN / kamera dipakai.
        // semua izin diminta satu per satu oleh gerbang izin di halaman (owGERBANG)
      });
    }

    // izin biasa yang dipakai aplikasi; yang belum diberikan
    private java.util.List<String> aksesKurang() {
      java.util.List<String> k = new java.util.ArrayList<>();
      if (android.os.Build.VERSION.SDK_INT < 23) return k;
      for (String z : new String[]{"ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "CAMERA", "RECORD_AUDIO", "READ_PHONE_STATE"})
        if (c.checkSelfPermission("android.permission." + z) != android.content.pm.PackageManager.PERMISSION_GRANTED)
          k.add("android.permission." + z);
      return k;
    }

    private boolean punya(String z) {
      return android.os.Build.VERSION.SDK_INT < 23
          || c.checkSelfPermission("android.permission." + z) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    // satu popup Android untuk satu izin; kalau Android sudah tidak mau menampilkannya, buka Info aplikasi
    private void minta(MainActivity a, android.net.Uri paket, String... izin) {
      if (android.os.Build.VERSION.SDK_INT < 23) return;
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      boolean bisa = !p.getBoolean("diminta_" + izin[0], false)
          || a.shouldShowRequestPermissionRationale("android.permission." + izin[0]);
      p.edit().putBoolean("diminta_" + izin[0], true).apply();
      if (!bisa) { a.startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", paket)); return; }
      String[] k = new String[izin.length];
      for (int i = 0; i < izin.length; i++) k[i] = "android.permission." + izin[i];
      a.requestPermissions(k, 80);
    }

    // merek yang membatasi aplikasi di latar dengan pengaturan sendiri
    private String merek() {
      String m = android.os.Build.MANUFACTURER.toLowerCase(java.util.Locale.US);
      for (String x : new String[]{"xiaomi", "redmi", "poco", "oppo", "realme", "oneplus", "vivo", "iqoo", "huawei", "honor"})
        if (m.contains(x)) return x;
      return "";
    }

    private boolean buka(MainActivity a, Intent i) {
      try { a.startActivity(i); return true; } catch (Exception e) { return false; }
    }

    // status izin untuk dialog "Jadikan prioritas": true = sudah aktif
    @JavascriptInterface public String izinStatus() {
      try {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        int v = android.os.Build.VERSION.SDK_INT;
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("notif", v < 24 || nm.areNotificationsEnabled());
        o.put("baterai", v < 23 || ((android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE))
            .isIgnoringBatteryOptimizations(c.getPackageName()));
        o.put("dnd", v < 23 || nm.isNotificationPolicyAccessGranted());
        o.put("layar", v < 34 || nm.canUseFullScreenIntent());
        o.put("akses", aksesKurang().isEmpty());
        o.put("lokasi", punya("ACCESS_FINE_LOCATION"));
        o.put("kamera", punya("CAMERA"));
        o.put("mikrofon", punya("RECORD_AUDIO"));
        o.put("telepon", punya("READ_PHONE_STATE"));
        o.put("pasang", v < 26 || c.getPackageManager().canRequestPackageInstalls());
        SharedPreferences p = c.getSharedPreferences("ow", 0);
        o.put("gps", ((android.location.LocationManager) c.getSystemService(Context.LOCATION_SERVICE))
            .isProviderEnabled("gps"));
        if (v >= 26) {
          android.app.NotificationChannel ch = nm.getNotificationChannel("ow_chat");
          if (ch != null) o.put("tembus", ch.canBypassDnd());
        }
        // status tiga ini tidak bisa dibaca Android: gabungkan tanda "halaman sudah pernah dibuka" (lokal)
        // dengan hasil pemulihan dari Firebase di latar (owIZINLATAR, lihat OwService.syncIzinManual) -
        // yang terakhir ini bisa datang kapan saja termasuk saat HP terkunci, lewat push FCM.
        org.json.JSONObject cloud = new org.json.JSONObject();
        try {
          String cj = p.getString("izinManCloud", null);
          if (cj != null) cloud = new org.json.JSONObject(cj);
        } catch (Exception e) { }
        String m = merek();
        if (m.length() > 0) o.put("mulai", p.getBoolean("izinMulai", false) || cloud.optInt("mulai", 0) != 0);
        if (m.equals("xiaomi") || m.equals("redmi") || m.equals("poco"))
          o.put("popup", p.getBoolean("izinPopup", false) || cloud.optInt("popup", 0) != 0);
        if (android.os.Build.MANUFACTURER.equalsIgnoreCase("samsung"))
          o.put("tidur", p.getBoolean("izinTidur", false) || cloud.optInt("tidur", 0) != 0);
        o.put("depan", ((MainActivity) c).hasWindowFocus()); // false = dialog Android sedang terbuka
        return o.toString();
      } catch (Exception e) { return ""; }
    }

    @JavascriptInterface public void izinBuka(final String jenis) {
      final MainActivity a = (MainActivity) c;
      a.runOnUiThread(() -> {
        android.net.Uri paket = android.net.Uri.parse("package:" + a.getPackageName());
        try {
          if ("gps".equals(jenis)) {
            a.startActivity(new Intent("android.settings.LOCATION_SOURCE_SETTINGS"));
          } else if ("tembus".equals(jenis)) {
            NotificationManager nmT = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 23 && nmT.isNotificationPolicyAccessGranted()) {
              // sudah punya izin "Akses Jangan Ganggu": atur langsung lewat kode, tidak perlu
              // ke halaman Settings sama sekali (toggle-nya tidak selalu ada di sana, mis. di MIUI)
              OwService.tembusOtomatis(c, nmT);
            } else {
              // belum punya izin "Akses Jangan Ganggu": itu syaratnya dulu baru bisa tembus
              a.startActivity(new Intent("android.settings.NOTIFICATION_POLICY_ACCESS_SETTINGS"));
            }
          } else if ("mulai".equals(jenis)) {
            String[][] halaman = {
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"}};
            boolean ok = false;
            for (String[] h : halaman)
              if (!ok) ok = buka(a, new Intent().setClassName(h[0], h[1]));
            // "dibuka" hanya ditandai kalau halaman OEM yang sebenarnya berhasil terbuka,
            // bukan saat jatuh ke halaman "Info aplikasi" generik (biar bisa dicoba lagi nanti)
            if (ok) c.getSharedPreferences("ow", 0).edit().putBoolean("izinMulai", true).apply();
            else a.startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", paket));
          } else if ("popup".equals(jenis)) {
            boolean ok = buka(a, new Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", a.getPackageName()));
            if (ok) c.getSharedPreferences("ow", 0).edit().putBoolean("izinPopup", true).apply();
            else a.startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", paket));
          } else if ("tidur".equals(jenis)) {
            boolean ok = buka(a, new Intent().setClassName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"));
            if (ok) c.getSharedPreferences("ow", 0).edit().putBoolean("izinTidur", true).apply();
            else a.startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", paket));
          } else if ("akses".equals(jenis)) {
            java.util.List<String> k = aksesKurang();
            SharedPreferences p = c.getSharedPreferences("ow", 0);
            boolean bisa = !p.getBoolean("aksesDiminta", false);
            for (String z : k) if (android.os.Build.VERSION.SDK_INT >= 23 && a.shouldShowRequestPermissionRationale(z)) bisa = true;
            p.edit().putBoolean("aksesDiminta", true).apply();
            if (bisa && android.os.Build.VERSION.SDK_INT >= 23) a.requestPermissions(k.toArray(new String[0]), 80);
            else a.startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", paket));
          } else if ("pasang".equals(jenis)) {
            a.startActivity(new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", paket));
          } else if ("notif".equals(jenis)) {
            if (android.os.Build.VERSION.SDK_INT >= 33 && !punya("POST_NOTIFICATIONS")) minta(a, paket, "POST_NOTIFICATIONS");
            else a.startActivity(new Intent("android.settings.APP_NOTIFICATION_SETTINGS")
                .putExtra("android.provider.extra.APP_PACKAGE", a.getPackageName()));
          } else if ("lokasi".equals(jenis)) {
            minta(a, paket, "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION");
          } else if ("kamera".equals(jenis)) {
            minta(a, paket, "CAMERA");
          } else if ("mikrofon".equals(jenis)) {
            minta(a, paket, "RECORD_AUDIO");
          } else if ("telepon".equals(jenis)) {
            minta(a, paket, "READ_PHONE_STATE");
          } else if ("baterai".equals(jenis)) {
            a.startActivity(new Intent("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", paket));
          } else if ("dnd".equals(jenis)) {
            a.startActivity(new Intent("android.settings.NOTIFICATION_POLICY_ACCESS_SETTINGS"));
          } else if ("layar".equals(jenis)) {
            a.startActivity(new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT", paket));
          }
        } catch (Exception e) {
          try { a.startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", paket)); } catch (Exception x) { }
        }
      });
    }

    // Login sidik jari (dipakai halaman login)
    @JavascriptInterface public boolean bioAvailable() { return Bio.available(c); }
    @JavascriptInterface public boolean bioEnabled() { return Bio.enabled(c); }
    @JavascriptInterface public void bioSave(String secret) { Bio.run(c, secret); }
    @JavascriptInterface public void bioLoad() { Bio.run(c, null); }
    @JavascriptInterface public void bioForget() { Bio.forget(c); }

    // Dipanggil dari JS saat tombol "Update Sekarang" ditekan. Unduhan bisa dilanjutkan & dicoba ulang otomatis.
    // owCUFNOTIF: teruskan notifikasi HP ini ke pasangan (Cufanda)
    // true hanya kalau service pembaca notifikasi didaftarkan di manifest (NOTIF=1 di patch-manifest.sh)
    @JavascriptInterface public boolean notifTersedia() {
      try { c.getPackageManager().getServiceInfo(new android.content.ComponentName(c, OwNotif.class), 0); return true; }
      catch (Exception e) { return false; }
    }
    @JavascriptInterface public boolean notifIzinAda() { return OwNotif.izinAda(c); }
    @JavascriptInterface public void notifIzinBuka() {
      try { c.startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception e) { }
    }
    @JavascriptInterface public boolean notifBoleh() { return OwNotif.boleh(c); }
    @JavascriptInterface public void notifAtur(boolean boleh) {
      c.getSharedPreferences("ow", 0).edit().putBoolean("notifBoleh", boleh).apply();
    }
    @JavascriptInterface public String notifLog() { return c.getSharedPreferences("ow", 0).getString("notifLog", "[]"); }
    @JavascriptInterface public void notifLogHapus() { c.getSharedPreferences("ow", 0).edit().remove("notifLog").apply(); }
    @JavascriptInterface public void updateApk(String url) { Updater.download(c, url); }

    // Dipanggil dari JS saat tombol "Pasang Sekarang" ditekan.
    @JavascriptInterface public void installUpdate() {
      final Context cc = c;
      new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() { @Override public void run() { Updater.install(cc); } });
    }
  }

  // Jarak atas beda-beda tiap HP: ada yang layarnya sampai di bawah status bar, ada yang mulai sesudahnya.
  private void hitungAtas() {
    android.view.View w = getBridge().getWebView();
    WindowInsetsCompat in = ViewCompat.getRootWindowInsets(w);
    if (in == null || w.getHeight() == 0) return;
    int bar = in.getInsets(WindowInsetsCompat.Type.statusBars() | WindowInsetsCompat.Type.displayCutout()).top;
    int[] pos = new int[2];
    w.getLocationInWindow(pos);
    atasDp = Math.round(Math.max(0, bar - pos[1]) * 386f / w.getWidth()); // CSS px pada lebar rancangan 386
  }

  // Keyboard: isi aplikasi dinaikkan setinggi keyboard, supaya kolom ketik tidak tertutup
  // (di Android baru layar tidak lagi mengecil sendiri saat keyboard muncul).
  private void aturKeyboard() {
    getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    android.view.View wadah = (android.view.View) getBridge().getWebView().getParent();
    ViewCompat.setOnApplyWindowInsetsListener(wadah, (v, insets) -> {
      int kb = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
      v.setPadding(0, 0, 0, kb);
      if (kb == 0) return insets;
      // sudah ditangani di sini: WebView tidak perlu menghitung keyboard / tombol navigasi lagi
      return new WindowInsetsCompat.Builder(insets)
          .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
          .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.NONE)
          .build();
    });
  }

  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    inst = this;
    wake(getIntent());
    aturKeyboard();
    // Tampilan seragam di semua HP: halaman dirancang selebar 386 lalu diskalakan ke lebar layar
    android.webkit.WebSettings ws = getBridge().getWebView().getSettings();
    ws.setUseWideViewPort(true);
    ws.setLoadWithOverviewMode(true);
    ws.setTextZoom(100); // ukuran huruf HP tidak mengubah susunan
    getBridge().getWebView().addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or2, ob) -> hitungAtas());
    getBridge().getWebView().addJavascriptInterface(new Js(this), "OWNative");
    getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
      @Override public void handleOnBackPressed() {
        if (getBridge() == null || getBridge().getWebView() == null) { finish(); return; }
        getBridge().getWebView().evaluateJavascript("(function(){if(window.owBack){window.owBack();return 1}return 0})()",
            r -> { if ("0".equals(r)) runOnUiThread(() -> finish()); });
      }
    });
    Updater.wv = getBridge().getWebView();
  }

  // jeda singkat setelah membuka dari notifikasi musik
  private final android.os.Handler penjaga = new android.os.Handler(android.os.Looper.getMainLooper());

  @Override public void onDestroy() {
    OwMusic.berhenti(this); // halaman (sumber suara) ikut mati, jadi notifikasinya juga
    if (inst == this) inst = null;
    Updater.wv = null;
    callAktif = false;
    aturLayar();
    super.onDestroy();
  }

  @Override public void onResume() {
    super.onResume();
    OwService.fg = true;
    Updater.cur = this;
    OwHpLain.kunci(this);
    OwFoto.mulai(this);
    OwBatre.jadwalkan(this);
    ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).cancel(2);
    OwCall.cancel(this);
    Updater.resync();
    Intent in = getIntent();
    if (in != null && in.getBooleanExtra("ow_musik", false)) { // diketuk dari notifikasi / pulau musik
      in.removeExtra("ow_musik");
      penjaga.postDelayed(() -> js("window.owKeMusik&&owKeMusik()"), 250);
    }
    if (in != null && in.getBooleanExtra("ow_brum", false)) { // diketuk dari notifikasi brum brum
      in.removeExtra("ow_brum");
      mauBrum = true;
      penjaga.postDelayed(() -> js("window.owKeBrum&&owKeBrum()"), 250);
    }
    if (in != null && in.getBooleanExtra("ow_sos_telp", false)) { // dari layar SOS
      in.removeExtra("ow_sos_telp");
      mauTelp = true;
      penjaga.postDelayed(() -> js("window.owSosTelp&&owSosTelp()"), 250);
    }
    if (in != null && in.getBooleanExtra("ow_join", false)) { // tombol "Join" di notifikasi ajakan
      in.removeExtra("ow_join");
      mauJoin = true;
      ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).cancel(14);
      penjaga.postDelayed(() -> js("window.owJoinNotif&&owJoinNotif()"), 250);
    }
    if (in != null && in.getBooleanExtra("ow_install", false)) { // diketuk dari notifikasi "Update siap"
      in.removeExtra("ow_install");
      Updater.install(this);
    } else if (Updater.pendingInstall && android.os.Build.VERSION.SDK_INT >= 26 && getPackageManager().canRequestPackageInstalls()) {
      Updater.install(this); // baru saja diberi izin pasang aplikasi
    }
  }

  @Override protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    wake(intent);
    if (intent.getBooleanExtra("ow_call", false)) getBridge().getWebView().evaluateJavascript("window.owCallBoot&&owCallBoot()", null);
  }

  // Tampil di atas layar kunci hanya kalau dibuka dari panggilan masuk
  private void wake(Intent in) {
    if (android.os.Build.VERSION.SDK_INT >= 27) {
      boolean call = in != null && in.getBooleanExtra("ow_call", false);
      setShowWhenLocked(call);
      setTurnScreenOn(call);
    }
  }

  @Override public void onPause() {
    OwService.fg = false;
    Updater.cur = null;
    OwFoto.jeda(this);
    super.onPause();
  }
}
