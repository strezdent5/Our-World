package com.kita.ourworld;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import androidx.annotation.NonNull;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;
import com.getcapacitor.BridgeActivity;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

// Login sidik jari. Kunci aplikasi disimpan terenkripsi dengan kunci Android Keystore
// yang hanya bisa dipakai sesudah sidik jari cocok.
class Bio {
  private static final String KUNCI = "ow_bio";

  static boolean available(Context c) {
    return android.os.Build.VERSION.SDK_INT >= 23
        && BiometricManager.from(c).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS;
  }

  static boolean enabled(Context c) { return c.getSharedPreferences("owbio", 0).contains("data"); }

  static void forget(Context c) { c.getSharedPreferences("owbio", 0).edit().clear().apply(); }

  // secret != null berarti mendaftarkan, null berarti masuk
  static void run(final Context c, final String secret) {
    final BridgeActivity a = (BridgeActivity) c;
    a.runOnUiThread(() -> {
      try {
        final SharedPreferences p = a.getSharedPreferences("owbio", 0);
        final Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        if (secret != null) {
          KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
          g.init(new KeyGenParameterSpec.Builder(KUNCI, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
              .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
              .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
              .setUserAuthenticationRequired(true)
              .build());
          ci.init(Cipher.ENCRYPT_MODE, g.generateKey());
        } else {
          KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
          ks.load(null);
          ci.init(Cipher.DECRYPT_MODE, (SecretKey) ks.getKey(KUNCI, null),
              new GCMParameterSpec(128, Base64.decode(p.getString("iv", ""), Base64.NO_WRAP)));
        }
        BiometricPrompt prompt = new BiometricPrompt((FragmentActivity) a, ContextCompat.getMainExecutor(a),
            new BiometricPrompt.AuthenticationCallback() {
              @Override public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult r) {
                try {
                  Cipher ok = r.getCryptoObject().getCipher();
                  if (secret != null) {
                    p.edit().putString("data", Base64.encodeToString(ok.doFinal(secret.getBytes("UTF-8")), Base64.NO_WRAP))
                        .putString("iv", Base64.encodeToString(ok.getIV(), Base64.NO_WRAP)).apply();
                    hasil(a, true, "");
                  } else {
                    hasil(a, true, new String(ok.doFinal(Base64.decode(p.getString("data", ""), Base64.NO_WRAP)), "UTF-8"));
                  }
                } catch (Exception e) { hasil(a, false, ""); }
              }
              // Tombol "Pakai sandi", batal, atau terlalu banyak salah
              @Override public void onAuthenticationError(int code, @NonNull CharSequence msg) { hasil(a, false, ""); }
            });
        prompt.authenticate(new BiometricPrompt.PromptInfo.Builder()
            .setTitle("Our World")
            .setSubtitle(secret != null ? "Tempelkan jari untuk mengaktifkan" : "Tempelkan jari untuk masuk")
            .setNegativeButtonText("Pakai sandi")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build(), new BiometricPrompt.CryptoObject(ci));
      } catch (Exception e) { // misalnya ada sidik jari baru di HP: kunci lama hangus
        forget(a);
        hasil(a, false, "");
      }
    });
  }

  private static void hasil(BridgeActivity a, boolean ok, String v) {
    a.getBridge().getWebView().evaluateJavascript("window.owBio&&window.owBio(" + ok + "," + JSONObject.quote(v) + ")", null);
  }
}
