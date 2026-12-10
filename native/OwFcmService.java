package com.kita.ourworld;

import androidx.annotation.NonNull;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

// Menerima push notifikasi (sinyal "ada pesan baru" saja, tanpa isi pesan) dan token FCM perangkat ini.
public class OwFcmService extends FirebaseMessagingService {

  @Override public void onNewToken(@NonNull String token) {
    try { OwService.onToken(getApplicationContext(), token); } catch (Exception e) { }
  }

  @Override public void onMessageReceived(@NonNull RemoteMessage msg) {
    // Pesan push cuma sinyal; ambil & cek pesan sebenarnya sendiri (sama seperti layanan latar belakang),
    // lalu tampilkan notifikasi kalau memang ada pesan baru.
    try { OwService.pollOnce(getApplicationContext(), true); } catch (Exception e) { }
  }
}
