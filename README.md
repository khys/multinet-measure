# MultiNetMeasure （マルチ回線測定）

English | [日本語](README.ja.md)

An Android app that measures throughput and latency in parallel across
multiple network interfaces. Native implementation without WebView
(Java only, no external dependencies).

This is free software developed and published as a personal project.
It is not affiliated with the author's employer. Provided without warranty.

Package: `io.github.khys.multinetmeasure` / minSdk 24 / targetSdk 36

## Download and install

Download `MultiNetMeasure-public.apk` from [Releases](../../releases) and
install it (Android 9 or later, no root required). Since the APK is
distributed outside the Play Store, you may need to allow installation
from your browser or file manager in the system settings.

In the public APK, the Cloudflare measurement described below is disabled
(iperf3 and ping only).

## Measurement methods

The screen has three sections: Measure / Results / Settings.
Tabs in the Measure section switch between methods.

- **iperf3**: Runs the bundled iperf3 3.22 (no root, Android 9+) or a
  built-in / custom-path binary in parallel, one process per interface row,
  each with its own destination host/port. Supports upload / download (-R),
  UDP (-u/-b), --bind-dev, and extra arguments. An iperf3 server accepts
  only one test per port at a time, so shift the port per row for parallel
  measurements.
- **Cloudflare**: Measures download/upload against speed.cloudflare.com in
  parallel over each checked interface. No server of your own is needed.
  Supports size-based / time-based modes, stream count (1-8), warm-up
  exclusion, IP version selection, and latency measurement. Note that this
  endpoint is not an API guaranteed for third-party apps, so the Cloudflare
  tab is disabled in the public APK (Releases). It is enabled when building
  from source. Time-based mode uses more data traffic on faster links.
- **ping**: Runs the system ping as `ping -I <interface>` per row and shows
  average ms and packet loss.

Interfaces are pinned by matching a ConnectivityManager Network by interface
name and binding to it, falling back to requestNetwork and then source-IP
binding. The method used is recorded in the result log. On DSDA-capable
dual-SIM devices, per-SIM parallel measurement should work the same way
(not possible on DSDS devices, which cannot use data on both SIMs at once).

The Results section shows real-time line graphs of throughput and latency
(color-coded per interface with a legend) and a result card per process
(tap for the full log).

In the Settings section, each detected interface row has a checkbox for
parallel execution and its own destination host/port. The destination host
is shared between iperf3 and ping; the port is used by iperf3 only
(Cloudflare has a fixed destination and port). During measurement the
screen can be kept on with a WakeLock (toggleable, on by default).

## Report sending

"Send report" in the Settings section shares the measurement log
(including destination hosts, resolved addresses, interface names/IPs, and
speed results), settings, and crash records as text. The log is included
as-is by design. Nothing is sent automatically; sending happens only when
you press the button and choose a destination in the share sheet.

## Building

Manual build without Gradle (aapt2 -> javac -> d8 -> zipalign -> apksigner).

```bash
bash build-manual.sh   # produces MultiNetMeasure.apk
bash build-public.sh   # produces the public MultiNetMeasure-public.apk (Cloudflare disabled)
KEYSTORE=<keystore> KEYSTORE_PASSWORD_FILE=<password-file> bash build-aab.sh  # Play AAB
```

Signing uses `KEYSTORE` / `KEYSTORE_PASSWORD_FILE` / `KEY_ALIAS` environment
variables when set.

### Obtaining and placing the bundled iperf3 binary

The bundled iperf3 binaries (`libiperf3.so`, 4 ABIs) are not included in
this repository, so a fresh clone cannot build until you obtain the pinned
version below, verify the hashes, and place the files.
`build-manual.sh` / `build-aab.sh` require all 4 ABIs.

- Version: **iperf 3.22** (not 3.22.1 / 3.22.2; check the `iperf 3.22`
  string inside the binary)
