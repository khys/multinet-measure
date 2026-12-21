#!/bin/bash
# Play Console 内部テスト用 AAB を手作業で作るスクリプト。
# 先に build-manual.sh を実行して dex とコンパイル済みリソースを用意すること。
# 生成物: MultiNetMeasure.aab（KEYSTORE 環境変数の鍵で署名。Play ではアップロード鍵）
# バージョン: versionCode 26 / versionName 2.10 (build-manual.sh と合わせて変更)
set -e
cd "$(dirname "$0")"
TC="${ANDROID_TOOLCHAIN:-$HOME/workspace/android-toolchain}"
export JAVA_HOME="${JAVA_HOME:-$TC/jdk}"
BT="$TC/sdk/build-tools/36.0.0"
AJAR="$TC/sdk/platforms/android-36/android.jar"
PATH="$JAVA_HOME/bin:$BT:$PATH"
OUT=build-manual
AAB_OUT=build-aab
BUNDLETOOL="${BUNDLETOOL:-$TC/dl/bundletool-all-1.18.3.jar}"

if [ ! -f "$OUT/dex/classes.dex" ] || [ ! -f "$OUT/res.zip" ]; then
  echo "ERROR: run build-manual.sh first" >&2
  exit 1
fi
if [ ! -f "$BUNDLETOOL" ]; then
  echo "ERROR: bundletool not found: $BUNDLETOOL" >&2
  exit 1
fi
if [ -z "${KEYSTORE:-}" ] || [ -z "${KEYSTORE_PASSWORD_FILE:-}" ]; then
  echo "ERROR: set KEYSTORE and KEYSTORE_PASSWORD_FILE" >&2
  exit 1
fi

rm -rf "$AAB_OUT"; mkdir -p "$AAB_OUT/base/manifest" "$AAB_OUT/base/dex"

echo "[1/4] aapt2 link (proto format)"
aapt2 link --proto-format -o "$AAB_OUT/proto.apk" -I "$AJAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --min-sdk-version 24 --target-sdk-version 36 \
  --version-code 26 --version-name 2.10 --auto-add-overlay \
  "$OUT/res.zip"

echo "[2/4] assemble base module"
(cd "$AAB_OUT" && unzip -q -o proto.apk -d proto && \
  mv proto/AndroidManifest.xml base/manifest/AndroidManifest.xml && \
  mv proto/res base/res && mv proto/resources.pb base/resources.pb)
cp "$OUT/dex/classes"*.dex "$AAB_OUT/base/dex/"
# 同梱 iperf3: lib/<abi>/libiperf3.so（extractNativeLibs=true で展開され実行可能になる）
for abi in arm64-v8a armeabi-v7a x86_64 x86; do
  mkdir -p "$AAB_OUT/base/lib/$abi"
  cp "app/src/main/jniLibs/$abi/libiperf3.so" "$AAB_OUT/base/lib/$abi/libiperf3.so"
done
(cd "$AAB_OUT/base" && zip -q -r ../base.zip .)

echo "[3/4] bundletool build-bundle + validate"
# BundleConfig.json: uncompressNativeLibraries を無効化し、同梱 iperf3 を
# インストール時に nativeLibraryDir へ展開させる（実行に必要。既定では展開されず見つからない）
java -jar "$BUNDLETOOL" build-bundle --modules="$AAB_OUT/base.zip" \
  --config=BundleConfig.json \
  --output="$AAB_OUT/unsigned.aab" --overwrite
java -jar "$BUNDLETOOL" validate --bundle="$AAB_OUT/unsigned.aab"

echo "[4/4] sign (upload key)"
KS_PASS="$(head -n 1 "$KEYSTORE_PASSWORD_FILE")"
export KS_PASS
cp "$AAB_OUT/unsigned.aab" MultiNetMeasure.aab
jarsigner -keystore "$KEYSTORE" -storepass:env KS_PASS \
  -keypass:env KS_PASS -sigalg SHA256withRSA -digestalg SHA-256 \
  MultiNetMeasure.aab "${KEY_ALIAS:-muse}"
unset KS_PASS
jarsigner -verify MultiNetMeasure.aab
java -jar "$BUNDLETOOL" validate --bundle=MultiNetMeasure.aab
ls -la MultiNetMeasure.aab
