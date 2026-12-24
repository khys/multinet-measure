#!/bin/bash
# Cloudflare 測定を有効化した APK / AAB を生成する（作者用）。
# 既定ビルド（build-manual.sh）では Cloudflare は無効。
# ソースを一時コピーして BuildVariant の定数を反転し、通常ビルドで署名する。
set -e
cd "$(dirname "$0")"
SRC="$PWD"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/app/src/main"
cp -r app/src/main/java app/src/main/res app/src/main/jniLibs "$TMP/app/src/main/"
cp app/src/main/AndroidManifest.xml "$TMP/app/src/main/"
cp build-manual.sh build-aab.sh BundleConfig.json "$TMP/"
sed -i 's/CLOUDFLARE_ENABLED = false/CLOUDFLARE_ENABLED = true/' \
  "$TMP/app/src/main/java/io/github/khys/multinetmeasure/BuildVariant.java"
grep -q 'CLOUDFLARE_ENABLED = true' \
  "$TMP/app/src/main/java/io/github/khys/multinetmeasure/BuildVariant.java"
(cd "$TMP" && bash build-manual.sh && bash build-aab.sh)
cp "$TMP/MultiNetMeasure.apk" "$SRC/MultiNetMeasure-full.apk"
cp "$TMP/MultiNetMeasure.aab" "$SRC/MultiNetMeasure-full.aab"
ls -la "$SRC/MultiNetMeasure-full.apk" "$SRC/MultiNetMeasure-full.aab"
