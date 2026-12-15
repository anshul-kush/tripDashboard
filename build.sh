#!/usr/bin/env bash
set -euo pipefail

SDK="${ANDROID_SDK_ROOT:-/opt/homebrew/share/android-commandlinetools}"
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
BT="$SDK/build-tools/34.0.0"
AJAR="$SDK/platforms/android-29/android.jar"

rm -rf build && mkdir -p build/res build/gen build/classes build/dex

"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$AJAR" --manifest AndroidManifest.xml --java build/gen -o build/unaligned.apk build/res.zip

"$JAVA_HOME/bin/javac" --release 8 -classpath "$AJAR" -d build/classes \
  build/gen/com/tablet/tripdashboard/R.java src/com/tablet/tripdashboard/*.java

JAVA_HOME="$JAVA_HOME" "$BT/d8" --lib "$AJAR" --min-api 26 --output build/dex $(find build/classes -name '*.class')

cp build/unaligned.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)

"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk

if [ ! -f debug.keystore ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -v -keystore debug.keystore -storepass android \
    -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=TripDashboard,O=Tablet,C=US" >/dev/null 2>&1
fi

JAVA_HOME="$JAVA_HOME" "$BT/apksigner" sign --ks debug.keystore \
  --ks-pass pass:android --key-pass pass:android --out TripDashboard.apk build/aligned.apk

ls -lh TripDashboard.apk
