#!/usr/bin/env bash
set -euo pipefail
APP="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK:-$HOME/workspace/tools/android-sdk}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/tools/jdk17}"
export PATH="$JAVA_HOME/bin:$PATH"
BUILD="$APP/build"
OUT="${1:?nama APK keluaran wajib, contoh HozinOTGTools-v1.2.1.apk}"
VERSION="${VERSION:?VERSION wajib dari tag GitHub Actions, contoh 1.2.1}"
KS="$APP/hozin-otg-tools.keystore"
# Build hanya di GitHub Actions: keystore dan kata sandi hanya dari Secrets,
# tidak ada bawaan lokal dan tidak membuat keystore baru.
: "${KEYSTORE_PASSWORD:?Secret KEYSTORE_PASSWORD belum diisi}"
: "${KEY_ALIAS:?Secret KEY_ALIAS belum diisi}"
: "${KEY_PASSWORD:?Secret KEY_PASSWORD belum diisi}"
KS_PASS="$KEYSTORE_PASSWORD"
KEY_PASS="$KEY_PASSWORD"
ALIAS="$KEY_ALIAS"
IFS=. read -r VMAJ VMIN VPATCH <<< "$VERSION"
VERSION_CODE=$((10#$VMAJ * 10000 + 10#$VMIN * 100 + 10#$VPATCH))
rm -rf "$BUILD"
mkdir -p "$BUILD/classes" "$BUILD/dex"
if [ ! -f "$KS" ]; then
  echo "Keystore tidak ada: pulihkan dari Secret KEYSTORE_BASE64 di GitHub Actions" >&2
  exit 1
fi
find "$APP/src" -name '*.java' > "$BUILD/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -cp "$ANDROID_JAR" -d "$BUILD/classes" @"$BUILD/sources.txt"
jar cf "$BUILD/app.jar" -C "$BUILD/classes" .
"$BT/d8" --release --min-api 26 --lib "$ANDROID_JAR" --output "$BUILD/dex" "$BUILD/app.jar"
"$BT/aapt2" compile --dir "$APP/res" -o "$BUILD/res.zip"
"$BT/aapt2" link -o "$BUILD/unsigned.apk" -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" -A "$APP/assets" "$BUILD/res.zip" \
  --min-sdk-version 26 --target-sdk-version 34 --version-code "$VERSION_CODE" --version-name "$VERSION"
python3 - "$BUILD/unsigned.apk" "$BUILD/dex/classes.dex" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_STORED) as z:
    z.write(sys.argv[2], "classes.dex")
PY
"$BT/zipalign" -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT" "$BUILD/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT"
"$BT/zipalign" -c -p 4 "$OUT" && echo "zipalign: OK"
"$BT/aapt2" dump badging "$OUT" | head -5
ls -lh "$OUT"
sha256sum "$OUT"
