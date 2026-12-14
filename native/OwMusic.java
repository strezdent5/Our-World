package com.kita.ourworld;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * Layanan latar depan (tipe mediaPlayback) supaya musik tetap jalan saat aplikasi di latar belakang.
 * Layanan ini tidak memutar suara sendiri: suara tetap dari pemutar di dalam aplikasi.
 * Tugasnya menjaga proses aplikasi tetap hidup dan menampilkan notifikasi "Sedang memutar musik".
 */
public class OwMusic extends Service {
  static volatile boolean aktif = false;
  private PowerManager.WakeLock kunci;

  static void mulai(Context c, String judul) {
    try {
      Intent in = new Intent(c, OwMusic.class).putExtra("judul", judul == null ? "" : judul);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(in); else c.startService(in);
    } catch (Exception e) { }
  }

  static void berhenti(Context c) {
    try { c.stopService(new Intent(c, OwMusic.class)); } catch (Exception e) { }
  }

  @Override public int onStartCommand(Intent intent, int flags, int startId) {
    String judul = intent != null ? intent.getStringExtra("judul") : "";
    NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26)
      nm.createNotificationChannel(new NotificationChannel("ow_musik", "Musik", NotificationManager.IMPORTANCE_LOW));
    Intent buka = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    PendingIntent pi = PendingIntent.getActivity(this, 4, buka, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "ow_musik") : new Notification.Builder(this);
    b.setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Sedang memutar musik")
        .setContentText(judul == null || judul.isEmpty() ? "Our World" : judul)
        .setOngoing(true).setContentIntent(pi);
    Notification n = b.build();
    try {
      if (Build.VERSION.SDK_INT >= 29) startForeground(3, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
      else startForeground(3, n);
    } catch (Exception e) { stopSelf(); return START_NOT_STICKY; }
    aktif = true;
    if (kunci == null) {
      PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
      kunci = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ourworld:musik");
      kunci.setReferenceCounted(false);
      kunci.acquire(); // tanpa batas waktu: dilepas hanya saat layanan berhenti (musik dijeda)
    }
    return START_NOT_STICKY;
  }

  @Override public void onDestroy() {
    aktif = false;
    try { if (kunci != null && kunci.isHeld()) kunci.release(); } catch (Exception e) { }
    kunci = null;
    stopForeground(true);
    super.onDestroy();
  }

  @Override public IBinder onBind(Intent intent) { return null; }
}
