package com.kita.ourworld;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import org.json.JSONObject;

/** Cek baterai tiap 15 menit walau aplikasi tertutup: simpan lokasi terakhir dan beri tahu pasangan. */
public class OwBatre extends JobService {
  static void jadwalkan(Context c) {
    if (!OwHp.boleh(c)) return;
    try {
      JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
      for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == 74) return;
      js.schedule(new JobInfo.Builder(74, new ComponentName(c, OwBatre.class))
          .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
          .setPeriodic(15 * 60 * 1000L)
          .setPersisted(true)
          .build());
    } catch (Exception e) { }
  }

  private static void cek(Context c) {
    try {
      SharedPreferences p = c.getSharedPreferences("ow", 0);
      if (!OwHp.boleh(c) || p.getInt("who", 1) != 1) return;
      Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
      if (b == null) return;
      int persen = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
      if (persen > 20 || b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) { p.edit().remove("hpBatTanda").apply(); return; }
      int tanda = persen <= 5 ? 1 : persen <= 10 ? 2 : 3; // sekali per ambang
      int sudah = p.getInt("hpBatTanda", 0);
      if (sudah != 0 && tanda >= sudah) return;
      OwHp.simpanBaterai(c);
      if (OwHpLain.push(c, new JSONObject().put("bb", "batre").put("bt", persen)))
        p.edit().putInt("hpBatTanda", tanda).apply();
    } catch (Exception e) { }
  }

  @Override public boolean onStartJob(final JobParameters j) {
    new Thread(() -> { cek(getApplicationContext()); jobFinished(j, false); }).start();
    return true;
  }

  @Override public boolean onStopJob(JobParameters j) { return false; }
}
