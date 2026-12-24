# マルチ回線測定

[English](README.md) | 日本語

複数の回線（ネットワークインタフェース）ごとに並列で通信速度と応答速度を測る Android アプリです。WebView を使わないネイティブ実装（Java のみ、外部依存なし）です。

個人の活動として開発・公開しているフリーソフトです。作者の所属組織とは関係ありません。無保証で提供します。

パッケージ名: `io.github.khys.multinetmeasure` / minSdk 24 / targetSdk 36

## ダウンロードとインストール

[Releases](../../releases) から `MultiNetMeasure-public.apk` をダウンロードしてインストールしてください（Android 9 以降、root 不要）。Play ストア外の APK のため、端末の設定でインストール許可が必要な場合があります。

公開版 APK では、後述の Cloudflare 測定は無効化されています（iperf3 と ping のみ）。

## 測定手段

画面は「測定／結果／設定」の3セクション構成です。測定タブで手段を切り替えます。

- **iperf3**: 同梱の iperf3 3.22（root 不要、Android 9 以降）または端末内蔵・カスタムパスのバイナリを、インタフェース行ごとに宛先ホスト／ポートを分けて並列実行します。上り／下り（-R）、UDP（-u/-b）、--bind-dev、追加引数に対応。iperf3 サーバーは1ポートで同時に1テストしか受け付けないため、並列測定では行ごとにポートをずらしてください。
- **Cloudflare**: speed.cloudflare.com へ、チェックしたインタフェースごとにその回線経由で並列にダウンロード／アップロード測定します。自前サーバーは不要です。測定サイズ指定／時間指定、ストリーム数（1〜8）、ウォームアップ除外、IPバージョン選択、レイテンシ測定に対応。なお、このエンドポイントは外部アプリ向けに保証された API ではありません。そのため公開版 APK（Releases 配布）では Cloudflare タブを無効化しています。ソースからビルドした場合は有効です。時間指定モードは速い回線ほどデータ通信量が増える点に注意してください。
- **ping**: システム ping を `ping -I <インタフェース名>` で行ごとに実行し、平均 ms とパケットロスを表示します。

回線の固定は、ConnectivityManager の Network をインタフェース名で照合してバインドする方法を優先し、見つからなければ requestNetwork、送信元 IP バインドの順にフォールバックします。使った方法は結果ログに残ります。デュアル SIM の同時通信（DSDA）対応端末では、SIM ごとの並列測定も同じ仕組みで成立する想定です（DSDS 端末ではデータ同時通信ができないため不可）。

結果セクションには、スループットとレイテンシのリアルタイム折れ線グラフ（インタフェースごとに色分け＋凡例）と、各プロセスの結果カード（タップでログ全文）が表示されます。

設定セクションでは、検出されたインタフェースの行ごとに、並列実行の対象チェックと宛先ホスト／ポートを設定できます。宛先ホストは iperf3 と ping で共通、ポートは iperf3 のみが使います（Cloudflare は宛先・ポートとも固定）。測定中は画面オン維持＋WakeLock でスリープを防げます（切替可、既定オン）。

## レポート送信

設定セクションの「レポートを送信」で、測定ログ（宛先ホスト、解決アドレス、インタフェース名/IP、速度結果を含む）と設定値、クラッシュ記録をテキストとして共有できます。測定ログはそのまま含める設計です。送信はボタンを押して共有シートで宛先を選んだときだけ行われ、自動送信はありません。

## ビルド

Gradle を使わない手動ビルドです（aapt2 → javac → d8 → zipalign → apksigner）。

```bash
bash build-manual.sh   # MultiNetMeasure.apk を生成
bash build-public.sh   # 公開版 MultiNetMeasure-public.apk を生成（Cloudflare 無効）
KEYSTORE=<keystore> KEYSTORE_PASSWORD_FILE=<password-file> bash build-aab.sh  # Play 用 AAB を生成
```

### 同梱 iperf3 バイナリの入手と配置

同梱 iperf3 のバイナリ（`libiperf3.so`、4 ABI 分）はリポジトリに含まれていません。clone しただけではビルドできないため、ビルド前に下記の固定バージョンを入手し、ハッシュを照合してから配置してください。`build-manual.sh` / `build-aab.sh` は4 ABI 分すべてを要求します。

