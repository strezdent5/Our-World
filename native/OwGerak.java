package com.kita.ourworld;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;

// owGERAK (2026-12-30): dipanggil dari OwHp.perintah() untuk aksi "status1" (Cufanda > Status HP).
// Mengambil sampel akselometer singkat lalu membandingkan besarnya terhadap gravitasi bumi untuk
// menyimpulkan HP sedang diam di meja atau sedang dibawa/digoyang. Tidak menyentuh izin baru:
// akselometer bawaan tidak termasuk izin runtime Android.
final class OwGerak {
  private static final double GRAVITASI = 9.80665; // m/s^2standar
  // Deviasi di atas ini dianggap gerakan nyata. HP diam di meja biasanya berdeviasi < 0.3 m/s^2
  // (getaran sensor); dipegang tangan atau berjalan kaki biasanya > 1.5 m/s^2.
  static final double AMBANG_BERGERAK = 1.5;

  private OwGerak() { }

  /**
   * Mengembalikan {deviasiMaksimum, deviasiRerata} dalam m/s^2, diukur selama jendelaMs
   * (dibatasi 50-1000ms). null kalau sensor tidak ada di perangkat ini atau tidak ada sampel
   * yang masuk sama sekali (fail closed: UI menampilkan "-", bukan angka palsu).
   */
  static double[] ukur(Context c, long jendelaMs) {
    SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
    if (sm == null) return null;
    Sensor sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
    if (sensor == null) return null;

    // registerListener butuh thread dengan Looper siap; thread pemanggil (FCM/worker) belum
    // tentu punya satu, jadi dibuatkan HandlerThread khusus supaya sampel pasti sampai.
    HandlerThread ht = new HandlerThread("ow-gerak");
    ht.start();
    final double[] maks = {0};
    final double[] total = {0};
    final int[] jumlah = {0};
    SensorEventListener dengar = new SensorEventListener() {
      @Override public void onSensorChanged(SensorEvent e) {
        double mag = Math.sqrt((double) e.values[0] * e.values[0]
            + (double) e.values[1] * e.values[1] + (double) e.values[2] * e.values[2]);
        double dev = Math.abs(mag - GRAVITASI);
        synchronized (maks) {
          if (dev > maks[0]) maks[0] = dev;
          total[0] += dev;
          jumlah[0]++;
        }
      }
      @Override public void onAccuracyChanged(Sensor s, int akurasi) { }
    };

    try {
      Handler h = new Handler(ht.getLooper());
      if (!sm.registerListener(dengar, sensor, SensorManager.SENSOR_DELAY_GAME, h)) return null;
      try {
        Thread.sleep(Math.max(50, Math.min(jendelaMs, 1000)));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    } finally {
      sm.unregisterListener(dengar);
      ht.quitSafely();
    }

    synchronized (maks) {
      if (jumlah[0] == 0) return null; // terdaftar tapi tidak ada sampel masuk -> anggap tidak tersedia
      return new double[]{maks[0], total[0] / jumlah[0]};
    }
  }
}
