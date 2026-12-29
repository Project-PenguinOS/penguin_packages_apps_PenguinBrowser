#!/bin/bash
# Builds Penguin Browser with the WebKit engine: engine/build.sh [device]
# Needs the PenguinOS tree around this folder, an Android NDK (r28c) and SDK build tools.
# First run: fetches Igalia's wpe-android and its WebKit packages, about 100 MB, into $WPE.
set -e
E=$(cd "$(dirname "$0")" && pwd)
T=${TREE:-$(cd "$E/../../../.." && pwd)}
WPE=${WPE:-$HOME/wpe-android}
SDK=${ANDROID_HOME:-/opt/android-sdk}
NDK=${NDK:-$SDK/ndk/28.2.13676358}
KEY=${KEY:-$T/build/make/target/product/security/testkey}
D=${1:-phone2}
S=$WPE/wpeview/src/main

if [ ! -d "$WPE" ]; then
    git clone https://github.com/Igalia/wpe-android "$WPE"
    git -C "$WPE" checkout -q "$(cat "$E/COMMIT")"
    (cd "$WPE" && python3 tools/scripts/bootstrap.py -a arm64)
fi
git -C "$WPE" checkout -q -- wpeview
git -C "$WPE" apply "$E/wpe-android.patch"

N=$WPE/build-native
[ -f "$N/build.ninja" ] || cmake -S "$S/cpp" -B "$N" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-31 -DANDROID_STL=c++_shared -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DUSE_CODE_TIDY=OFF -DUSE_CODE_WARNINGS_AS_ERRORS=OFF
ninja -C "$N"

V=$T/external/wpeview
mkdir -p "$V"
rsync -rc --delete "$S/java" "$S/aidl" "$S/res" "$S/AndroidManifest.xml" "$V/"
sed -i 's|<manifest xmlns|<manifest package="org.wpewebkit" xmlns|' "$V/AndroidManifest.xml"
cp "$E/wpeview.bp" "$V/Android.bp"

(cd "$T" && source build/envsetup.sh >/dev/null && lunch "${LUNCH:-aospa_$D-userdebug}" >/dev/null && m PenguinBrowser)

A=$(find "$T/out/target/product/$D" -path "*/PenguinBrowser/PenguinBrowser.apk" | head -1)
LLVM=$NDK/toolchains/llvm/prebuilt/linux-x86_64
P=$(mktemp -d)
trap 'rm -rf "$P"' EXIT
L=$P/lib/arm64-v8a
mkdir -p "$L"
cp "$S"/jniLibs/arm64-v8a/*.so "$L/"
cp "$S"/cpp/imported/lib/arm64-v8a/*.so "$L/" 2>/dev/null || true
cp "$N"/libWPEAndroid*.so "$LLVM/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$L/"
"$LLVM/bin/llvm-strip" --strip-unneeded "$L"/libWPEAndroid*.so
cp -r "$S/assets" "$P/assets"
cp "$A" "$P/u.apk"
cd "$P"
zip -q -d u.apk "META-INF/*" "lib/*" || true
zip -q -r u.apk lib assets
B=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
"$B/zipalign" -f -P 16 4 u.apk "$E/PenguinBrowser.apk"
"$B/apksigner" sign --key "$KEY.pk8" --cert "$KEY.x509.pem" "$E/PenguinBrowser.apk"
ls -la "$E/PenguinBrowser.apk"