- バージョン: **iperf 3.22**（3.22.1 / 3.22.2 ではありません。バイナリ内の文字列 `iperf 3.22` で確認）
- 出典: iperf 公式ドキュメントからリンクされている [davidBar-On/android-iperf3](https://github.com/davidBar-On/android-iperf3) の NDK ビルド（Android 9.0+ / API 28 向け、NDK r28c、clang 19.0.1）
- 入手方法: 上記リポジトリの `gh-pages` ブランチにある `libs/<abi>/iperf3.22` を、ABI ごとに GitHub のダウンロード機能で取得します（上流 README は `wget` ではなく GitHub のダウンロード機能の使用を推奨しています）。
- 配置場所: 取得したファイルを `libiperf3.so` にリネームし、`app/src/main/jniLibs/<abi>/libiperf3.so` へ配置します（例: `libs/arm64-v8a/iperf3.22` → `app/src/main/jniLibs/arm64-v8a/libiperf3.so`）。

配置後、リポジトリルートで次のコマンドを実行し、4ファイルすべて `OK` になることを確認してください。ハッシュが一致しない場合は、別バージョンや上流で差し替えられたファイルの可能性があるため、そのままビルドせず原因を確認してください。

```bash
sha256sum -c <<'EOF'
ee7e261bd267c9ac073f1762f10f7333873280cc0aa348776936f03a3da5e40b  app/src/main/jniLibs/arm64-v8a/libiperf3.so
e8883ef890fc29a90976c97a195fb1d153f09328588fcc66e09743c70a490d48  app/src/main/jniLibs/armeabi-v7a/libiperf3.so
7290adbb5b5c8fb3b65dfb3bb6aeaae9d5bb58c69dfd81bc590bcce98262c4b7  app/src/main/jniLibs/x86/libiperf3.so
b9c24ecdcaea881f4a7d094667586fdc4ad8a56e8611317df59e21a5b82baa87  app/src/main/jniLibs/x86_64/libiperf3.so
EOF
```

| ABI | サイズ (bytes) | SHA-256 |
| --- | ---: | --- |
| arm64-v8a | 134704 | `ee7e261bd267c9ac073f1762f10f7333873280cc0aa348776936f03a3da5e40b` |
| armeabi-v7a | 100012 | `e8883ef890fc29a90976c97a195fb1d153f09328588fcc66e09743c70a490d48` |
| x86 | 144812 | `7290adbb5b5c8fb3b65dfb3bb6aeaae9d5bb58c69dfd81bc590bcce98262c4b7` |
| x86_64 | 140856 | `b9c24ecdcaea881f4a7d094667586fdc4ad8a56e8611317df59e21a5b82baa87` |

`extractNativeLibs=true` のため、インストール時に nativeLibraryDir へ展開されて実行可能になります。

## ライセンス

アプリ本体は [MIT License](LICENSE) です。同梱の iperf3 バイナリは ESnet / Lawrence Berkeley National Laboratory のもので、BSD 3-Clause License です。詳細は [THIRD-PARTY-LICENSES.md](THIRD-PARTY-LICENSES.md) を参照してください。

## 変更履歴

- v2.10: Play 版で同梱 iperf3 が展開されず見つからない問題を修正（AAB の BundleConfig で native ライブラリの展開を有効化）。
- v2.9: Play 内部テスト配布へ移行。パッケージ名を `io.github.khys.multinetmeasure` に変更（旧版とは別アプリ扱いで、設定は引き継がれません）、targetSdk 36、レポート送信を追加。
- v2.8: UI 全体見直し。測定カードを「ボタン → 要約 → 設定」の順に統一し、説明文を圧縮。
- v2.7: 画面を「測定／結果／設定」の3セクションに整理。グラフは結果セクションに配置。
- v2.5: グラフを常時表示の枠にし、インタフェースごとの系列を色分け＋凡例で重ね描き。
- v2.2: Cloudflare 時間指定モードのレート制限（HTTP 429）対策と、途中失敗時の集計修正。
- v2.1: スループット／レイテンシのリアルタイム折れ線グラフを追加。
- v2.0: iperf3／Cloudflare／ping をタブ切り替え化。
- v1.14: Cloudflare の時間指定モード、ウォームアップ除外、IPバージョン選択、レイテンシ測定を追加。
- v1.13: Cloudflare 測定を複数ストリーム化（既定4本）。
- v1.12: 非デフォルト回線へのバインドに必要な CHANGE_NETWORK_STATE 権限を追加し、Wi-Fi オン状態でのモバイル回線並列測定が成立。
- v1.5: アプリ名を「マルチ回線測定」に変更し、画面をカード構成に再編。
- v1.4: ping 測定を追加。
- v1.3: 並列実行の単位を「インタフェース行 × 行ごとの宛先」に作り替え。
- v1.1: iperf3 を同梱し、root なしで実行可能に。
