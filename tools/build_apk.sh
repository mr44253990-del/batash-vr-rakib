#!/usr/bin/env bash
# বাতাস VR — manual APK build pipeline (Gradle ছাড়া)
# দরকার: JDK 17, Android SDK build-tools 34 + platforms;android-34, kotlinc
# ব্যবহার: JAVA_HOME=... ANDROID_SDK=~/Android/Sdk KOTLINC=kotlinc ./tools/build_apk.sh
set -euo pipefail
cd "$(dirname "$0")/.."
JAVA_HOME="${JAVA_HOME:?JAVA_HOME বসান}"
ANDROID_SDK="${ANDROID_SDK:-$HOME/Android/Sdk}"
KOTLINC="${KOTLINC:-kotlinc}"
BT="$ANDROID_SDK/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_SDK/platforms/android-34/android.jar"
OUT="app/build/manual"
rm -rf "$OUT"; mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== aapt2 compile/link =="
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
sed 's|<manifest |<manifest package="com.rakibfriendgroup.batashvr" |' \
  app/src/main/AndroidManifest.xml > "$OUT/AndroidManifest.xml"
"$BT/aapt2" link -o "$OUT/resources.apk" -I "$ANDROID_JAR" \
  --manifest "$OUT/AndroidManifest.xml" \
  --java "$OUT/gen" --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 1 --version-name 1.0.0 "$OUT/res.zip"

echo "== kotlinc + javac (R) =="
find app/src/main/java -name "*.kt" > "$OUT/sources.txt"
"$JAVA_HOME/bin/javac" -classpath "$ANDROID_JAR" -d "$OUT/classes" \
  $(find "$OUT/gen" -name "*.java")
"$KOTLINC" @"$OUT/sources.txt" -classpath "$ANDROID_JAR:$OUT/classes" \
  -jvm-target 17 -d "$OUT/classes"

echo "== d8 =="
KOTLIN_STDLIB="$(dirname "$(readlink -f "$KOTLINC")")/../lib/kotlin-stdlib.jar"
"$BT/d8" --release --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" \
  $(find "$OUT/classes" -name "*.class") "$KOTLIN_STDLIB"

echo "== package + zipalign + sign =="
cp "$OUT/resources.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
if [ -f keystore.properties ]; then
  KS=$(grep '^storeFile=' keystore.properties | cut -d= -f2-)
  KSP=$(grep '^storePassword=' keystore.properties | cut -d= -f2-)
  KA=$(grep '^keyAlias=' keystore.properties | cut -d= -f2-)
  KP=$(grep '^keyPassword=' keystore.properties | cut -d= -f2-)
  "$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KSP" \
    --ks-key-alias "$KA" --key-pass "pass:$KP" \
    --out "batash-vr-v1.0.0.apk" "$OUT/aligned.apk"
else
  echo "keystore.properties নেই — unsigned aligned APK: $OUT/aligned.apk"
  cp "$OUT/aligned.apk" "batash-vr-v1.0.0-unsigned.apk"
fi
ls -la batash-vr-v1.0.0*.apk
