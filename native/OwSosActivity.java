package com.kita.ourworld;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Layar SOS di atas layar kunci (desain kartu bawah). */
public class OwSosActivity extends Activity {
  private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

  private GradientDrawable bulat(int warna, int r) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(warna);
    g.setCornerRadius(dp(r));
    return g;
  }

  private TextView teks(LinearLayout ke, String s, int sp, int warna, boolean tebal) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(sp);
    t.setTextColor(warna);
    t.setGravity(Gravity.CENTER);
    if (tebal) t.setTypeface(Typeface.DEFAULT_BOLD);
    ke.addView(t, new LinearLayout.LayoutParams(-1, -2));
    return t;
  }

  private void tombol(LinearLayout ke, String s, int latar, int warna, View.OnClickListener k) {
    TextView t = teks(ke, s, 16, warna, true);
    t.setBackground(bulat(latar, 99));
    t.setPadding(0, dp(16), 0, dp(16));
    ((LinearLayout.LayoutParams) t.getLayoutParams()).topMargin = dp(10);
    t.setOnClickListener(k);
  }

  private void bukaApp(String extra) {
    startActivity(new Intent(this, MainActivity.class).putExtra(extra, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
  }

  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
    else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    tampil();
  }

  @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); tampil(); }

  private void tampil() {
    final String nama = getIntent().getStringExtra("nama");
    final long t = getIntent().getLongExtra("t", System.currentTimeMillis());
    final double la = getIntent().getDoubleExtra("la", 0), ln = getIntent().getDoubleExtra("ln", 0);
    int navy = Color.rgb(19, 38, 90), merah = Color.rgb(216, 54, 76);

    LinearLayout latar = new LinearLayout(this);
    latar.setOrientation(LinearLayout.VERTICAL);
    latar.setGravity(Gravity.BOTTOM);
    latar.setBackgroundColor(Color.rgb(124, 135, 163));

    LinearLayout kartu = new LinearLayout(this);
    kartu.setOrientation(LinearLayout.VERTICAL);
    GradientDrawable g = bulat(Color.WHITE, 32);
    g.setCornerRadii(new float[]{dp(32), dp(32), dp(32), dp(32), 0, 0, 0, 0});
    kartu.setBackground(g);
    kartu.setPadding(dp(22), dp(26), dp(22), dp(36));

    teks(kartu, "SOS", 34, merah, true);
    teks(kartu, nama + " butuh bantuan", 22, navy, true);
    teks(kartu, "Dikirim pukul " + new java.text.SimpleDateFormat("HH.mm", java.util.Locale.US).format(new java.util.Date(t)),
        14, Color.rgb(107, 120, 154), false).setPadding(0, dp(4), 0, dp(14));

    tombol(kartu, "Telepon sekarang", merah, Color.WHITE, v -> { OwSos.berhenti(this); bukaApp("ow_sos_telp"); finish(); });
    tombol(kartu, "Buka peta", navy, Color.WHITE, v -> {
      OwSos.berhenti(this);
      boolean ada = la != 0 || ln != 0;
      try {
        if (!ada) throw new Exception();
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + la + "," + ln + "?q=" + la + "," + ln)));
      } catch (Exception e) { bukaApp("ow_brum"); }
      finish();
    });
    tombol(kartu, "Matikan dering", Color.rgb(238, 241, 248), navy, v -> { OwSos.berhenti(this); finish(); });

    latar.addView(kartu, new LinearLayout.LayoutParams(-1, -2));
    setContentView(latar);
  }
}
