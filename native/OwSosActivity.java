package com.kita.ourworld;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.Base64;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;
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
  private double lat, lng;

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
    tampak = this;
    tampil();
  }

  @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); tampil(); }

  static OwSosActivity tampak;

  private void dilihat() { OwSos.berhenti(this); OwSosData.lihat(this, getIntent().getLongExtra("t", 0)); }

  /** Pengirim sudah aman: tutup layar SOS yang sama. */
  static void tutup(final long t) {
    final OwSosActivity a = tampak;
    if (a != null) a.runOnUiThread(() -> { if (a.getIntent().getLongExtra("t", 0) == t) a.finish(); });
  }

  @Override protected void onDestroy() { if (tampak == this) tampak = null; super.onDestroy(); }

  private int sesi; // supaya hasil muat dari SOS lama tidak dipakai

  private void tampil() {
    final String nama = getIntent().getStringExtra("nama");
    final long t = getIntent().getLongExtra("t", System.currentTimeMillis());
    lat = getIntent().getDoubleExtra("la", 0);
    lng = getIntent().getDoubleExtra("ln", 0);
    int navy = Color.rgb(19, 38, 90), merah = Color.rgb(216, 54, 76), muda = Color.rgb(238, 241, 248);

    LinearLayout latar = new LinearLayout(this);
    latar.setOrientation(LinearLayout.VERTICAL);
    latar.setGravity(Gravity.BOTTOM);
    latar.setBackgroundColor(Color.rgb(124, 135, 163));

    LinearLayout kartu = new LinearLayout(this);
    kartu.setOrientation(LinearLayout.VERTICAL);
    GradientDrawable g = bulat(Color.WHITE, 32);
    g.setCornerRadii(new float[]{dp(32), dp(32), dp(32), dp(32), 0, 0, 0, 0});
    kartu.setBackground(g);
    kartu.setPadding(dp(18), dp(14), dp(18), dp(28));

    View gagang = new View(this);
    gagang.setBackground(bulat(Color.rgb(213, 219, 234), 9));
    LinearLayout.LayoutParams pg = new LinearLayout.LayoutParams(dp(42), dp(5));
    pg.gravity = Gravity.CENTER_HORIZONTAL;
    pg.bottomMargin = dp(16);
    kartu.addView(gagang, pg);

    LinearLayout kepala = new LinearLayout(this);
    kepala.setGravity(Gravity.CENTER_VERTICAL);
    TextView lencana = new TextView(this);
    lencana.setText("SOS");
    lencana.setTextSize(14);
    lencana.setTypeface(Typeface.DEFAULT_BOLD);
    lencana.setTextColor(merah);
    lencana.setGravity(Gravity.CENTER);
    lencana.setBackground(bulat(Color.rgb(255, 233, 236), 18));
    kepala.addView(lencana, new LinearLayout.LayoutParams(dp(52), dp(52)));
    LinearLayout judul = new LinearLayout(this);
    judul.setOrientation(LinearLayout.VERTICAL);
    judul.setPadding(dp(12), 0, 0, 0);
    teks(judul, nama + " butuh bantuan", 19, navy, true).setGravity(Gravity.START);
    teks(judul, "SOS " + OwSosData.kapan(t), 17, merah, true).setGravity(Gravity.START);
    kepala.addView(judul, new LinearLayout.LayoutParams(0, -2, 1));
    kartu.addView(kepala, new LinearLayout.LayoutParams(-1, -2));

    Peta peta = new Peta();
    peta.setVisibility(View.GONE);
    LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, dp(230));
    pp.topMargin = dp(14);
    kartu.addView(peta, pp);

    LinearLayout info = new LinearLayout(this);
    info.setPadding(0, dp(12), 0, 0);
    kartu.addView(info, new LinearLayout.LayoutParams(-1, -2));

    tombol(kartu, "Telepon sekarang", merah, Color.WHITE, v -> { dilihat(); bukaApp("ow_sos_telp"); finish(); });

    LinearLayout baris = new LinearLayout(this);
    tombol(baris, "Buka peta", navy, Color.WHITE, v -> {
      dilihat();
      try {
        if (lat == 0 && lng == 0) throw new Exception();
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + lat + "," + lng + "?q=" + lat + "," + lng)));
      } catch (Exception e) { bukaApp("ow_brum"); }
      finish();
    });
    tombol(baris, "Sudah saya lihat", muda, navy, v -> { dilihat(); finish(); });
    for (int i = 0; i < 2; i++) {
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
      lp.topMargin = dp(10);
      if (i == 1) lp.leftMargin = dp(10);
      baris.getChildAt(i).setLayoutParams(lp);
    }
    kartu.addView(baris, new LinearLayout.LayoutParams(-1, -2));

    latar.addView(kartu, new LinearLayout.LayoutParams(-1, -2));
    setContentView(latar);
    muat(++sesi, peta, info);
  }

  // Ambil posisi, baterai, dan jaringan pasangan. Diulang karena posisi bisa baru terkirim beberapa detik sesudah SOS.
  private void muat(final int ini, final Peta peta, final LinearLayout info) {
    if (lat != 0 || lng != 0) peta.pasang(lat, lng);
    new Thread(() -> {
      for (int coba = 0; coba < 8 && ini == sesi && !isDestroyed(); coba++) {
        try {
          final JSONObject o = posisi();
          if (o != null) {
            runOnUiThread(() -> {
              if (ini != sesi || isDestroyed()) return;
              info.removeAllViews();
              if (o.optInt("b", 0) > 0) chip(info, "Baterai " + o.optInt("b") + "%");
              if (o.optString("n").length() > 0) chip(info, o.optString("n"));
              if (o.has("lat")) { lat = o.optDouble("lat"); lng = o.optDouble("lng"); peta.pasang(lat, lng); }
            });
            if (o.has("lat")) return;
          }
        } catch (Exception e) { }
        try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
      }
    }).start();
  }

  private JSONObject posisi() throws Exception {
    SharedPreferences p = getSharedPreferences("ow", 0);
    String mk = p.getString("mk", null);
    if (mk == null) return null;
    String d = OwService.rtdbGet("loc_" + OwService.room(mk) + "_" + (3 - p.getInt("who", 1)));
    if (d == null) return null;
    String[] ab = d.split("\\.");
    Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
    ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(Base64.decode(mk, Base64.DEFAULT), "AES"),
        new GCMParameterSpec(128, Base64.decode(ab[0], Base64.DEFAULT)));
    JSONObject o = new JSONObject(new String(ci.doFinal(Base64.decode(ab[1], Base64.DEFAULT)), "UTF-8"));
    return Math.abs(System.currentTimeMillis() - o.optLong("t", 0)) < 600000 ? o : null; // posisi lama diabaikan
  }

  private void chip(LinearLayout ke, String s) {
    TextView c = new TextView(this);
    c.setText(s);
    c.setTextSize(12);
    c.setTypeface(Typeface.DEFAULT_BOLD);
    c.setTextColor(Color.rgb(19, 38, 90));
    c.setBackground(bulat(Color.rgb(240, 243, 250), 99));
    c.setPadding(dp(12), dp(7), dp(12), dp(7));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
    lp.rightMargin = dp(8);
    ke.addView(c, lp);
  }

  /** Peta kecil: petak gambar peta di sekitar titik pasangan, dengan penanda merah di tengah. */
  private class Peta extends View {
    private static final int Z = 16;
    private final Paint cat = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Map<String, Bitmap> petak = new ConcurrentHashMap<>();
    private double px, py; // posisi dalam satuan petak

    Peta() {
      super(OwSosActivity.this);
      setBackground(bulat(Color.rgb(232, 238, 249), 22));
      setClipToOutline(true);
    }

    void pasang(double la, double ln) {
      int n = 1 << Z;
      double r = Math.toRadians(la);
      px = (ln + 180) / 360 * n;
      py = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n;
      setVisibility(VISIBLE);
      invalidate();
      final int tx = (int) px, ty = (int) py;
      new Thread(() -> {
        for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
          String k = (tx + dx) + "/" + (ty + dy);
          if (petak.containsKey(k)) continue;
          try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/"
                + Z + "/" + (ty + dy) + "/" + (tx + dx)).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            try (InputStream in = c.getInputStream()) {
              Bitmap b = BitmapFactory.decodeStream(in);
              if (b != null) { petak.put(k, b); postInvalidate(); }
            } finally { c.disconnect(); }
          } catch (Exception e) { }
        }
      }).start();
    }

    @Override protected void onDraw(Canvas k) {
      super.onDraw(k);
      float u = dp(256), cx = getWidth() / 2f, cy = getHeight() / 2f;
      for (Map.Entry<String, Bitmap> e : petak.entrySet()) {
        String[] xy = e.getKey().split("/");
        float x = (float) (cx + (Integer.parseInt(xy[0]) - px) * u), y = (float) (cy + (Integer.parseInt(xy[1]) - py) * u);
        k.drawBitmap(e.getValue(), null, new RectF(x, y, x + u + 1, y + u + 1), cat);
      }
      cat.setColor(Color.argb(50, 216, 54, 76));
      k.drawCircle(cx, cy, dp(26), cat);
      cat.setColor(Color.WHITE);
      k.drawCircle(cx, cy, dp(13), cat);
      cat.setColor(Color.rgb(216, 54, 76));
      k.drawCircle(cx, cy, dp(9), cat);
      cat.setColor(Color.rgb(90, 100, 125));
      cat.setTextSize(dp(8));
      k.drawText("Esri, \u00a9 OpenStreetMap", dp(14), getHeight() - dp(8), cat);
    }
  }
}
