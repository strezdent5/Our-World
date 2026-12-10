package com.kita.ourworld;

import androidx.annotation.NonNull;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

// Menerima push notifikasi (isi pesan terenkripsi) dan token FCM perangkat ini.
public class OwFcmService extends FirebaseMessagingService {

  @Override public void onNewToken(@NonNull String token) {
    try { OwService.onToken(getApplicationContext(), token); } catch (Exception e) { }
  }

  @Override public void onMessageReceived(@NonNull RemoteMessage msg) {
    // Isi chat ada di data "d" (terenkripsi). Kalau tidak ada (aplikasi pengirim versi lama), cek database.
    try {
      String d = msg.getData().get("d");
      if (d != null) OwService.showPush(getApplicationContext(), d);
      else OwService.pollOnce(getApplicationContext());
    } catch (Exception e) { }
  }
}
