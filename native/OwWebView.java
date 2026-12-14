package com.kita.ourworld;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import com.getcapacitor.CapacitorWebView;

// Selama layanan musik aktif, halaman tidak pernah diberi tahu bahwa aplikasi disembunyikan,
// sehingga pemutar YouTube tidak menjeda dirinya saat keluar / masuk aplikasi atau layar mati.
public class OwWebView extends CapacitorWebView {
  public OwWebView(Context context, AttributeSet attrs) { super(context, attrs); }

  @Override protected void onWindowVisibilityChanged(int visibility) {
    super.onWindowVisibilityChanged(OwMusic.aktif ? View.VISIBLE : visibility);
  }
}
