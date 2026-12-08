#!/bin/sh
# Builds libalphalink_raw.so (LibRaw + alphalink_raw.cpp) for the phone app, into
# phone-app/libs/lib/<abi>/, where phone-app/build.sh packs it. Run it again only when
# alphalink_raw.cpp or the LibRaw version changes: the built .so files are committed.
#
# Needs the Android NDK: set NDK (default: $ANDROID_NDK_HOME). LibRaw's source is downloaded
# once, checked against its pinned SHA-256, and kept in $CACHE (outside the repo).
set -e
cd "$(dirname "$0")"
HERE=$(pwd)
NDK=${NDK:-$ANDROID_NDK_HOME}
CACHE=${CACHE:-$HOME/.cache/alphalink}
LIBRAW=LibRaw-0.22.3
SHA=789f3c33466210a1a0907f747a97c715d21bbf4af712f257fcbbd90111b227e4
API=31
JOBS=${JOBS:-$(nproc 2>/dev/null || echo 4)}

[ -d "$NDK" ] || { echo "Set NDK to the Android NDK folder"; exit 1; }
TC=$(echo "$NDK"/toolchains/llvm/prebuilt/*)

mkdir -p "$CACHE"
if [ ! -d "$CACHE/$LIBRAW" ]; then
  [ -f "$CACHE/$LIBRAW.tar.gz" ] || curl -fsSL -o "$CACHE/$LIBRAW.tar.gz" "https://www.libraw.org/data/$LIBRAW.tar.gz"
  echo "$SHA  $CACHE/$LIBRAW.tar.gz" | sha256sum -c -
  tar -xzf "$CACHE/$LIBRAW.tar.gz" -C "$CACHE"
fi
SRC="$CACHE/$LIBRAW"

# LibRaw's library sources, as its Makefile.dist lists them (the *_ph.cpp files are included by others)
FILES=$(find "$SRC/src" -name '*.cpp' ! -name '*_ph.cpp' | sort)

for ABI in arm64-v8a armeabi-v7a; do
  case $ABI in
    arm64-v8a) CXX="$TC/bin/aarch64-linux-android$API-clang++" ;;
    armeabi-v7a) CXX="$TC/bin/armv7a-linux-androideabi$API-clang++" ;;
  esac
  OBJ="$CACHE/obj-$LIBRAW-$ABI"
  mkdir -p "$OBJ"
  FLAGS="-O2 -fPIC -w -fexceptions -ffunction-sections -fdata-sections -fvisibility=hidden -DUSE_ZLIB -DLIBRAW_NOTHREADS -I$SRC"
  echo "$FILES" | xargs -P "$JOBS" -I{} sh -c 'o="$1/$(echo "$2" | md5sum | cut -c1-12).o"; [ "$o" -nt "$2" ] || "$3" $4 -c "$2" -o "$o"' _ "$OBJ" {} "$CXX" "$FLAGS"
  mkdir -p "$HERE/../libs/lib/$ABI"
  "$CXX" -shared -O2 -fPIC -fexceptions -Wall -I"$SRC" -DUSE_ZLIB -DLIBRAW_NOTHREADS \
    -Wl,--gc-sections -Wl,-z,max-page-size=16384 -static-libstdc++ -s \
    -o "$HERE/../libs/lib/$ABI/libalphalink_raw.so" "$HERE/alphalink_raw.cpp" "$OBJ"/*.o -lz -lm
  echo "Built libs/lib/$ABI/libalphalink_raw.so ($(wc -c < "$HERE/../libs/lib/$ABI/libalphalink_raw.so") bytes)"
done
