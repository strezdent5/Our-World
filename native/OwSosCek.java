package com.kita.ourworld;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Memeriksa SOS pasangan tiap 15 menit (saat ada internet), tetap aktif sesudah HP dinyalakan ulang. */
public class OwSosCek extends JobService {
  static void jadwalkan(Context c) {
    try {
      JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
      for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == 72) return;
      js.schedule(new JobInfo.Builder(72, new ComponentName(c, OwSosCek.class))
          .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
          .setPeriodic(15 * 60 * 1000L)
          .setPersisted(true)
          .build());
    } catch (Exception e) { }
  }

  @Override public boolean onStartJob(final JobParameters j) {
    new Thread(() -> { OwSosData.periksa(getApplicationContext()); jobFinished(j, false); }).start();
    return true;
  }

  @Override public boolean onStopJob(JobParameters j) { return false; }
}
