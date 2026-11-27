#!/bin/sh
# Builds the camera APK without Gradle: javac -> dx -> aapt -> zipalign (+ optional debug signature).
# Needs: JDK 8, aapt, dalvik-exchange (dx), zipalign, apksigner, and an android.jar.
set -e
cd "$(dirname "$0")"
ANDROID_JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
# The a5100 runs Android 2.3 (API 10). Compiling against the API 10 jar makes any newer call a
# build error instead of a camera reboot. Get it from github.com/Sable/android-platforms (android-10)
# and put it in camera-app/tools/ (not committed), or point API10_JAR at it.
API10_JAR=${API10_JAR:-tools/android-10.jar}
if [ ! -f "$API10_JAR" ]; then echo "Missing API 10 android.jar (set API10_JAR)"; exit 1; fi
JAVAC=${JAVAC:-/usr/lib/jvm/java-8-openjdk-amd64/bin/javac}
OUT=build
rm -rf $OUT && mkdir -p $OUT/stubs $OUT/classes $OUT/dex

# Sony APIs: compile-only stubs, never packaged (the real classes are in the camera firmware)
$JAVAC -nowarn -source 1.6 -target 1.6 -bootclasspath "$ANDROID_JAR" -d $OUT/stubs $(find stubs -name '*.java') 2>&1 | grep -v "bootstrap\|^warning\|^1 warning\|^Note" || true
$JAVAC -nowarn -Xlint:-options -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$API10_JAR" -classpath $OUT/stubs -d $OUT/classes $(find src -name '*.java')

dalvik-exchange --dex --min-sdk-version=10 --output=$OUT/dex/classes.dex $OUT/classes
# assets/allaunch is built from native/allaunch.c (see native/README.md); rebuilt here when zig is around
if command -v zig >/dev/null 2>&1; then
  zig cc -target arm-linux-musleabi -mcpu=cortex_a5 -static -Os -s native/allaunch.c -o assets/allaunch
fi
aapt package -f -0 allaunch -M AndroidManifest.xml -S res -A assets -I "$ANDROID_JAR" -F $OUT/unaligned.apk
(cd $OUT/dex && aapt add ../unaligned.apk classes.dex)
zipalign -f 4 $OUT/unaligned.apk $OUT/AlphaLink-camera-unsigned.apk

# Debug-signed copy (Sony-PMCA-RE usually takes either; some setups only take unsigned)
KS=${KEYSTORE:-$HOME/.android/debug.keystore}
if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias androiddebugkey \
    -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi
apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --min-sdk-version 10 \
  --out $OUT/AlphaLink-camera.apk $OUT/AlphaLink-camera-unsigned.apk
echo "Built $OUT/AlphaLink-camera.apk and $OUT/AlphaLink-camera-unsigned.apk"
