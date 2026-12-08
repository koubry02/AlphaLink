#!/bin/sh
# Builds the phone APK without Gradle: javac -> dx -> aapt -> zipalign -> apksigner (v2/v3).
# Compiles against an older android.jar; newer APIs are reached through reflection.
set -e
cd "$(dirname "$0")"
ANDROID_JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
JAVAC=${JAVAC:-/usr/lib/jvm/java-8-openjdk-amd64/bin/javac}
OUT=build
rm -rf $OUT && mkdir -p $OUT/classes $OUT/dex

# Code, resources and manifest build against a newer platform (API 30+): notification channels,
# the package installer, foregroundServiceType. Set RES_JAR to any android.jar of API 30 or later.
RES_JAR=${RES_JAR:-${ANDROID_HOME:-/usr/lib/android-sdk}/platforms/android-30/android.jar}
if [ ! -f "$RES_JAR" ]; then echo "Missing android.jar for API 30+ (set RES_JAR)"; exit 1; fi
$JAVAC -nowarn -Xlint:-options -source 1.7 -target 1.7 -encoding UTF-8 -bootclasspath "$RES_JAR" -cp "$(ls libs/*.jar | tr '\n' ':')" -d $OUT/classes $(find src -name '*.java')
# libs/: LiteRT, the TensorFlow Lite runtime (Apache 2.0) for the on-device models: its jars go into the dex, its .so files into lib/
# libs/lib/*/libalphalink_raw.so: LibRaw (CDDL 1.0) for phone DNGs, built by native/build.sh (needs the NDK; the built files are committed)
dalvik-exchange --dex --min-sdk-version=24 --output=$OUT/dex/classes.dex $OUT/classes libs/*.jar
# The camera app goes inside, so the phone can install it on the camera over USB with no internet.
# Build camera-app first (or set CAMERA_APK); without it, the phone downloads the camera app instead.
CAMERA_APK=${CAMERA_APK:-../camera-app/build/AlphaLink-camera.apk}
mkdir -p $OUT/assets
if [ -f "$CAMERA_APK" ]; then cp "$CAMERA_APK" $OUT/assets/AlphaLink-camera.apk; else echo "No camera APK to bundle ($CAMERA_APK)"; fi
aapt package -f -M AndroidManifest.xml -S res -A $OUT/assets -I "$RES_JAR" -F $OUT/unaligned.apk -0 arsc -0 apk
(cd $OUT/dex && aapt add ../unaligned.apk classes.dex >/dev/null)
(cd libs && aapt add ../$OUT/unaligned.apk $(find lib -name '*.so') >/dev/null)
zipalign -f -p 4 $OUT/unaligned.apk $OUT/aligned.apk

# Signing: your own keystore via KEYSTORE / KS_PASS / KS_ALIAS, or a local debug key made on first build.
KS=${KEYSTORE:-$HOME/.android/alphalink-debug.keystore}
KS_PASS=${KS_PASS:-alphalink-debug}
KS_ALIAS=${KS_ALIAS:-alphalink-debug}
if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -keystore "$KS" -storepass "$KS_PASS" -keypass "$KS_PASS" -alias "$KS_ALIAS" \
    -dname "CN=AlphaLink debug" -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi
apksigner sign --ks "$KS" --ks-key-alias "$KS_ALIAS" --ks-pass pass:"$KS_PASS" --key-pass pass:"$KS_PASS" \
  --out $OUT/AlphaLink-phone.apk $OUT/aligned.apk
apksigner verify --print-certs $OUT/AlphaLink-phone.apk | head -1
echo "Built $OUT/AlphaLink-phone.apk"
