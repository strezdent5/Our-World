package com.kita.ourworld;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
  public static class Js {
    private final Context c;
    Js(Context c) { this.c = c; }

    @JavascriptInterface public void start(String mk, int who, String pid, String key, String name) {
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      p.edit().putString("mk", mk).putInt("who", who).putString("pid", pid).putString("key", key).putString("name", name).apply();
      try { // ambil token FCM dan daftarkan ulang setiap aplikasi dibuka
        p.edit().remove("tokSent").apply();
        OwService.trySendToken(c);
        com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken()
            .addOnSuccessListener(t -> OwService.onToken(c.getApplicationContext(), t));
      } catch (Exception e) { }
    }

    @JavascriptInterface public void callSound(int mode) { OwCall.sound(c, mode); }
    @JavascriptInterface public void speaker(boolean on) { OwCall.speaker(c, on); }
    @JavascriptInterface public void callEnd() { OwCall.sound(c, 0); OwCall.audioEnd(c); OwCall.cancel(c); OwCall.forget(c); }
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

  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    wake(getIntent());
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

  @Override public void onDestroy() {
    Updater.wv = null;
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
