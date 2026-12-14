package com.kita.ourworld;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

// Tombol "Nanti" pada notifikasi ajakan: cukup tutup notifikasinya.
public class OwAjak extends BroadcastReceiver {
  @Override public void onReceive(Context c, Intent i) {
    ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(14);
  }
}
