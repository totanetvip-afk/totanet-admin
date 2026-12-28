#!/usr/bin/env bash
# بناء APK تطبيق توتانت بدون Gradle: aapt2 + javac + d8 + zipalign + apksigner
set -euo pipefail

APP_DIR="$(cd "$(dirname "$0")" && pwd)"
GOAL_DIR="$(cd "$APP_DIR/.." && pwd)"
TOOLCHAIN="${TOTANET_TOOLCHAIN:-$GOAL_DIR/../apk/hidden_files/toolchain}"
export JAVA_HOME="${JAVA_HOME:-$TOOLCHAIN/jdk}"
export PATH="$JAVA_HOME/bin:$PATH"
ANDROID_HOME="${ANDROID_HOME:-$TOOLCHAIN/android-sdk}"
BUILD_TOOLS="$ANDROID_HOME/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
OUT_APK="${1:-$GOAL_DIR/files/totanet-admin.apk}"
WORK="$APP_DIR/build"

for tool in "$BUILD_TOOLS/aapt2" "$BUILD_TOOLS/d8" "$BUILD_TOOLS/zipalign" \
            "$BUILD_TOOLS/apksigner" "$ANDROID_JAR" "$JAVA_HOME/bin/javac"; do
  if [ ! -e "$tool" ]; then
    echo "أداة ناقصة: $tool" >&2
    echo "ثبّت JDK 17 و Android SDK (platform 34 + build-tools 34) أو عيّن TOTANET_TOOLCHAIN." >&2
    exit 1
  fi
done

rm -rf "$WORK"
mkdir -p "$WORK/compiled" "$WORK/gen" "$WORK/classes" "$WORK/dex" "$(dirname "$OUT_APK")"

# 1) تجميع الموارد وربطها وتوليد R.java
"$BUILD_TOOLS/aapt2" compile --dir "$APP_DIR/res" -o "$WORK/compiled/res.zip"
"$BUILD_TOOLS/aapt2" link -o "$WORK/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$APP_DIR/AndroidManifest.xml" \
  --java "$WORK/gen" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code 4 --version-name 1.3 \
  "$WORK/compiled/res.zip"

# 2) تجميع كود Java
find "$APP_DIR/src" "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 \
  -classpath "$ANDROID_JAR" \
  -d "$WORK/classes" @"$WORK/sources.txt"

# 3) تحويل إلى dex وإضافته إلى الحزمة
"$BUILD_TOOLS/d8" --min-api 24 --lib "$ANDROID_JAR" \
  --output "$WORK/dex" $(find "$WORK/classes" -name '*.class')
cp "$WORK/unsigned.apk" "$WORK/with-dex.apk"
(cd "$APP_DIR" && zip -q "$WORK/with-dex.apk" assets/seed.bin)
(cd "$WORK/dex" && zip -q "$WORK/with-dex.apk" classes.dex)

# 4) محاذاة وتوقيع بمفتاح debug للتجربة
KEYSTORE="$TOOLCHAIN/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" \
    -storepass "${KEYSTORE_PASSWORD:-android}" -keypass "${KEY_PASSWORD:-android}" -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=TotaNet,C=EG" >/dev/null 2>&1
fi
"$BUILD_TOOLS/zipalign" -f -p 4 "$WORK/with-dex.apk" "$WORK/aligned.apk"
"$BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" \
  --ks-pass pass:android --key-pass pass:android \
  --out "$OUT_APK" "$WORK/aligned.apk"

echo "تم بناء: $OUT_APK"
"$BUILD_TOOLS/apksigner" verify --verbose "$OUT_APK" | head -5
"$BUILD_TOOLS/aapt" dump badging "$OUT_APK" | grep -E "^(package|sdkVersion|targetSdkVersion|application-label:)" || true
ls -lh "$OUT_APK"
