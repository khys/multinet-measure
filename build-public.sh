#!/bin/bash
# 公開版 APK（GitHub Releases 配布用）を生成する。
# Cloudflare 測定は speed.cloudflare.com の非公式エンドポイント利用のため、
# 公開配布物では無効化する（タブとカードを表示しない）。
# ソースを一時コピーして BuildVariant の定数を反転し、通常ビルドで署名する。
set -e
cd "$(dirname "$0")"
SRC="$PWD"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/app/src/main"
cp -r app/src/main/java app/src/main/res app/src/main/jniLibs "$TMP/app/src/main/"
cp app/src/main/AndroidManifest.xml "$TMP/app/src/main/"
cp build-manual.sh "$TMP/"
sed -i 's/CLOUDFLARE_ENABLED = true/CLOUDFLARE_ENABLED = false/' \
  "$TMP/app/src/main/java/io/github/khys/multinetmeasure/BuildVariant.java"
grep -q 'CLOUDFLARE_ENABLED = false' \
  "$TMP/app/src/main/java/io/github/khys/multinetmeasure/BuildVariant.java"
(cd "$TMP" && bash build-manual.sh)
cp "$TMP/MultiNetMeasure.apk" "$SRC/MultiNetMeasure-public.apk"
ls -la "$SRC/MultiNetMeasure-public.apk"
