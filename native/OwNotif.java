package com.kita.ourworld;

import android.app.Notification;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import org.json.JSONObject;

/** Cufanda - Notifikasi: meneruskan notifikasi yang muncul di HP ini ke HP pasangan,
 *  kalau pemilik HP sudah mengizinkan akses notifikasi DAN menyalakan fiturnya di Pengaturan. */
public class OwNotif extends NotificationListenerService {

  // true kalau izin akses notifikasi (Settings > Akses notifikasi) sudah diberikan untuk Our World.
  static boolean izinAda(Context c) {
    try {
      String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
      return s != null && s.contains(c.getPackageName());
    } catch (Exception e) { return false; }
  }

  // Saklar sendiri di dalam aplikasi (terpisah dari izin Android): biar izin sudah diberikan dulu
  // tidak langsung meneruskan apa-apa sebelum pemiliknya menyalakan tombolnya di Cufanda.
  static boolean boleh(Context c) { return c.getSharedPreferences("ow", 0).getBoolean("notifBoleh", false); }

  @Override public void onNotificationPosted(StatusBarNotification sbn) {
    try {
      Context c = getApplicationContext();
      String pkg = sbn.getPackageName();
      // jangan teruskan notifikasi Our World sendiri (termasuk notifikasi hasil teruskan tadi) - mencegah putaran
      if (pkg == null || pkg.equals(c.getPackageName())) return;
      if (!boleh(c)) return;
      Notification n = sbn.getNotification();
      if (n == null) return;
      // notifikasi "tetap" (pemutar musik, unduhan, layanan latar) dan ringkasan grup tidak diteruskan
      if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) return;
      if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
      Bundle ex = n.extras;
      if (ex == null) return;
      CharSequence jd = ex.getCharSequence(Notification.EXTRA_TITLE);
      CharSequence is = ex.getCharSequence(Notification.EXTRA_TEXT);
      if (is == null) is = ex.getCharSequence(Notification.EXTRA_BIG_TEXT);
      String judul = jd == null ? "" : jd.toString().trim();
      String isi = is == null ? "" : is.toString().trim();
      if (judul.length() == 0 && isi.length() == 0) return;
      if (judul.length() > 80) judul = judul.substring(0, 80);
      if (isi.length() > 300) isi = isi.substring(0, 300);
      String app;
      try {
        PackageManager pm = c.getPackageManager();
        ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
        app = pm.getApplicationLabel(ai).toString();
      } catch (Exception e) { app = pkg; }
      if (app.length() > 40) app = app.substring(0, 40);
      JSONObject o = new JSONObject().put("bb", "notif").put("app", app).put("judul", judul)
          .put("isi", isi).put("t", System.currentTimeMillis());
      new Thread(() -> OwHpLain.push(c, o)).start(); // OwHpLain.push: dikirim pakai titipan push yang sudah disiapkan halaman
    } catch (Exception e) { }
  }
}
