package com.kita.ourworld;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Layanan latar depan (tipe mediaPlayback) supaya musik tetap jalan saat aplikasi di latar belakang.
 * Layanan ini tidak memutar suara sendiri: suara tetap dari pemutar di dalam aplikasi.
 * Tugasnya: menjaga proses aplikasi tetap hidup, dan menampilkan notifikasi media gaya Spotify
 * (MediaSession + MediaStyle): judul, penyanyi, gambar lagu, tombol sebelumnya / putar-jeda / berikutnya
 * dan tombol "Buka musik". HP yang punya pulau/Now Bar (HyperOS, One UI) menampilkannya sendiri dari
 * MediaSession ini; HP lain otomatis menampilkannya sebagai notifikasi biasa.
 * Tombol di notifikasi diteruskan ke halaman lewat window.owMusikCmd('prev'|'play'|'pause'|'next').
 */
public class OwMusic extends Service {
  static volatile boolean aktif = false;
  // info terbaru dari halaman (dibaca saat layanan mulai dan tiap ada pembaruan)
  private static volatile String sJudul = "", sPenyanyi = "", sId = "";
  private static volatile boolean sMain = true;
  private static volatile int sPos = 0, sDur = 0;

  private PowerManager.WakeLock kunci;
  private MediaSession sesi;
  private boolean fg = false;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private String judul = "", penyanyi = "", idVid = "";
  private boolean main = true;
  private int pos = 0, dur = 0;
  private Bitmap art;

  static void mulai(Context c, String judul) {
    try {
      if (judul != null && !judul.isEmpty() && sJudul.isEmpty()) sJudul = judul;
      Intent in = new Intent(c, OwMusic.class);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(in); else c.startService(in);
    } catch (Exception e) { }
  }

  static void info(Context c, String judul, String penyanyi, String id, boolean main, int pos, int dur) {
    sJudul = judul == null ? "" : judul;
    sPenyanyi = penyanyi == null ? "" : penyanyi;
    sId = id == null ? "" : id;
    sMain = main;
    sPos = Math.max(0, pos);
    sDur = Math.max(0, dur);
    if (!aktif) return; // kalau layanan belum jalan, nilai ini dibaca saat layanan mulai
    try { c.startService(new Intent(c, OwMusic.class).setAction("ow.INFO")); } catch (Exception e) { }
  }

  static void berhenti(Context c) {
    try { c.stopService(new Intent(c, OwMusic.class)); } catch (Exception e) { }
  }

  @Override public int onStartCommand(Intent intent, int flags, int startId) {
    String aksi = intent != null ? intent.getAction() : null;
    if (aksi != null) {
      if (!aktif) { stopSelf(); return START_NOT_STICKY; }
      if (aksi.equals("ow.PREV")) kirim("prev");
      else if (aksi.equals("ow.NEXT")) kirim("next");
      else if (aksi.equals("ow.PLAY")) kirim("play");
      else if (aksi.equals("ow.PAUSE")) kirim("pause");
      else if (aksi.equals("ow.INFO")) { ambilInfo(); bangun(); }
      return START_NOT_STICKY;
    }
    ambilInfo();
    bangun();
    aktif = true;
    if (kunci == null) {
      PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
      kunci = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ourworld:musik");
      kunci.setReferenceCounted(false);
      kunci.acquire(); // tanpa batas waktu: dilepas hanya saat layanan berhenti
    }
    return START_NOT_STICKY;
  }

  private void kirim(String perintah) {
    MainActivity.js("window.owMusikCmd&&owMusikCmd('" + perintah + "')");
  }

  private void ambilInfo() {
    String idBaru = sId;
    judul = sJudul; penyanyi = sPenyanyi; main = sMain; pos = sPos; dur = sDur;
    if (!idBaru.equals(idVid)) {
      idVid = idBaru;
      art = null;
      if (!idVid.isEmpty()) ambilArt(idVid);
    }
  }

