package com.kita.ourworld;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.os.BatteryManager;
import android.os.ParcelUuid;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONObject;

/** Tambahan Shota: kirim push dari latar, posisi HP, jejak, Bluetooth panas-dingin, dan kunci Our World. */
@SuppressWarnings("MissingPermission")
class OwHpLain {
  private static final ParcelUuid TANDA = ParcelUuid.fromString("7b1f0a52-3c1d-4f7e-9a51-0c6a2d9e4b10");

  private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("ow", 0); }

  // ---------- push ke pasangan tanpa membuka aplikasi (alamat dititipkan halaman) ----------
  static boolean push(Context c, JSONObject ex) {
    HttpURLConnection h = null;
    try {
      SharedPreferences p = prefs(c);
      String mk = p.getString("mk", null), titip = p.getString("hpPush", null);
      if (mk == null || titip == null) return false;
      JSONObject q = new JSONObject(titip), body = new JSONObject(q.getString("body"));
      ex.put("l", new JSONArray()).put("t", System.currentTimeMillis());
      body.put("d", OwService.encLive(new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"), ex));
      h = (HttpURLConnection) new URL(q.getString("url")).openConnection();
      h.setConnectTimeout(8000);
      h.setReadTimeout(12000);
      h.setRequestMethod("POST");
      h.setDoOutput(true);
      h.setRequestProperty("Content-Type", "application/json");
      h.setRequestProperty("x-push-secret", q.getString("secret"));
      try (OutputStream out = h.getOutputStream()) { out.write(body.toString().getBytes("UTF-8")); }
      int k = h.getResponseCode();
      return k >= 200 && k < 300;
    } catch (Exception e) {
      return false;
    } finally { if (h != null) h.disconnect(); }
  }

  /** Rekaman suara pencari ("Aku di sini!"); null kalau belum ada. Panggil di luar thread utama. */
  static byte[] suaraPencari(Context c) {
    try {
      SharedPreferences p = prefs(c);
      String mk = p.getString("mk", null);
      if (mk == null) return null;
      String d = OwService.rtdbGet("hp_" + OwService.room(mk) + "_" + (3 - p.getInt("who", 1)) + "_v");
      if (d == null) return null;
      String[] ab = d.split("\\.");
      Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
      ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"),
          new GCMParameterSpec(128, Base64.decode(ab[0], Base64.DEFAULT)));
      String au = new JSONObject(new String(ci.doFinal(Base64.decode(ab[1], Base64.DEFAULT)), "UTF-8")).optString("au");
      return au.length() == 0 ? null : Base64.decode(au, Base64.DEFAULT);
    } catch (Exception e) { return null; }
  }

  // ---------- posisi HP ----------
  private static SensorManager sm;
  private static float z = 99, terang = -1, dekat = -1, batasDekat = 1;
  private static long gerakPada;
  private static final SensorEventListener sensor = new SensorEventListener() {
    @Override public void onSensorChanged(SensorEvent e) {
      int t = e.sensor.getType();
      if (t == Sensor.TYPE_ACCELEROMETER) {
        z = e.values[2];
        double g = Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
        // getaran dari HP sendiri juga terbaca, jadi ambangnya dibuat tinggi
        if (Math.abs(g - 9.81) > 4) gerakPada = System.currentTimeMillis();
      } else if (t == Sensor.TYPE_LIGHT) terang = e.values[0];
      else if (t == Sensor.TYPE_PROXIMITY) dekat = e.values[0];
    }
    @Override public void onAccuracyChanged(Sensor s, int a) { }
  };

  static void sensorMulai(Context c) {
    sensorStop();
    sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
    for (int t : new int[]{Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_LIGHT, Sensor.TYPE_PROXIMITY}) {
      Sensor s = sm.getDefaultSensor(t);
      if (s == null) continue;
      if (t == Sensor.TYPE_PROXIMITY) batasDekat = Math.min(5, s.getMaximumRange());
      sm.registerListener(sensor, s, SensorManager.SENSOR_DELAY_NORMAL);
    }
  }

  static void sensorStop() {
    if (sm != null) sm.unregisterListener(sensor);
    sm = null;
    z = 99; terang = -1; dekat = -1; gerakPada = 0;
  }

  static String posisi(Context c) {
    if (sm == null) return "";
    StringBuilder s = new StringBuilder();
    if (z != 99) s.append(z > 7 ? "telentang" : z < -7 ? "tertelungkup" : "miring/berdiri");
    if (dekat >= 0 && dekat < batasDekat) s.append(", ada yang menutupi");
    else if (terang >= 0 && terang < 5) s.append(", di tempat gelap");
    Intent b = c.getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    if (b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) s.append(", sedang dicas");
    if (System.currentTimeMillis() - gerakPada < 8000) s.append(", sedang bergerak");
    return s.toString();
  }

  // ---------- jejak selama Shotami (tersimpan di HP, ikut terkirim saat online) ----------
  static synchronized JSONArray jejak(Context c) {
    try { return new JSONArray(prefs(c).getString("hpJejak", "[]")); } catch (Exception e) { return new JSONArray(); }
  }

  static synchronized void catat(Context c, Location l) {
    try {
      if (l.getAccuracy() > 100) return;
      long id = prefs(c).getLong("hpCuri", 0);
      JSONArray j = prefs(c).getLong("hpJejakId", 0) == id ? jejak(c) : new JSONArray();
      if (j.length() > 0) {
        JSONArray u = j.getJSONArray(j.length() - 1);
        float[] m = new float[1];
        Location.distanceBetween(u.getDouble(0), u.getDouble(1), l.getLatitude(), l.getLongitude(), m);
        if (m[0] < 25 || l.getTime() - u.getLong(2) < 20000) return;
      }
      j.put(new JSONArray().put(l.getLatitude()).put(l.getLongitude()).put(l.getTime()));
      while (j.length() > 200) j.remove(0);
      prefs(c).edit().putString("hpJejak", j.toString()).putLong("hpJejakId", id).apply();
    } catch (Exception e) { }
  }

  // ---------- Bluetooth panas-dingin ----------
  private static BluetoothLeAdvertiser siar;
  private static BluetoothLeScanner pindai;
  private static volatile int sinyal;
  private static volatile long sinyalPada;
  private static final AdvertiseCallback siarCb = new AdvertiseCallback() { };
  private static final ScanCallback pindaiCb = new ScanCallback() {
    @Override public void onScanResult(int jenis, ScanResult r) {
      int v = r.getRssi();
      boolean baru = System.currentTimeMillis() - sinyalPada > 4000;
      sinyal = baru ? v : (sinyal * 2 + v) / 3; // dihaluskan
      sinyalPada = System.currentTimeMillis();
    }
  };

  private static BluetoothAdapter bt(Context c) {
    BluetoothManager m = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
    BluetoothAdapter a = m == null ? null : m.getAdapter();
    return a != null && a.isEnabled() ? a : null;
  }

  static void siarMulai(Context c) {
    try {
      siarStop();
      BluetoothAdapter a = bt(c);
      if (a == null) return;
      siar = a.getBluetoothLeAdvertiser();
      if (siar == null) return;
      siar.startAdvertising(new AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
              .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(false).build(),
          new AdvertiseData.Builder().addServiceUuid(TANDA).build(), siarCb);
    } catch (Exception e) { siar = null; }
  }

  static void siarStop() {
    try { if (siar != null) siar.stopAdvertising(siarCb); } catch (Exception e) { }
    siar = null;
  }

  static boolean pindaiMulai(Context c) {
    try {
      pindaiStop();
      BluetoothAdapter a = bt(c);
      if (a == null) return false;
      pindai = a.getBluetoothLeScanner();
      pindai.startScan(Collections.singletonList(new ScanFilter.Builder().setServiceUuid(TANDA).build()),
          new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), pindaiCb);
      return true;
    } catch (Exception e) { pindai = null; return false; }
  }

  static void pindaiStop() {
    try { if (pindai != null) pindai.stopScan(pindaiCb); } catch (Exception e) { }
    pindai = null;
    sinyalPada = 0;
  }

  /** Kekuatan sinyal (dBm, negatif); 0 kalau HP pasangan tidak terdeteksi. */
  static int sinyal() { return System.currentTimeMillis() - sinyalPada < 5000 ? sinyal : 0; }

  // ---------- kunci Our World selama Shotami ----------
  static void kunci(final Activity a) {
    // owJUJUR (2026-12-28): diaktifkan lagi - saat Shotami aktif, HP ayangg menampilkan layar penuh ini
    // (jujur, tidak bisa ditutup diam-diam) supaya pemiliknya tahu kamera/mikrofon sedang dipakai.
    if (a == null) return;
    a.runOnUiThread(() -> {
      ViewGroup akar = (ViewGroup) a.findViewById(android.R.id.content);
      if (akar == null) return;
      View lama = akar.findViewWithTag("owKunci");
      if (!OwFoto.modeCuri(a)) { if (lama != null) akar.removeView(lama); return; }
      if (lama != null) return;
      TextView t = new TextView(a);
      t.setTag("owKunci");
      t.setText("HP ini hilang\n\nOur World terkunci.\nTolong kembalikan ke pemiliknya."
          + (OwFoto.diizinkan(a) ? "\n\nKamera aktif." : "") + (OwRekam.diizinkan(a) ? "\nSuara direkam." : ""));
      t.setTextSize(20);
      t.setTextColor(0xffffffff);
      t.setBackgroundColor(0xff13265a);
      t.setGravity(Gravity.CENTER);
      t.setPadding(64, 64, 64, 64);
      t.setElevation(1000f);
      t.setOnClickListener(v -> OwFoto.mulai(a));
      akar.addView(t, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    });
  }
}
