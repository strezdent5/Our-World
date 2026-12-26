package com.kita.ourworld;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Dering darurat SOS: sirene khusus di jalur alarm, volume dipaksa penuh, getar terus. */
public class OwSos extends Service {
  private static final long LAMA = 180000; // berhenti sendiri sesudah 3 menit
  private AudioTrack sirene;
  private Vibrator getar;
  private PowerManager.WakeLock bangun;
  private final Handler jam = new Handler(Looper.getMainLooper());
  private final Runnable habis = this::stopSelf;
  private final Runnable jagaVolume = new Runnable() {
    @Override public void run() { keraskan(); jam.postDelayed(this, 700); }
  };

  static void mulai(Context c, String nama, long t, double la, double ln) {
    Intent i = new Intent(c, OwSos.class).putExtra("nama", nama).putExtra("t", t).putExtra("la", la).putExtra("ln", ln);
    try {
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    } catch (Exception e) { // Android menolak layanan: tetap kirim notifikasi
      OwService.notifySosKeras(c, nama);
    }
  }

  static void berhenti(Context c) { c.stopService(new Intent(c, OwSos.class)); }

  @Override public IBinder onBind(Intent i) { return null; }

  @Override public int onStartCommand(Intent in, int flags, int startId) {
    if (in == null || "ow.DIAM".equals(in.getAction())) { stopSelf(); return START_NOT_STICKY; }
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel ch = new NotificationChannel("ow_sos", "SOS darurat", NotificationManager.IMPORTANCE_HIGH);
      ch.setSound(null, null); // suaranya dari sirene di bawah
      nm.createNotificationChannel(ch);
    }
    String nama = in.getStringExtra("nama");
    Intent layar = new Intent(this, OwSosActivity.class).putExtras(in)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    int tanda = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
    PendingIntent buka = PendingIntent.getActivity(this, 61, layar, tanda);
    PendingIntent diam = PendingIntent.getService(this, 62, new Intent(this, OwSos.class).setAction("ow.DIAM"), tanda);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "ow_sos")
        : new Notification.Builder(this).setPriority(Notification.PRIORITY_MAX);
    b.setSmallIcon(android.R.drawable.stat_sys_warning).setContentTitle("SOS: " + nama + " butuh bantuan")
        .setContentText("Dikirim " + OwSosData.kapan(in.getLongExtra("t", 0)) + ". Ketuk untuk menghubungi dia").setCategory(Notification.CATEGORY_ALARM)
        .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true)
        .setContentIntent(buka).setFullScreenIntent(buka, true)
        .addAction(android.R.drawable.ic_lock_silent_mode, "Matikan dering", diam);
    if (Build.VERSION.SDK_INT >= 29) startForeground(17, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    else startForeground(17, b.build());

    bunyi();
    jam.removeCallbacks(habis);
    jam.postDelayed(habis, LAMA);
    // kalau aplikasi sedang terbuka, halaman menampilkan peringatannya sendiri
    if (OwService.fg) MainActivity.js("window.owSos&&owSos()");
    return START_NOT_STICKY;
  }

  private void bunyi() {
    if (sirene != null) return;
    try {
      bangun = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ourworld:sos");
      bangun.acquire(LAMA + 5000);
    } catch (Exception e) { }
    simpanSuara();
    jagaVolume.run();
    try {
      sirene = buatSirene();
      sirene.play();
    } catch (Exception e) { sirene = null; }
    try {
      getar = (Vibrator) getSystemService(VIBRATOR_SERVICE);
      long[] pola = {0, 700, 250, 700, 250};
      AudioAttributes aa = alarm();
      if (Build.VERSION.SDK_INT >= 26) getar.vibrate(VibrationEffect.createWaveform(pola, 0), aa);
      else getar.vibrate(pola, 0, aa);
    } catch (Exception e) { }
  }

  private static AudioAttributes alarm() {
    return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
  }

  // Nada khas Our World: tiga "bip" tinggi lalu sirene naik-turun, diulang terus.
  private static AudioTrack buatSirene() {
    final int hz = 22050;
    short[] s = new short[hz * 3];
    double fase = 0;
    for (int i = 0; i < s.length; i++) {
      double d = (double) i / hz, f;
      boolean bunyi = true;
      if (d < 0.9) { f = 1760; bunyi = (d % 0.3) < 0.2; }
      else f = 900 + 800 * Math.abs(((d - 0.9) % 0.7) / 0.35 - 1);
      fase += 2 * Math.PI * f / hz;
      double v = Math.sin(fase);
      s[i] = bunyi ? (short) (Math.signum(v) * Math.pow(Math.abs(v), 0.4) * 32000) : 0;
    }
    AudioTrack t = new AudioTrack(alarm(),
        new AudioFormat.Builder().setSampleRate(hz).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
        s.length * 2, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE);
    t.write(s, 0, s.length);
    t.setLoopPoints(0, s.length, -1);
    return t;
  }

  // Ingat volume & mode Jangan Ganggu sebelumnya, supaya bisa dikembalikan.
  private void simpanSuara() {
    SharedPreferences p = getSharedPreferences("ow", 0);
    if (p.contains("sosVol")) return; // masih tersimpan dari sebelumnya
    AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    SharedPreferences.Editor e = p.edit().putInt("sosVol", am.getStreamVolume(AudioManager.STREAM_ALARM));
    if (Build.VERSION.SDK_INT >= 23 && nm.isNotificationPolicyAccessGranted())
      e.putInt("sosDnd", nm.getCurrentInterruptionFilter());
    e.apply();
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

  private void pulihkan() {
    SharedPreferences p = getSharedPreferences("ow", 0);
    if (!p.contains("sosVol")) return;
    try {
      ((AudioManager) getSystemService(AUDIO_SERVICE)).setStreamVolume(AudioManager.STREAM_ALARM, p.getInt("sosVol", 0), 0);
    } catch (Exception e) { }
    try {
      int dnd = p.getInt("sosDnd", 0);
      if (Build.VERSION.SDK_INT >= 23 && dnd > 0)
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).setInterruptionFilter(dnd);
    } catch (Exception e) { }
    p.edit().remove("sosVol").remove("sosDnd").apply();
  }

  @Override public void onDestroy() {
    jam.removeCallbacks(habis);
    jam.removeCallbacks(jagaVolume);
    try { if (sirene != null) { sirene.stop(); sirene.release(); } } catch (Exception e) { }
    sirene = null;
    try { if (getar != null) getar.cancel(); } catch (Exception e) { }
    try { if (bangun != null && bangun.isHeld()) bangun.release(); } catch (Exception e) { }
    pulihkan();
    super.onDestroy();
  }
}
