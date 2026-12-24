#!/bin/bash
set -e
cd "$(dirname "$0")"
TC="${ANDROID_TOOLCHAIN:-$HOME/workspace/android-toolchain}"
export JAVA_HOME="${JAVA_HOME:-$TC/jdk}"
BT="$TC/sdk/build-tools/36.0.0"
AJAR="$TC/sdk/platforms/android-36/android.jar"
PATH="$JAVA_HOME/bin:$BT:$PATH"
OUT=build-manual; rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"
echo "[1/6] aapt2 compile"
aapt2 compile --dir app/src/main/res -o "$OUT/res.zip"
echo "[2/6] aapt2 link"
aapt2 link -o "$OUT/unsigned.apk" -I "$AJAR" --manifest app/src/main/AndroidManifest.xml \
  --java "$OUT/gen" --min-sdk-version 24 --target-sdk-version 36 --version-code 26 --version-name 2.10 "$OUT/res.zip"
echo "[3/6] javac"
find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -cp "$AJAR" -d "$OUT/classes" @"$OUT/sources.txt" 2>/dev/null || \
javac -encoding UTF-8 -cp "$AJAR" -d "$OUT/classes" @"$OUT/sources.txt"
echo "[4/6] d8"
d8 --lib "$AJAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
echo "[5/6] package + zipalign"
cp "$OUT/unsigned.apk" "$OUT/withdex.apk"
(cd "$OUT/dex" && zip -q "../withdex.apk" classes.dex)
# 同梱 iperf3: jniLibs を lib/<abi>/libiperf3.so として APK に入れる
# (extractNativeLibs=true なのでインストール時に nativeLibraryDir へ展開され、アプリから実行可能になる)
rm -rf "$OUT/stage"; mkdir -p "$OUT/stage"
for abi in arm64-v8a armeabi-v7a x86_64 x86; do
  mkdir -p "$OUT/stage/lib/$abi"
  cp "app/src/main/jniLibs/$abi/libiperf3.so" "$OUT/stage/lib/$abi/libiperf3.so"
done
(cd "$OUT/stage" && zip -q -r "../withdex.apk" lib)
zipalign -p -f 4 "$OUT/withdex.apk" "$OUT/aligned.apk"
echo "[6/6] sign"
# 署名鍵は環境変数で指定する（鍵の置き場所をリポジトリに書かない）
if [ -z "${KEYSTORE:-}" ] || [ -z "${KEYSTORE_PASSWORD_FILE:-}" ]; then
  echo "ERROR: set KEYSTORE and KEYSTORE_PASSWORD_FILE" >&2
  exit 1
fi
KEY_ALIAS="${KEY_ALIAS:-muse}"
export MUSE_KS_PASS="$(cat "$KEYSTORE_PASSWORD_FILE")"
apksigner sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass env:MUSE_KS_PASS --key-pass env:MUSE_KS_PASS \
  --out MultiNetMeasure.apk "$OUT/aligned.apk"
apksigner verify --print-certs MultiNetMeasure.apk | head -3
ls -la MultiNetMeasure.apk
