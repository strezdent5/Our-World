package com.kita.ourworld;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;

/** owFGSJEMBATAN (2027-01-01): activity transparan, dipanggil HANYA lewat full-screen-intent pada
  * notifikasi OwHp (lihat OwHp.tampil()) - bukan startActivity() langsung dari Service, yang ditolak
  * Android sejak Android 10 kalau proses sedang di latar (itu sebabnya percobaan owFGSFIX yang lama
  * dibatalkan, lihat commit "owFGSFIX: ... - error setelah update"). Full-screen-intent adalah satu-
  * satunya jalur Android yang resmi mengizinkan proses dibawa ke status "di depan" dari latar belakang
  * tanpa sentuhan pengguna sama sekali - persis mekanisme yang dipakai notifikasi panggilan masuk.
  * Begitu activity ini benar-benar resume, beri tahu OwHp lewat jembatanSiap() supaya boleh menaikkan
  * tipe foreground service ke kamera/mikrofon, lalu tutup diri sendiri sekejap kemudian tanpa animasi -
  * tidak ada tampilan apa pun (teks/tombol) yang sempat terlihat, cuma kedipan layar menyala sebentar
  * kalau HP sedang terkunci. */
public class OwFgsJembatan extends Activity {
  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    if (Build.VERSION.SDK_INT >= 27) {
      setShowWhenLocked(true);
      setTurnScreenOn(true);
    } else {
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
          | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
          | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
    }
  }

  @Override protected void onResume() {
    super.onResume();
    OwHp.jembatanSiap(); // proses sekarang "di depan" - OwHp boleh menaikkan tipe kamera/mikrofon
    finish();
    overridePendingTransition(0, 0);
  }
}
