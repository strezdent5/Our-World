package com.kita.ourworld;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/** Jaring pengaman untuk foto Album/profil + dokumen status gabungan (s_ROOM): tiap kali
 *  halaman mau menulis sebuah dokumen ke database, salinannya JUGA dititipkan ke sini lewat
 *  file (bukan SharedPreferences seperti OwKirim, karena foto bisa beberapa MB). Kalau
 *  halaman/app keburu ditutup, data app dihapus, atau sinyal hilang sebelum kiriman dari
 *  JS selesai, Android tetap mengirimkannya di latar belakang lewat JobScheduler.
 *  Beda dari OwKirim (khusus SOS/SudahSampai/Kabar dengan bentuk "isi" baku): kelas ini
 *  generik, menyimpan {doc, isi} apa adanya dan menulis langsung ke path RTDB yang sudah
 *  dihitung halaman (mis. "p_"+ROOM+"_"+id atau "s_"+ROOM). */
public class OwFotoKirim extends JobService {
  private static final Object KIRIM = new Object();

  private static File dir(Context c) {
    File d = new File(c.getApplicationContext().getFilesDir(), "owFotoQ");
    d.mkdirs();
    return d;
  }

  private static String aman(String doc) {
    return Base64.encodeToString(doc.getBytes(), Base64.NO_WRAP | Base64.URL_SAFE);
  }

  /** Dipanggil dari halaman tiap kali mau menulis {doc, isi} ke database (dipanggil
   *  SEBELUM/bersamaan dengan percobaan fetch() di halaman, bukan sesudahnya, supaya
   *  tetap tersimpan di sini walau fetch() di halaman tidak sempat jalan sama sekali). */
  static void tambah(Context c, String doc, String isiJson) {
    final Context app = c.getApplicationContext();
    try {
      JSONObject o = new JSONObject();
      o.put("doc", doc);
      o.put("isi", new JSONObject(isiJson));
      File tmp = new File(dir(app), aman(doc) + ".tmp");
      try (FileOutputStream out = new FileOutputStream(tmp)) {
        out.write(o.toString().getBytes("UTF-8"));
      }
      tmp.renameTo(new File(dir(app), aman(doc)));
    } catch (Exception e) { return; }
    jadwalkan(app);
  }

  /** Dipanggil dari halaman kalau kiriman doc itu sudah dipastikan sukses sendiri lewat
   *  fetch() biasa, biar tidak dikirim dua kali oleh Android nanti (hemat kuota/baterai). */
  static void hapus(Context c, String doc) {
    new File(dir(c.getApplicationContext()), aman(doc)).delete();
  }

  static void jadwalkan(Context c) {
    try {
      ((JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE)).schedule(
          new JobInfo.Builder(74, new ComponentName(c, OwFotoKirim.class))
              .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
              .setMinimumLatency(15000)
              .setBackoffCriteria(30000, JobInfo.BACKOFF_POLICY_LINEAR)
              .setPersisted(true)
              .build());
    } catch (Exception e) { }
  }

  /** true = antrean sudah kosong. Harus dipanggil di luar thread utama. */
  static boolean kirimSemua(Context c) {
    synchronized (KIRIM) {
      File[] files = dir(c).listFiles();
      if (files == null || files.length == 0) return true;
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      String mk = p.getString("mk", null);
      if (mk == null) return false; // belum ada kunci (belum login) - coba lagi nanti, jangan hapus
      boolean beres = true;
      for (File f : files) {
        if (!f.getName().endsWith(".tmp")) {
          try {
            StringBuilder sb = new StringBuilder();
            try (FileInputStream in = new FileInputStream(f)) {
              byte[] buf = new byte[8192];
              int n;
              while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
            }
            JSONObject o = new JSONObject(sb.toString());
            SecretKeySpec key = new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES");
            String enc = OwService.encLive(key, o.getJSONObject("isi"));
            if (OwService.rtdbPut(o.getString("doc"), enc)) f.delete();
            else beres = false;
          } catch (Exception e) { beres = false; }
        }
      }
      return beres;
    }
  }

  @Override public boolean onStartJob(final JobParameters j) {
    new Thread(() -> jobFinished(j, !kirimSemua(getApplicationContext()))).start();
    return true;
  }

  @Override public boolean onStopJob(JobParameters j) { return true; }
}
