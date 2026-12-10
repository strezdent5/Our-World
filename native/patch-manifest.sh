set -e
f=android/app/src/main/AndroidManifest.xml
P=""
for k in RECORD_AUDIO MODIFY_AUDIO_SETTINGS CAMERA POST_NOTIFICATIONS FOREGROUND_SERVICE FOREGROUND_SERVICE_SPECIAL_USE WAKE_LOCK REQUEST_IGNORE_BATTERY_OPTIMIZATIONS REQUEST_INSTALL_PACKAGES; do
  P="$P    <uses-permission android:name=\"android.permission.$k\" />\n"
done
P="$P    <uses-feature android:name=\"android.hardware.camera\" android:required=\"false\" />\n    <uses-feature android:name=\"android.hardware.microphone\" android:required=\"false\" />\n"
sed -i "s#</manifest>#$P</manifest>#" $f
sed -i 's#</application>#    <service android:name=".OwService" android:exported="false" android:foregroundServiceType="specialUse"><property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="Memeriksa pesan chat baru" /></service>\n    <service android:name=".OwFcmService" android:exported="false"><intent-filter><action android:name="com.google.firebase.MESSAGING_EVENT" /></intent-filter></service>\n    </application>#' $f
# FileProvider: pakai bawaan Capacitor kalau sudah ada (dua provider bernama sama bikin bentrok); kalau belum ada, tambahkan.
if ! grep -q "androidx.core.content.FileProvider" $f; then
  sed -i 's#</application>#    <provider android:name="androidx.core.content.FileProvider" android:authorities="${applicationId}.owfileprovider" android:exported="false" android:grantUriPermissions="true"><meta-data android:name="android.support.FILE_PROVIDER_PATHS" android:resource="@xml/file_paths" /></provider>\n    </application>#' $f
fi
mkdir -p android/app/src/main/res/xml
cp native/file_paths.xml android/app/src/main/res/xml/file_paths.xml
for k in RECORD_AUDIO CAMERA POST_NOTIFICATIONS FOREGROUND_SERVICE_SPECIAL_USE WAKE_LOCK REQUEST_INSTALL_PACKAGES; do
  grep -q "android.permission.$k" $f || { echo "GAGAL PASANG IZIN: $k"; exit 1; }
done
grep -q OwService $f || { echo "GAGAL PASANG LAYANAN"; exit 1; }
grep -q OwFcmService $f || { echo "GAGAL PASANG LAYANAN PUSH (FCM)"; exit 1; }
grep -q "androidx.core.content.FileProvider" $f || { echo "GAGAL PASANG FILEPROVIDER"; exit 1; }
