#!/usr/bin/env bash
# Builda neutts.aar dal sorgente ufficiale pinnato e lo mette in app/libs/.
# Serve: JDK, Android SDK (platform), NDK r28+ in ANDROID_NDK. Telemetria spenta.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PIN="4041ce56190932e061ba9103e3175ddc9f29e868"
SRC="${NEUTTS_SRC:-$HERE/.neutts-upstream}"
if [[ ! -d "$SRC/runtime" ]]; then
    git clone --recurse-submodules https://github.com/neuphonic/neutts.git "$SRC"
    git -C "$SRC" checkout "$PIN"
    git -C "$SRC" submodule update --init --recursive
fi
export NEUTTS_TELEMETRY_URL=""
cd "$SRC/runtime"
scripts/build_android.sh --abi arm64-v8a
mkdir -p "$HERE/app/libs"
cp dist/android/neutts.aar "$HERE/app/libs/neutts.aar"
echo "OK: $HERE/app/libs/neutts.aar"
