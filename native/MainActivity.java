package com.kita.ourworld;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import androidx.activity.OnBackPressedCallback;
import androidx.core.content.ContextCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
  public static class Js {
    private final Context c;
    Js(Context c) { this.c = c; }

    @JavascriptInterface public void start(String mk, int who, String pid, String key, String name) {
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      p.edit().putString("mk", mk).putInt("who", who).putString("pid", pid).putString("key", key).putString("name", name).apply();
      try { ContextCompat.startForegroundService(c, new Intent(c, OwService.class)); } catch (Exception e) { }
      try { // ambil token FCM dan daftarkan ulang setiap aplikasi dibuka
        p.edit().remove("tokSent").apply();
        OwService.trySendToken(c);
        com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken()
            .addOnSuccessListener(t -> OwService.onToken(c.getApplicationContext(), t));
      } catch (Exception e) { }
      if (!p.getBoolean("bat", false)) {
        p.edit().putBoolean("bat", true).apply();
        try {
          PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
          if (!pm.isIgnoringBatteryOptimizations(c.getPackageName())) {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
          }
        } catch (Exception e) { }
      }
    }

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
    // Mikrofon dan kamera TIDAK diminta di sini: Android memintanya sendiri saat VN / kamera dipakai.
    if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 77);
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
  }

  @Override public void onPause() {
    OwService.fg = false;
    Updater.cur = null;
    super.onPause();
  }
}
