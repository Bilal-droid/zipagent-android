#!/bin/sh
# Builds the ZipAgent engine and the Android APK wrapper.
#
# Environment overrides (all optional):
#   ZIPAGENT_SRC     path to the ZipAgent source tree (default: repo root)
#   ANDROID_SDK      Android SDK path (or ANDROID_HOME)
#   BUILD_TOOLS      Android build-tools directory (default: $ANDROID_SDK/build-tools/36.0.0)
#   ANDROID_JAR      android.jar (default: $ANDROID_SDK/platforms/android-36/android.jar)
#   QEMU             prefix for x86 tools, e.g. "qemu-x86_64 -L /path/x86root" (arm64 hosts)
#   LD_PRELOAD_FIX   LD_PRELOAD library for x86 JDK tools on musl (e.g. fixexec.so)
#   JAVA / JAVAC     Java tools (default: java / javac)
#   ENGINE           prebuilt engine binary (default: $ZIPAGENT_SRC/target/release/zipagent)
#   KEYSTORE         signing keystore (default: android-app/keystore/debug.keystore)
#
# Usage: ./build.sh rust | app | all
set -e

APP="$(cd "$(dirname "$0")" && pwd)"
SRC="${ZIPAGENT_SRC:-$(cd "$APP/.." && pwd)}"
SDK="${ANDROID_SDK:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
BT="${BUILD_TOOLS:-$SDK/build-tools/36.0.0}"
AJ="${ANDROID_JAR:-$SDK/platforms/android-36/android.jar}"
QEMU="${QEMU:-}"
PRELOAD="${LD_PRELOAD_FIX:-}"
JAVAC="${JAVAC:-javac}"
JAVA="${JAVA:-java}"
KEYSTORE="${KEYSTORE:-$APP/keystore/debug.keystore}"
ENGINE="${ENGINE:-$SRC/target/release/zipagent}"
VERSION_CODE="${VERSION_CODE:-2}"
VERSION_NAME="${VERSION_NAME:-0.1.17}"

if [ "$1" = "rust" ] || [ "$1" = "all" ]; then
  (cd "$SRC" && cargo build --release -p zipagent --features android-storage)
fi

if [ "$1" = "app" ] || [ "$1" = "all" ]; then
  cd "$APP"
  rm -rf build
  mkdir -p build/gen build/classes build/dex build/lib/arm64-v8a
  $QEMU "$BT/aapt2" compile --dir res -o build/res.zip
  $QEMU "$BT/aapt2" link -o build/unsigned.apk -I "$AJ" --manifest AndroidManifest.xml \
    -R build/res.zip --java build/gen --auto-add-overlay \
    --min-sdk-version 26 --target-sdk-version 34 --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"
  LD_PRELOAD=$PRELOAD "$JAVAC" -source 8 -target 8 -classpath "$AJ" -d build/classes \
    build/gen/dev/zipagent/android/R.java src/dev/zipagent/android/*.java
  LD_PRELOAD=$PRELOAD "$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release \
    --min-api 26 --lib "$AJ" --output build/dex build/classes/dev/zipagent/android/*.class
  cp "$ENGINE" build/lib/arm64-v8a/libzipagent.so
  chmod 755 build/lib/arm64-v8a/libzipagent.so
  python3 package.py build/unsigned.apk build/dex/classes.dex \
    build/lib/arm64-v8a/libzipagent.so build/unaligned.apk
  $QEMU "$BT/zipalign" -f -P 16 4 build/unaligned.apk build/aligned.apk
  LD_PRELOAD=$PRELOAD "$JAVA" -jar "$BT/lib/apksigner.jar" sign \
    --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --min-sdk-version 26 --v1-signing-enabled true --v2-signing-enabled true \
    --v3-signing-enabled true --out build/zipagent.apk build/aligned.apk
  LD_PRELOAD=$PRELOAD "$JAVA" -jar "$BT/lib/apksigner.jar" verify --verbose \
    --print-certs build/zipagent.apk | head -12
  ls -la build/zipagent.apk
fi
