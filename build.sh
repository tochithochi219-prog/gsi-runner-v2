#!/usr/bin/env bash
set -euo pipefail

SDK="${ANDROID_HOME:?ANDROID_HOME not set}"
BUILD_TOOLS="$(ls -d "$SDK/build-tools/"* | sort -V | tail -n1)"
PLATFORM="$(ls -d "$SDK/platforms/android-"* | sort -V | tail -n1)"

echo "Using BUILD_TOOLS: $BUILD_TOOLS"
echo "Using PLATFORM:    $PLATFORM"

rm -rf build && mkdir -p build/gen build/obj build/dex build/libs_stage

# 1. Compile XML resources
"$BUILD_TOOLS/aapt2" compile --dir app/res -o build/res.zip

# 2. Link resources + AndroidManifest + R.java
"$BUILD_TOOLS/aapt2" link \
  -o build/base.apk \
  -I "$PLATFORM/android.jar" \
  --manifest app/AndroidManifest.xml \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --java build/gen \
  build/res.zip

# 3. Compile Java sources
find app/src build/gen -name "*.java" > build/sources.txt
javac --release 17 \
  -cp "$PLATFORM/android.jar" \
  -d build/obj \
  @build/sources.txt

# 4. Convert .class -> classes.dex
mapfile -t CLASS_FILES < <(find build/obj -name "*.class")
if [ "${#CLASS_FILES[@]}" -eq 0 ]; then
  echo "ERROR: No .class files compiled"
  exit 1
fi
"$BUILD_TOOLS/d8" --min-api 26 --output build/dex "${CLASS_FILES[@]}"

if [ ! -f build/dex/classes.dex ]; then
  echo "ERROR: classes.dex not generated"
  exit 1
fi

# 5. Assemble APK (base + classes.dex + optional native libs)
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)

if [ -d app/libs ]; then
  mkdir -p build/libs_stage/lib
  cp -r app/libs/* build/libs_stage/lib/ 2>/dev/null || true
  if [ -n "$(ls -A build/libs_stage/lib 2>/dev/null || true)" ]; then
    (cd build/libs_stage && zip -qr ../../build/unsigned.apk lib)
  fi
fi

# 6. Align (4-byte) + generate debug keystore + sign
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
  --min-sdk-version 26 \
  --out build/gsi-runner-v2.apk \
  build/aligned.apk

# 7. Verify signature & print size
"$BUILD_TOOLS/apksigner" verify --verbose build/gsi-runner-v2.apk
ls -lh build/gsi-runner-v2.apk
echo "BUILD SUCCESS: build/gsi-runner-v2.apk"
