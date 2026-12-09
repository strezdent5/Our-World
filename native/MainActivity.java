package com.kita.ourworld;

import android.app.DownloadManager;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import androidx.activity.OnBackPressedCallback;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import com.getcapacitor.BridgeActivity;
import java.io.File;

public class MainActivity extends BridgeActivity {
  private BroadcastReceiver dlReceiver;

  public static class Js {
    private final Context c;
    Js(Context c) { this.c = c; }

    @JavascriptInterface public void start(String mk, int who, String pid, String key, String name) {
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      p.edit().putString("mk", mk).putInt("who", who).putString("pid", pid).putString("key", key).putString("name", name).apply();
      try { ContextCompat.startForegroundService(c, new Intent(c, OwService.class)); } catch (Exception e) { }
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

    // Dipanggil dari JS (OWNative.updateApk) saat tombol "Update Sekarang" ditekan:
    // download APK versi baru di background, lalu otomatis dipasang begitu selesai.
    @JavascriptInterface public void updateApk(String url) {
      try {
        File dir = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir != null && !dir.exists()) dir.mkdirs();
        File out = new File(dir, "update.apk");
        if (out.exists()) out.delete();
        DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
        DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
        req.setTitle("Our World - Update");
        req.setDescription("Mengunduh pembaruan...");
        req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        req.setDestinationUri(Uri.fromFile(out));
        req.setMimeType("application/vnd.android.package-archive");
        long id = dm.enqueue(req);
        c.getSharedPreferences("ow", 0).edit().putLong("update_dl_id", id).apply();
      } catch (Exception e) { }
    }
  }

  private void installDownloadedApk() {
    try {
      File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
      File apk = new File(dir, "update.apk");
      if (!apk.exists()) return;
      Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".owfileprovider", apk);
      Intent i = new Intent(Intent.ACTION_VIEW);
      i.setDataAndType(uri, "application/vnd.android.package-archive");
      i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
      startActivity(i);
    } catch (Exception e) { }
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
    dlReceiver = new BroadcastReceiver() {
      @Override public void onReceive(Context ctx, Intent intent) {
        long done = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
        long want = getSharedPreferences("ow", 0).getLong("update_dl_id", -2);
        if (done == want) installDownloadedApk();
      }
    };
    ContextCompat.registerReceiver(this, dlReceiver, new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), ContextCompat.RECEIVER_NOT_EXPORTED);
  }

  @Override public void onDestroy() {
    try { unregisterReceiver(dlReceiver); } catch (Exception e) { }
    super.onDestroy();
  }

  @Override public void onResume() {
    super.onResume();
    OwService.fg = true;
    ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).cancel(2);
  }

  @Override public void onPause() {
    OwService.fg = false;
    super.onPause();
  }
}
