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
    boolean curi = OwFoto.modeCuri(this);
    l.addView(teks(curi ? "HP ini hilang" : "abii mencari HP ini", 26));
    l.addView(teks(curi ? "Tolong kembalikan ke pemiliknya" : "Lokasi sedang dikirim", 16));
    if (curi && OwFoto.diizinkan(this)) l.addView(teks("Kamera aktif saat layar ini disentuh", 14));
    if (curi && OwRekam.diizinkan(this)) l.addView(teks("Suara direkam saat layar ini disentuh", 14));
    Button ok = new Button(this);
    ok.setText("Ketemu!");
    ok.setTextSize(24);
    ok.setOnClickListener(v -> { OwHp.ketemu(this); finish(); });
    if (!curi) l.addView(ok, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 220));
    setContentView(l);
  }

  @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
    if (e.getAction() == android.view.MotionEvent.ACTION_DOWN && OwFoto.modeCuri(this)) OwFoto.mulai(this);
    return super.dispatchTouchEvent(e);
  }

  @Override protected void onPause() {
    OwFoto.jeda(this);
    super.onPause();
  }
}
