#!/usr/bin/env bash
# Dev loop: build a debug APK (arm64) with the next build number and install it over adb if a
# phone is connected. With moneroid.apkDir=<folder> in local.properties (not in git), the APK is
# also copied there, e.g. for a web server the phone updates from.
#
#   scripts/dev.sh            build, publish if set up, install if a phone is connected
#   scripts/dev.sh --no-publish
#
# Native libraries (wallet2 + deps) are rebuilt in the container only when their pinned
# inputs change: Monero commit, patches, container and build script.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
publish=1; [ "${1:-}" = "--no-publish" ] && publish=0

host=aarch64-linux-android; abi=arm64-v8a
apk_dir="$(sed -n 's/^moneroid\.apkDir=//p' local.properties 2>/dev/null || true)"
counter="$root/.dev-build-number"

# 1. Native libraries: rebuild only if an input changed.
inputs="$( { git -C native/monero rev-parse HEAD; cat native/MONERO_VERSION native/patches/*.patch \
    native/Containerfile native/build-in-container.sh; } | sha256sum | cut -d' ' -f1)"
stamp="native/.work/out/$abi/.inputs"
if [ "$(cat "$stamp" 2>/dev/null)" != "$inputs" ]; then
    echo "== native inputs changed: rebuilding wallet2 for $abi (long)"
    scripts/build-native.sh "$host" all
    echo "$inputs" > "$stamp"
fi

# 2. Debug APK with the next build number.
n=$(( $(cat "$counter" 2>/dev/null || echo 0) + 1 ))
echo "== building dev build $n"
./gradlew --quiet -Pmoneroid.devBuild="$n" :app:assembleDebug
./gradlew --stop --quiet
apk="$root/app/build/outputs/apk/debug/app-debug.apk"
scripts/check-elf.sh "$apk"
echo "$n" > "$counter"

# 3. Publish: copy beside, then rename, so the server never serves half a file.
if [ "$publish" = 1 ] && [ -n "$apk_dir" ]; then
    if [ -d "$apk_dir" ] && [ -w "$apk_dir" ]; then
        install -m 0644 "$apk" "$apk_dir/.moneroid-dev.apk.tmp"
        mv -f "$apk_dir/.moneroid-dev.apk.tmp" "$apk_dir/moneroid-dev.apk"
        echo "== published dev build $n ($(sha256sum "$apk" | cut -c1-16)…)"
    else
        echo "== not published: $apk_dir missing or not writable" >&2
    fi
fi

# 4. adb, if a phone is attached.
if command -v adb >/dev/null && [ "$(adb get-state 2>/dev/null || true)" = device ]; then
    adb install -r "$apk"
    adb shell am start -n com.moneroid.wallet.dev/com.moneroid.app.MainActivity
fi
