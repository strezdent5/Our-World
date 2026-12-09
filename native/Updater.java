package com.kita.ourworld;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.webkit.WebView;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/**
 * Unduh + pasang update APK.
 * - Unduhan bisa DILANJUTKAN (HTTP Range) dan otomatis dicoba ulang saat sinyal putus/jelek.
 * - Tidak pakai DownloadManager + BroadcastReceiver lagi (receiver itu tidak menerima sinyal "selesai" di Android baru).
 * - APK dicek dulu (rusak / versi lama / tanda tangan beda) sebelum layar pasang dibuka.
 * - Kalau aplikasi sedang di latar belakang saat selesai, muncul notifikasi "ketuk untuk memasang".
 */
public class Updater {
  static volatile WebView wv;       // diisi MainActivity
  static volatile Activity cur;     // Activity yang sedang tampil (null = di latar belakang)
  static volatile boolean pendingInstall = false; // menunggu izin "pasang aplikasi tak dikenal"
  private static volatile String last;            // status terakhir, dikirim ulang saat aplikasi dibuka lagi
  private static final AtomicBoolean busy = new AtomicBoolean(false);

  // ---------- kirim status ke JavaScript (window.owUpd) ----------
  private static void emit(String state, long a, long b, String msg) {
    last = JSONObject.quote(state) + "," + a + "," + b + "," + JSONObject.quote(msg == null ? "" : msg);
    push(last);
  }

  private static void push(final String args) {
    final WebView w = wv;
    if (w == null || args == null) return;
    new Handler(Looper.getMainLooper()).post(new Runnable() {
      @Override public void run() {
        try { w.evaluateJavascript("window.owUpd&&window.owUpd(" + args + ")", null); } catch (Exception e) { }
      }
    });
  }

  static void resync() { push(last); }

  private static File dir(Context c) {
    File d = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
    if (d != null && !d.exists()) d.mkdirs();
    return d;
  }

  // ---------- unduh ----------
  static void download(final Context c, final String url) {
    if (!busy.compareAndSet(false, true)) return;
    last = null;
    new Thread(new Runnable() {
      @Override public void run() {
        try { runDownload(c.getApplicationContext(), url); }
        catch (Throwable t) { emit("error", 1, 0, "Unduhan gagal: " + t.getMessage()); }
        finally { busy.set(false); }
      }
    }).start();
  }

  private static void runDownload(Context c, String url) {
    SharedPreferences p = c.getSharedPreferences("ow", 0);
    File d = dir(c);
    if (d == null) { emit("error", 1, 0, "Penyimpanan HP tidak tersedia."); return; }
    File part = new File(d, "update.apk.part"), fin = new File(d, "update.apk");
    fin.delete();
    if (!url.equals(p.getString("upd_url", ""))) { // versi baru lagi -> mulai dari nol
      part.delete();
      p.edit().putString("upd_url", url).putLong("upd_total", -1).apply();
    }
    long total = p.getLong("upd_total", -1);
    int fails = 0;
    emit("progress", part.exists() ? part.length() : 0, total, "");

    while (true) {
      long have = part.exists() ? part.length() : 0;
      if (total > 0 && have == total) break;            // sudah lengkap
      if (total > 0 && have > total) { part.delete(); have = 0; }
      HttpURLConnection h = null;
      try {
        h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(20000);
        h.setRequestProperty("Accept-Encoding", "identity");
        h.setRequestProperty("User-Agent", "OurWorld");
        if (have > 0) h.setRequestProperty("Range", "bytes=" + have + "-");
        int code = h.getResponseCode();
        if (code == 416) { // sisa unduhan tidak cocok -> ulang dari awal
          part.delete();
          p.edit().putLong("upd_total", -1).apply();
          total = -1;
          continue;
        }
        if (code != 200 && code != 206) throw new java.io.IOException("Server membalas " + code);
        boolean append = (code == 206 && have > 0);
        if (!append && have > 0) { part.delete(); have = 0; } // server mengabaikan Range
        long len = -1;
        try { len = Long.parseLong(h.getHeaderField("Content-Length")); } catch (Exception e) { }
        if (len > 0) {
          total = have + len;
          p.edit().putLong("upd_total", total).apply();
        }
        InputStream in = h.getInputStream();
        FileOutputStream out = new FileOutputStream(part, append);
        try {
          byte[] buf = new byte[32768];
          int n;
          long lastTick = 0;
          while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
            have += n;
            fails = 0; // selama masih ada data masuk, anggap jaringan sehat
            long now = System.currentTimeMillis();
            if (now - lastTick > 300) { lastTick = now; emit("progress", have, total, ""); }
          }
        } finally {
          try { out.close(); } catch (Exception e) { }
          try { in.close(); } catch (Exception e) { }
        }
        emit("progress", have, total, "");
        if (total <= 0 || have >= total) break;          // selesai
        throw new java.io.IOException("Koneksi terputus di tengah unduhan");
      } catch (Exception e) {
        fails++;
        if (fails > 30) { emit("error", 1, 0, "Sinyal terlalu jelek, unduhan belum selesai. Bagian yang sudah terunduh tersimpan, ketuk 'Coba Unduh Lagi' untuk melanjutkan."); return; }
        emit("retry", fails, 0, e.getMessage());
        try { Thread.sleep(Math.min(2000L * fails, 12000L)); } catch (InterruptedException ie) { return; }
      } finally {
        if (h != null) h.disconnect();
      }
    }

