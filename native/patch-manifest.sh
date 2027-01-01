set -e
f=android/app/src/main/AndroidManifest.xml
P=""
for k in RECORD_AUDIO MODIFY_AUDIO_SETTINGS CAMERA POST_NOTIFICATIONS WAKE_LOCK REQUEST_INSTALL_PACKAGES VIBRATE USE_FULL_SCREEN_INTENT FOREGROUND_SERVICE FOREGROUND_SERVICE_MEDIA_PLAYBACK FOREGROUND_SERVICE_CAMERA FOREGROUND_SERVICE_MICROPHONE ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION FOREGROUND_SERVICE_LOCATION READ_PHONE_STATE ACCESS_NETWORK_STATE ACCESS_NOTIFICATION_POLICY RECEIVE_BOOT_COMPLETED ACCESS_BACKGROUND_LOCATION BLUETOOTH BLUETOOTH_ADMIN BLUETOOTH_ADVERTISE REQUEST_IGNORE_BATTERY_OPTIMIZATIONS; do
  P="$P    <uses-permission android:name=\"android.permission.$k\" />\n"
done
P="$P    <uses-feature android:name=\"android.hardware.camera\" android:required=\"false\" />\n    <uses-feature android:name=\"android.hardware.microphone\" android:required=\"false\" />\n"
P="$P    <uses-permission android:name=\"android.permission.BLUETOOTH_SCAN\" android:usesPermissionFlags=\"neverForLocation\" />\n"
sed -i "s#</manifest>#$P</manifest>#" $f
sed -i 's#</application>#    <service android:name=".OwFcmService" android:exported="false"><intent-filter><action android:name="com.google.firebase.MESSAGING_EVENT" /></intent-filter></service>\n    <receiver android:name=".OwAjak" android:exported="false" />\n    <service android:name=".OwMusic" android:exported="false" android:foregroundServiceType="mediaPlayback" />\n    <service android:name=".OwLoc" android:exported="false" android:foregroundServiceType="location" />\n    <service android:name=".OwKirim" android:exported="false" android:permission="android.permission.BIND_JOB_SERVICE" />\n    <service android:name=".OwFotoKirim" android:exported="false" android:permission="android.permission.BIND_JOB_SERVICE" />\n    <service android:name=".OwLocOff" android:exported="false" android:permission="android.permission.BIND_JOB_SERVICE" />\n    <service android:name=".OwSosCek" android:exported="false" android:permission="android.permission.BIND_JOB_SERVICE" />\n    <service android:name=".OwSos" android:exported="false" android:foregroundServiceType="mediaPlayback" />\n    <service android:name=".OwBatre" android:exported="false" android:permission="android.permission.BIND_JOB_SERVICE" />\n    <service android:name=".OwHp" android:exported="false" android:foregroundServiceType="mediaPlayback|location|camera|microphone" />\n    <activity android:name=".OwHpActivity" android:exported="false" android:excludeFromRecents="true" android:launchMode="singleTop" android:taskAffinity="" android:showWhenLocked="true" android:turnScreenOn="true" android:theme="@android:style/Theme.DeviceDefault.NoActionBar" />\n    <activity android:name=".OwFgsJembatan" android:exported="false" android:excludeFromRecents="true" android:launchMode="singleTop" android:taskAffinity="" android:showWhenLocked="true" android:turnScreenOn="true" android:theme="@android:style/Theme.Translucent.NoTitleBar.Fullscreen" />\n    <activity android:name=".OwSosActivity" android:exported="false" android:excludeFromRecents="true" android:launchMode="singleTop" android:taskAffinity="" android:showWhenLocked="true" android:turnScreenOn="true" android:theme="@android:style/Theme.DeviceDefault.Light.NoActionBar" />\n    </application>#' $f
# Petunjuk suara: Android 11+ harus menyebut mesin suara yang dipakai
sed -i 's#</manifest>#    <queries><intent><action android:name="android.intent.action.TTS_SERVICE" /></intent></queries>\n</manifest>#' $f