  // gambar lagu diambil dari YouTube di utas terpisah, lalu notifikasi diperbarui
  private void ambilArt(final String id) {
    new Thread(() -> {
      try {
        HttpURLConnection h = (HttpURLConnection) new URL("https://i.ytimg.com/vi/" + id + "/mqdefault.jpg").openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(8000);
        InputStream is = h.getInputStream();
        Bitmap bm = BitmapFactory.decodeStream(is);
        is.close();
        if (bm == null) return;
        int s = Math.min(bm.getWidth(), bm.getHeight());
        final Bitmap kotak = Bitmap.createBitmap(bm, (bm.getWidth() - s) / 2, (bm.getHeight() - s) / 2, s, s);
        ui.post(() -> {
          if (aktif && id.equals(idVid)) { art = kotak; bangun(); }
        });
      } catch (Exception e) { }
    }).start();
  }

  private PendingIntent bukaMusik(int kode) {
    Intent buka = new Intent(this, MainActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra("ow_musik", true);
    return PendingIntent.getActivity(this, kode, buka, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  private Notification.Action tombol(int ikon, String nama, String aksi, int kode) {
    PendingIntent pi = PendingIntent.getService(this, kode, new Intent(this, OwMusic.class).setAction(aksi),
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    return new Notification.Action.Builder(Icon.createWithResource(this, ikon), nama, pi).build();
  }

  private void bangun() {
    try {
      NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
      if (Build.VERSION.SDK_INT >= 26)
        nm.createNotificationChannel(new NotificationChannel("ow_musik", "Musik", NotificationManager.IMPORTANCE_LOW));
      String t = judul.isEmpty() ? "Sedang memutar musik" : judul;
      String p = penyanyi.isEmpty() ? "Our World" : penyanyi;

      if (sesi == null) {
        sesi = new MediaSession(this, "OurWorld");
        sesi.setCallback(new MediaSession.Callback() {
          @Override public void onPlay() { kirim("play"); }
          @Override public void onPause() { kirim("pause"); }
          @Override public void onSkipToNext() { kirim("next"); }
          @Override public void onSkipToPrevious() { kirim("prev"); }
        });
        sesi.setActive(true);
      }
      MediaMetadata.Builder mb = new MediaMetadata.Builder()
          .putString(MediaMetadata.METADATA_KEY_TITLE, t)
          .putString(MediaMetadata.METADATA_KEY_ARTIST, p)
          .putLong(MediaMetadata.METADATA_KEY_DURATION, dur * 1000L);
      if (art != null) {
        mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        mb.putBitmap(MediaMetadata.METADATA_KEY_ART, art);
      }
      sesi.setMetadata(mb.build());
      sesi.setPlaybackState(new PlaybackState.Builder()
          .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
              | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
          .setState(main ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, pos * 1000L, main ? 1f : 0f)
          .build());

      Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "ow_musik") : new Notification.Builder(this);
      b.setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(t).setContentText(p)
          .setContentIntent(bukaMusik(4)).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
          .setVisibility(Notification.VISIBILITY_PUBLIC);
      if (art != null) b.setLargeIcon(art);
      b.addAction(tombol(android.R.drawable.ic_media_previous, "Sebelumnya", "ow.PREV", 11));
      if (main) b.addAction(tombol(android.R.drawable.ic_media_pause, "Jeda", "ow.PAUSE", 12));
      else b.addAction(tombol(android.R.drawable.ic_media_play, "Putar", "ow.PLAY", 12));
      b.addAction(tombol(android.R.drawable.ic_media_next, "Berikutnya", "ow.NEXT", 13));
      b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_view), "Buka musik", bukaMusik(5)).build());
      b.setStyle(new Notification.MediaStyle().setMediaSession(sesi.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
      Notification n = b.build();

      if (!fg) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(3, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(3, n);
        fg = true;
      } else {
        nm.notify(3, n);
      }
    } catch (Exception e) {
      if (!fg) { stopSelf(); }
    }
  }

  // aplikasi ditutup paksa dari daftar aplikasi terbaru: hentikan layanan
  @Override public void onTaskRemoved(Intent rootIntent) {
    stopSelf();
    super.onTaskRemoved(rootIntent);
  }

  @Override public void onDestroy() {
    aktif = false;
    try { if (kunci != null && kunci.isHeld()) kunci.release(); } catch (Exception e) { }
    kunci = null;
    try { if (sesi != null) { sesi.setActive(false); sesi.release(); } } catch (Exception e) { }
    sesi = null;
    fg = false;
    stopForeground(true);
    super.onDestroy();
  }

  @Override public IBinder onBind(Intent intent) { return null; }
}