    if (!part.renameTo(fin)) { emit("error", 1, 0, "Gagal menyimpan file update."); return; }
    p.edit().remove("upd_url").remove("upd_total").apply();

    String bad = validate(c, fin);
    if (bad != null) { emit("error", bad.startsWith("Tanda tangan") ? 2 : 1, 0, bad); return; }

    emit("ready", 0, 0, "");
    Activity a = cur;
    if (a != null) install(a); else notifyReady(c);
  }

  // ---------- cek APK sebelum dipasang ----------
  @SuppressWarnings("deprecation")
  private static String validate(Context c, File apk) {
    try {
      PackageManager pm = c.getPackageManager();
      int fl = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
      PackageInfo n = pm.getPackageArchiveInfo(apk.getAbsolutePath(), fl);
      if (n == null) return "File update rusak (tidak bisa dibaca). Ketuk 'Coba Unduh Lagi'.";
      if (!c.getPackageName().equals(n.packageName)) return "File update bukan untuk aplikasi ini.";
      PackageInfo o = pm.getPackageInfo(c.getPackageName(), fl);
      long nv = Build.VERSION.SDK_INT >= 28 ? n.getLongVersionCode() : n.versionCode;
      long ov = Build.VERSION.SDK_INT >= 28 ? o.getLongVersionCode() : o.versionCode;
      if (nv < ov) return "Versi update lebih LAMA dari yang terpasang (" + nv + " < " + ov + ").";
      Signature[] ns = sigs(n), os = sigs(o);
      if (ns != null && os != null && ns.length > 0 && os.length > 0) {
        boolean same = false;
        for (Signature x : ns) for (Signature y : os) if (x.equals(y)) same = true;
        if (!same) return "Tanda tangan APK baru BEDA dengan aplikasi yang terpasang, jadi Android menolak update. Hapus aplikasi lama SEKALI saja, lalu pasang APK baru ini. Setelah itu update otomatis aman.";
      }
    } catch (Exception e) { /* kalau pengecekan gagal, biarkan Android yang memutuskan */ }
    return null;
  }

  @SuppressWarnings("deprecation")
  private static Signature[] sigs(PackageInfo i) {
    if (Build.VERSION.SDK_INT >= 28) return i.signingInfo == null ? null : i.signingInfo.getApkContentsSigners();
    return i.signatures;
  }

  // ---------- pasang ----------
  private static String authority(Context c) {
    String a = c.getPackageName() + ".owfileprovider";
    try { if (c.getPackageManager().resolveContentProvider(a, 0) != null) return a; } catch (Exception e) { }
    return c.getPackageName() + ".fileprovider"; // provider bawaan Capacitor
  }

  /** Harus dipanggil dengan Activity yang sedang tampil. */
  static void install(Context c) {
    try {
      File d = dir(c);
      File apk = d == null ? null : new File(d, "update.apk");
      if (apk == null || !apk.exists()) { emit("error", 1, 0, "File update tidak ditemukan. Ketuk 'Coba Unduh Lagi'."); return; }
      if (Build.VERSION.SDK_INT >= 26 && !c.getPackageManager().canRequestPackageInstalls()) {
        pendingInstall = true;
        emit("needperm", 0, 0, "");
        Intent s = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()));
        s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(s);
        return;
      }
      pendingInstall = false;
      Uri uri = FileProvider.getUriForFile(c, authority(c), apk);
      Intent i = new Intent(Intent.ACTION_VIEW);
      i.setDataAndType(uri, "application/vnd.android.package-archive");
      i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
      c.startActivity(i);
      emit("installing", 0, 0, "");
      ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(3);
    } catch (Exception e) {
      emit("error", 1, 0, "Gagal membuka layar pasang: " + e);
    }
  }

  // Aplikasi sedang di latar belakang -> Android melarang membuka layar pasang sendiri, jadi kasih notifikasi.
  private static void notifyReady(Context c) {
    try {
      NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
      if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel("ow_update", "Pembaruan Our World", NotificationManager.IMPORTANCE_HIGH));
      Intent li = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
      if (li == null) return;
      li.putExtra("ow_install", true);
      PendingIntent pi = PendingIntent.getActivity(c, 3, li, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, "ow_update") : new Notification.Builder(c);
      b.setSmallIcon(android.R.drawable.stat_sys_download_done)
          .setContentTitle("Update Our World siap")
          .setContentText("Ketuk untuk memasang pembaruan")
          .setAutoCancel(true).setContentIntent(pi);
      nm.notify(3, b.build());
    } catch (Exception e) { }
  }
}
