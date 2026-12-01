#!/bin/sh
# Builds the camera APK without Gradle: javac -> dx -> aapt -> zipalign (+ optional debug signature).
# Needs: JDK 8, aapt, dalvik-exchange (dx), zipalign, apksigner, and an android.jar.
set -e
cd "$(dirname "$0")"
ANDROID_JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
# The a5100 runs Android 2.3 (API 10). Compiling against the API 10 jar makes any newer call a
# build error instead of a camera reboot. Get it from github.com/Sable/android-platforms (android-10).
API10_JAR=${API10_JAR:-tools/android-10.jar}
if [ ! -f "$API10_JAR" ]; then echo "Missing API 10 android.jar (set API10_JAR)"; exit 1; fi
JAVAC=${JAVAC:-/usr/lib/jvm/java-8-openjdk-amd64/bin/javac}
OUT=build
rm -rf $OUT && mkdir -p $OUT/stubs $OUT/classes $OUT/dex

# Sony APIs: compile-only stubs, never packaged (the real classes are in the camera firmware)
$JAVAC -nowarn -source 1.6 -target 1.6 -bootclasspath "$ANDROID_JAR" -d $OUT/stubs $(find stubs -name '*.java') 2>&1 | grep -v "bootstrap\|^warning\|^1 warning\|^Note" || true
$JAVAC -nowarn -Xlint:-options -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$API10_JAR" -classpath $OUT/stubs -d $OUT/classes $(find src -name '*.java')

# Native helpers (ARM, for the camera's old kernel). Rebuilt when zig is available; otherwise the
# prebuilt copies in assets/ are packaged as-is. See native/README-alroot.md.
if command -v zig >/dev/null 2>&1 || python3 -c "import ziglang" >/dev/null 2>&1; then
  ZIG="zig"; command -v zig >/dev/null 2>&1 || ZIG="python3 -m ziglang"
  JDK=${JAVA_HOME:-/usr/lib/jvm/java-8-openjdk-amd64}
  T="-target arm-linux-musleabi -mcpu=cortex_a5"
  (cd native
   $ZIG cc $T -mcpu=cortex_a5 -static -Os -s allaunch.c -o ../assets/allaunch 2>/dev/null || true
   if [ -f "$JDK/include/jni.h" ]; then
     cat > /tmp/osal_uipc_stub.c <<'STUB'
int osal_free_msg(int t,void*a){return -1;}
int osal_snd_msg(int t,void*a){return -1;}
int osal_snd_sync_msg(int t,void*a){return -1;}
int osal_valloc_msg_wait(int t,void**a,int l,int f){return -1;}
STUB
     $ZIG cc $T -shared -nostdlib /tmp/osal_uipc_stub.c -o /tmp/libosal_uipc.so -Wl,-soname,libosal_uipc.so
     $ZIG cc $T -c -fPIC -Os -ffreestanding -fno-builtin -fno-unwind-tables -fno-asynchronous-unwind-tables \
        -I"$JDK/include" -I"$JDK/include/linux" alroot.c -o /tmp/alroot.o
     $ZIG cc $T -shared -nostdlib -fPIC /tmp/alroot.o -L/tmp -losal_uipc \
        -o ../assets/alroot.so -Wl,-soname,libalroot.so -Wl,--export-dynamic
     rm -f /tmp/osal_uipc_stub.c /tmp/libosal_uipc.so /tmp/alroot.o
   fi)
fi

dalvik-exchange --dex --min-sdk-version=10 --output=$OUT/dex/classes.dex $OUT/classes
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
