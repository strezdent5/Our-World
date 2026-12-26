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
    @JavascriptInterface public String brumAkhir() { return c.getSharedPreferences("ow", 0).getString("brumAkhir", ""); }
    @JavascriptInterface public void brumAkhirHapus() { c.getSharedPreferences("ow", 0).edit().remove("brumAkhir").apply(); }
    @JavascriptInterface public String brumStatus() { return OwLoc.status(); }
    @JavascriptInterface public boolean ambilBrum() { boolean x = mauBrum; mauBrum = false; return x; }
    @JavascriptInterface public void sosSudah(String t) {
      try { OwSos.berhenti(c); OwSosData.tandai(c, Long.parseLong(t)); } catch (Exception e) { }
    }
    @JavascriptInterface public String sosTerlihat() { return Long.toString(c.getSharedPreferences("ow", 0).getLong("sosLihat", 0)); }
    @JavascriptInterface public void sosDiam() { OwSos.berhenti(c); }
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
        if (android.os.Build.VERSION.SDK_INT >= 33) a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 77);
        if (android.os.Build.VERSION.SDK_INT >= 34 && !a.getSystemService(NotificationManager.class).canUseFullScreenIntent()) {
          try { a.startActivity(new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT", android.net.Uri.parse("package:" + a.getPackageName()))); } catch (Exception e) { }
        }
        // Supaya SOS tetap berbunyi saat mode Jangan Ganggu: minta izin sekali saja
        SharedPreferences p = c.getSharedPreferences("ow", 0);
        if (android.os.Build.VERSION.SDK_INT >= 23 && !p.getBoolean("sosTanya", false)
            && !a.getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted()) {
          p.edit().putBoolean("sosTanya", true).apply();
          new android.app.AlertDialog.Builder(a).setTitle("Izin untuk SOS")
              .setMessage("Supaya dering darurat tetap bunyi saat Jangan Ganggu, nyalakan akses untuk Our World.")
              .setPositiveButton("Buka pengaturan", (d, w) -> {
                try { a.startActivity(new Intent("android.settings.NOTIFICATION_POLICY_ACCESS_SETTINGS")); } catch (Exception e) { }
              })
              .setNegativeButton("Nanti", null).show();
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
    super.onPause();
  }
}
