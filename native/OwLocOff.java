package com.kita.ourworld;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Mengirim kabar "berhenti brum brum" begitu internet ada lagi, walau aplikasi sudah ditutup. */
public class OwLocOff extends JobService {
  static void jadwalkan(Context c) {
    try {
      ((JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE)).schedule(
          new JobInfo.Builder(71, new ComponentName(c, OwLocOff.class))
              .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
              .setBackoffCriteria(30000, JobInfo.BACKOFF_POLICY_LINEAR)
              .build());
    } catch (Exception e) { }
  }

  @Override public boolean onStartJob(final JobParameters j) {
    new Thread(() -> jobFinished(j, !OwLoc.kirimOff(getApplicationContext()))).start();
    return true;
  }

  @Override public boolean onStopJob(JobParameters j) { return true; }
}
