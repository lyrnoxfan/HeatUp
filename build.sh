#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/usr/lib/android-sdk}}"

if [ -z "${BUILD_TOOLS:-}" ]; then
  if [ -x "$SDK/build-tools/debian/aapt2" ]; then
    BT="$SDK/build-tools/debian"
  else
    BT="$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1 || true)"
  fi
else
  BT="$BUILD_TOOLS"
fi

if [ -z "${ANDROID_JAR:-}" ]; then
  for api in 36 35 34; do
    if [ -f "$SDK/platforms/android-$api/android.jar" ]; then
      ANDROID_JAR="$SDK/platforms/android-$api/android.jar"
      break
    fi
  done
  if [ -z "${ANDROID_JAR:-}" ]; then
    ANDROID_JAR="$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1 || true)"
  fi
fi

if [ -z "${JAVA_HOME:-}" ] && [ -d /usr/lib/jvm/java-17-openjdk-arm64 ]; then
  JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
fi
if [ -n "${JAVA_HOME:-}" ] && [ -d "$JAVA_HOME/bin" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi

if [ -z "${AAPT2:-}" ]; then
  if [ -x /opt/aapt2-new/aapt2-run ]; then
    AAPT2=/opt/aapt2-new/aapt2-run
  else
    AAPT2="$BT/aapt2"
  fi
fi
DX="$BT/dx"
D8="$BT/d8"
ZIPALIGN="${ZIPALIGN:-$(command -v zipalign || true)}"
if [ -x "$BT/zipalign" ]; then ZIPALIGN="$BT/zipalign"; fi
APKSIGNER="${APKSIGNER:-$(command -v apksigner || true)}"
if [ -x "$BT/apksigner" ]; then APKSIGNER="$BT/apksigner"; fi

for tool in "$AAPT2" "$ANDROID_JAR" "$ZIPALIGN" "$APKSIGNER"; do
  if [ ! -e "$tool" ]; then
    echo "Missing build dependency: $tool" >&2
    exit 1
  fi
done

APP_NAME="HeatUp"
BUILD_DIR="$ROOT/build/apk"
DIST_DIR="$ROOT/dist"
KEYSTORE="$ROOT/keystore/heatup.p12"
KEY_ALIAS="heatup"
export HEATUP_KEY_PASS="${HEATUP_KEY_PASS:-heatup123}"

rm -rf "$BUILD_DIR" "$ROOT/gen"
mkdir -p "$BUILD_DIR/classes" "$DIST_DIR" "$ROOT/gen" "$ROOT/assets"
VERSION="$(python3 tools/version.py "$ROOT/gen/AppVersion.java")"
cp "$ROOT/tools/heatup_root.sh" "$ROOT/assets/heatup_root.sh"

echo "[1/7] Compiling resources with aapt2..."
"$AAPT2" compile --dir res -o "$BUILD_DIR/res.zip"

echo "[2/7] Linking resources and generating R.java..."
"$AAPT2" link \
  -o "$BUILD_DIR/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --java "$ROOT/gen" \
  -A "$ROOT/assets" \
  --auto-add-overlay \
  "$BUILD_DIR/res.zip"

echo "[3/7] Compiling Java sources..."
mapfile -d '' -t SOURCES < <(find "$ROOT/gen" "$ROOT/src" -name '*.java' -print0 | sort -z)
javac -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$ANDROID_JAR" \
  -classpath "$ANDROID_JAR" \
  -d "$BUILD_DIR/classes" \
  "${SOURCES[@]}"

echo "[4/7] Converting bytecode to classes.dex..."
if [ -x "$DX" ]; then
  "$DX" --dex --min-sdk-version=24 --output="$BUILD_DIR/classes.dex" "$BUILD_DIR/classes"
elif [ -x "$D8" ]; then
  mkdir -p "$BUILD_DIR/dex"
  mapfile -d '' -t CLASSES < <(find "$BUILD_DIR/classes" -name '*.class' -print0 | sort -z)
  "$D8" --min-api 24 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" "${CLASSES[@]}"
  cp "$BUILD_DIR/dex/classes.dex" "$BUILD_DIR/classes.dex"
else
  echo "Neither dx nor d8 found in $BT" >&2
  exit 1
fi

echo "[5/7] Packaging APK..."
cp "$BUILD_DIR/base.apk" "$BUILD_DIR/unsigned.apk"
if command -v zip >/dev/null 2>&1; then
  (cd "$BUILD_DIR" && zip -q -j unsigned.apk classes.dex)
else
  python3 - "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/classes.dex" <<'PY'
import sys, zipfile
apk, dex = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
PY
fi
"$ZIPALIGN" -f 4 "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/aligned.apk"

echo "[6/7] Signing APK..."
if [ ! -f "$KEYSTORE" ]; then
  mkdir -p "$(dirname "$KEYSTORE")"
  keytool -genkeypair -noprompt \
    -keystore "$KEYSTORE" \
    -storetype PKCS12 \
    -storepass:env HEATUP_KEY_PASS \
    -keypass:env HEATUP_KEY_PASS \
    -alias "$KEY_ALIAS" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=HeatUp, OU=Local, O=HeatUp, L=Local, ST=Local, C=CN"
fi

OUT="$DIST_DIR/${APP_NAME}-v${VERSION}.apk"
"$APKSIGNER" sign \
  --ks "$KEYSTORE" \
  --ks-type PKCS12 \
  --ks-pass env:HEATUP_KEY_PASS \
  --key-pass env:HEATUP_KEY_PASS \
  --ks-key-alias "$KEY_ALIAS" \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$OUT" \
  "$BUILD_DIR/aligned.apk"

echo "[7/7] Verifying APK..."
"$APKSIGNER" verify --verbose --print-certs "$OUT"
ls -lh "$OUT"
echo "APK: $OUT"
