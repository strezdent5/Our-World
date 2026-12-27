package com.kita.ourworld;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.ref.WeakReference;

/** Layar di HP yang sedang dicari, tampil di atas layar kunci. */
public class OwHpActivity extends Activity {
  private static WeakReference<OwHpActivity> kini = new WeakReference<>(null);

  static void tutup() {
    OwHpActivity a = kini.get();
    if (a != null) a.runOnUiThread(a::finish);
  }

  private TextView teks(String s, int sp) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(sp);
    t.setTextColor(0xffffffff);
    t.setGravity(Gravity.CENTER);
    t.setPadding(0, 0, 0, 24);
    return t;
  }

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    kini = new WeakReference<>(this);
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    l.setGravity(Gravity.CENTER);
    l.setBackgroundColor(0xff13265a);
    l.setPadding(64, 64, 64, 64);
    l.addView(teks("abii mencari HP ini", 26));
    l.addView(teks("Lokasi sedang dikirim", 16));
    Button ok = new Button(this);
    ok.setText("Ketemu!");
    ok.setTextSize(24);
    ok.setOnClickListener(v -> { OwHp.ketemu(this); finish(); });
    l.addView(ok, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 220));
    setContentView(l);
  }
}
