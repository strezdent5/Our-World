package com.kita.ourworld;

import android.app.*;
import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.*;

/** Dering panggilan masuk/keluar dan pilihan speaker/earpiece. */
public class OwCall {
  private static Ringtone ring;
  private static ToneGenerator tone;
  static volatile boolean speakerOn;

  static void incoming(Context c, String name, boolean video) {
    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    Uri snd = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel ch = new NotificationChannel("ow_call", "Panggilan masuk", NotificationManager.IMPORTANCE_HIGH);
      ch.setSound(snd, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build());
      ch.enableVibration(true);
      ch.setVibrationPattern(new long[]{0, 800, 600, 800});
      nm.createNotificationChannel(ch);
    }
    Intent in = new Intent(c, MainActivity.class).putExtra("ow_call", true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    PendingIntent pi = PendingIntent.getActivity(c, 3, in, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, "ow_call")
        : new Notification.Builder(c).setSound(snd).setPriority(Notification.PRIORITY_MAX);
    b.setSmallIcon(android.R.drawable.sym_call_incoming).setContentTitle(name)
        .setContentText(video ? "Video call masuk, ketuk untuk buka" : "Panggilan masuk, ketuk untuk buka")
        .setCategory(Notification.CATEGORY_CALL).setContentIntent(pi).setFullScreenIntent(pi, true).setAutoCancel(true);
    if (Build.VERSION.SDK_INT >= 26) b.setTimeoutAfter(45000);
    Notification n = b.build();
    n.flags |= Notification.FLAG_INSISTENT;
    c.getSharedPreferences("ow", 0).edit().putLong("callAt", System.currentTimeMillis()).apply();
    nm.notify(3, n);
  }

  static void cancel(Context c) { ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(3); }

  static void forget(Context c) { c.getSharedPreferences("ow", 0).edit().remove("callAt").apply(); }

  /** Kunci masuk "mk:who", HANYA diberikan selagi ada panggilan masuk (maks 60 detik). */
  static String boot(Context c) {
    SharedPreferences p = c.getSharedPreferences("ow", 0);
    String mk = p.getString("mk", null);
    if (mk == null || System.currentTimeMillis() - p.getLong("callAt", 0) > 60000) return "";
    return mk + ":" + p.getInt("who", 1);
  }

  /** mode: 0 diam, 1 dering masuk, 2 nada sambung */
  static synchronized void sound(Context c, int mode) {
    try {
      if (ring != null) { ring.stop(); ring = null; }
      if (tone != null) { tone.release(); tone = null; }
      if (mode == 1) {
        ring = RingtoneManager.getRingtone(c, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
        if (Build.VERSION.SDK_INT >= 28) ring.setLooping(true);
        ring.play();
      } else if (mode == 2) {
        tone = new ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60);
        tone.startTone(ToneGenerator.TONE_SUP_RINGTONE);
      }
    } catch (Exception e) { }
  }

  static void speaker(Context c, boolean on) {
    speakerOn = on;
    AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    am.setMode(AudioManager.MODE_IN_COMMUNICATION);
    if (Build.VERSION.SDK_INT >= 31) {
      int want = on ? AudioDeviceInfo.TYPE_BUILTIN_SPEAKER : AudioDeviceInfo.TYPE_BUILTIN_EARPIECE;
      for (AudioDeviceInfo d : am.getAvailableCommunicationDevices())
        if (d.getType() == want) { am.setCommunicationDevice(d); break; }
    } else am.setSpeakerphoneOn(on);
  }

  static void audioEnd(Context c) {
    speakerOn = false;
    AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice(); else am.setSpeakerphoneOn(false);
    am.setMode(AudioManager.MODE_NORMAL);
  }
}
