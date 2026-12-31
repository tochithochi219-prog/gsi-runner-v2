#!/usr/bin/env bash
set -euo pipefail

SDK="${ANDROID_HOME:?ANDROID_HOME not set}"
BUILD_TOOLS="$(ls -d "$SDK/build-tools/"* | sort -V | tail -n1)"
PLATFORM="$(ls -d "$SDK/platforms/android-"* | sort -V | tail -n1)"

rm -rf build && mkdir -p build/gen build/obj build/dex

# 1. Compile resources
"$BUILD_TOOLS/aapt2" compile --dir app/res -o build/res.zip

# 2. Link resources + generate R.java
"$BUILD_TOOLS/aapt2" link \
  -o build/base.apk \
  -I "$PLATFORM/android.jar" \
  --manifest app/AndroidManifest.xml \
  --java build/gen \
  build/res.zip

# 3. Compile Java sources
find app/src build/gen -name "*.java" > build/sources.txt
javac --release 17 \
  -cp "$PLATFORM/android.jar" \
  -d build/obj \
  @build/sources.txt

# 4. Convert .class to classes.dex
CLASS_FILES=$(find build/obj -name "*.class")
"$BUILD_TOOLS/d8" --output build/dex $CLASS_FILES

# 5. Package APK
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)

if [ -d app/libs ]; then
  mkdir -p build/lib_stage/lib
  cp -r app/libs/* build/lib_stage/lib/ 2>/dev/null || true
  if [ -n "$(ls -A build/lib_stage/lib 2>/dev/null || true)" ]; then
    (cd build/lib_stage && zip -qr ../../build/unsigned.apk lib)
  fi
fi

# 6. Align & sign debug APK
"$BUILD_TOOLS/zipalign" -p -f 4 build/unsigned.apk build/aligned.apk

if [ ! -f build/debug.keystore ]; then
  keytool -genkeypair -v \
    -keystore build/debug.keystore \
    -storepass android -keypass android \
    -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi

"$BUILD_TOOLS/apksigner" sign \
  --ks build/debug.keystore \
  --ks-pass pass:android \
  --key-pass pass:android \
  --out build/gsi-runner-v2.apk \
  build/aligned.apk

echo "BUILD SUCCESS: build/gsi-runner-v2.apk"