- Source: the NDK build from
  [davidBar-On/android-iperf3](https://github.com/davidBar-On/android-iperf3),
  linked from the official iperf documentation
  (Android 9.0+ / API 28, NDK r28c, clang 19.0.1)
- How to obtain: download `libs/<abi>/iperf3.22` from the `gh-pages` branch
  of that repository using GitHub's download feature for each ABI
  (the upstream README recommends GitHub's download feature over `wget`).
- Placement: rename each file to `libiperf3.so` and put it at
  `app/src/main/jniLibs/<abi>/libiperf3.so`
  (e.g. `libs/arm64-v8a/iperf3.22` ->
  `app/src/main/jniLibs/arm64-v8a/libiperf3.so`).

After placing the files, run the following in the repository root and
confirm all 4 files report `OK`. If a hash does not match, the file may be
a different version or replaced upstream; do not build with it until you
know why.

```bash
sha256sum -c <<'EOF'
ee7e261bd267c9ac073f1762f10f7333873280cc0aa348776936f03a3da5e40b  app/src/main/jniLibs/arm64-v8a/libiperf3.so
e8883ef890fc29a90976c97a195fb1d153f09328588fcc66e09743c70a490d48  app/src/main/jniLibs/armeabi-v7a/libiperf3.so
7290adbb5b5c8fb3b65dfb3bb6aeaae9d5bb58c69dfd81bc590bcce98262c4b7  app/src/main/jniLibs/x86/libiperf3.so
b9c24ecdcaea881f4a7d094667586fdc4ad8a56e8611317df59e21a5b82baa87  app/src/main/jniLibs/x86_64/libiperf3.so
EOF
```

| ABI | Size (bytes) | SHA-256 |
| --- | ---: | --- |
| arm64-v8a | 134704 | `ee7e261bd267c9ac073f1762f10f7333873280cc0aa348776936f03a3da5e40b` |
| armeabi-v7a | 100012 | `e8883ef890fc29a90976c97a195fb1d153f09328588fcc66e09743c70a490d48` |
| x86 | 144812 | `7290adbb5b5c8fb3b65dfb3bb6aeaae9d5bb58c69dfd81bc590bcce98262c4b7` |
| x86_64 | 140856 | `b9c24ecdcaea881f4a7d094667586fdc4ad8a56e8611317df59e21a5b82baa87` |

With `extractNativeLibs=true`, the binary is extracted to nativeLibraryDir
at install time and becomes executable by the app.

## License

The application code is under the [MIT License](LICENSE). The bundled
iperf3 binary belongs to ESnet / Lawrence Berkeley National Laboratory and
is under the BSD 3-Clause License. See
[THIRD-PARTY-LICENSES.md](THIRD-PARTY-LICENSES.md) for details.

## Changelog

- v2.10: Fixed the bundled iperf3 not being extracted (and thus not found)
  in the Play build (enabled native library extraction in the AAB
  BundleConfig).
- v2.9: Moved to Play internal test distribution. Renamed the package to
  `io.github.khys.multinetmeasure` (treated as a different app from the old
  version; settings do not carry over), targetSdk 36, added report sending.
- v2.8: Full UI review. Unified measurement cards as
  "buttons -> summary -> settings" and compressed descriptions.
- v2.7: Organized the screen into Measure / Results / Settings sections.
  Graphs live in the Results section.
- v2.5: Graphs became always-visible frames, with per-interface series
  color-coded and a legend.
- v2.2: Rate-limit (HTTP 429) handling for Cloudflare time-based mode and
  aggregation fixes for mid-measurement failures.
- v2.1: Added real-time throughput / latency line graphs.
- v2.0: iperf3 / Cloudflare / ping became tabs.
- v1.14: Added Cloudflare time-based mode, warm-up exclusion, IP version
  selection, and latency measurement.
- v1.13: Multi-stream Cloudflare measurement (default 4).
- v1.12: Added the CHANGE_NETWORK_STATE permission required to bind to
  non-default networks; parallel mobile measurement with Wi-Fi on works.
- v1.5: Renamed the app to マルチ回線測定 and reorganized into cards.
- v1.4: Added ping measurement.
- v1.3: Parallel execution unit became "interface row x per-row
  destination".
- v1.1: Bundled iperf3; works without root.