# FileProvider: pakai bawaan Capacitor kalau sudah ada (dua provider bernama sama bikin bentrok); kalau belum ada, tambahkan.
if ! grep -q "androidx.core.content.FileProvider" $f; then
  sed -i 's#</application>#    <provider android:name="androidx.core.content.FileProvider" android:authorities="${applicationId}.owfileprovider" android:exported="false" android:grantUriPermissions="true"><meta-data android:name="android.support.FILE_PROVIDER_PATHS" android:resource="@xml/file_paths" /></provider>\n    </application>#' $f
fi
mkdir -p android/app/src/main/res/xml
cp native/file_paths.xml android/app/src/main/res/xml/file_paths.xml
# Menimpa layout bawaan Capacitor supaya memakai OwWebView (musik tidak terjeda saat keluar/masuk aplikasi)
mkdir -p android/app/src/main/res/layout
cp native/capacitor_bridge_layout_main.xml android/app/src/main/res/layout/capacitor_bridge_layout_main.xml
for k in RECORD_AUDIO CAMERA POST_NOTIFICATIONS WAKE_LOCK REQUEST_INSTALL_PACKAGES; do
  grep -q "android.permission.$k" $f || { echo "GAGAL PASANG IZIN: $k"; exit 1; }
done
grep -q OwFcmService $f || { echo "GAGAL PASANG LAYANAN PUSH (FCM)"; exit 1; }
grep -q OwMusic $f || { echo "GAGAL PASANG LAYANAN MUSIK"; exit 1; }
grep -q FOREGROUND_SERVICE_MEDIA_PLAYBACK $f || { echo "GAGAL PASANG IZIN MUSIK"; exit 1; }
grep -q "androidx.core.content.FileProvider" $f || { echo "GAGAL PASANG FILEPROVIDER"; exit 1; }

grep -q '\.OwHp"' $f || { echo "GAGAL PASANG CARI HP"; exit 1; }
# SAKLAR FITUR NOTIFIKASI CUFANDA. 0 = mati (Play Protect menolak APK sideload yang memuat pembaca notifikasi).
# Untuk mengaktifkan lagi: ubah jadi NOTIF=1 lalu build APK baru. Kartunya di Cufanda muncul sendiri.
NOTIF=0
if [ "$NOTIF" = 1 ]; then
  sed -i 's#</application>#    <service android:name=".OwNotif" android:exported="false" android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"><intent-filter><action android:name="android.service.notification.NotificationListenerService" /></intent-filter></service>\n    </application>#' $f
  grep -q '\.OwNotif"' $f || { echo "GAGAL PASANG NOTIFLISTENER"; exit 1; }
fi
grep -q OwKirim $f || { echo "GAGAL PASANG ANTREAN KIRIM"; exit 1; }
grep -q OwFotoKirim $f || { echo "GAGAL PASANG ANTREAN KIRIM FOTO"; exit 1; }
grep -q OwLocOff $f || { echo "GAGAL PASANG PENGIRIM KABAR BERHENTI"; exit 1; }
grep -q OwSosCek $f || { echo "GAGAL PASANG PEMERIKSA SOS"; exit 1; }
grep -q OwSosActivity $f || { echo "GAGAL PASANG DERING SOS"; exit 1; }
grep -q OwFgsJembatan $f || { echo "GAGAL PASANG JEMBATAN FGS KAMERA/MIKROFON"; exit 1; }
grep -q OwLoc $f || { echo "GAGAL PASANG LAYANAN LOKASI"; exit 1; }
grep -q ACCESS_FINE_LOCATION $f || { echo "GAGAL PASANG IZIN LOKASI"; exit 1; }

# Pustaka sidik jari
printf '\ndependencies {\n    implementation "androidx.biometric:biometric:1.1.0"\n}\n' >> android/app/build.gradle

# Icon aplikasi (menimpa icon bawaan Capacitor; icon lama disimpan di desain/icon-lama/)
cp -r native/res/. android/app/src/main/res/
