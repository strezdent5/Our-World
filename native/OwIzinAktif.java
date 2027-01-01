package com.kita.ourworld;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;

/**
 * owFGSFIX (2027-01-01): Android 14+ (targetSdk 35) menolak OwHp mendaftarkan tipe foreground service
 * "camera"/"microphone" kecuali proses aplikasi sedang di status "di depan" (ada activity yang resumed)
 * SAAT ITU JUGA - lihat owKAMERAFIX di OwHp.tampil(). Activity ini HANYA jembatan sekejap: tidak ada isi
 * yang terlihat (transparan, tidak bisa disentuh), tidak mengubah apa pun di layar ayangg selain
 * kemungkinan layar menyala sebentar di beberapa OEM - jauh berbeda dari OwHpActivity (dipakai untuk
 * mode "curi" dan layar tanya Izinkan/Tolak yang memang harus terlihat). Ditutup sendiri otomatis.
 */
public class OwIzinAktif extends Activity {
  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
    if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(false); }
    // owDIAG: kalau OwHp sudah mati lagi (timeout/dibunuh OS) sebelum activity ini sempat resume, tidak
    // ada yang perlu dilakukan di sini - OwHp sendiri yang menjadwalkan lanjutannya lewat bawaKeDepan().
    new Handler(Looper.getMainLooper()).postDelayed(this::finish, 300);
  }
}
