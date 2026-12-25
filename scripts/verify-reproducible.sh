#!/usr/bin/env bash
# Builds the release APK twice, from two fresh copies of the source tree at different
# paths, and checks that the results are byte-identical. This is the core of the CI
# reproducibility job; it runs the same way on any host.
#
#   scripts/verify-reproducible.sh [work-dir]
#
# Exit status 0 = identical. On mismatch, runs diffoscope if it is installed.
set -euo pipefail

src="$(cd "$(dirname "$0")/.." && pwd)"
work="${1:-$(mktemp -d)}"
apk=app/build/outputs/apk/release/app-release-unsigned.apk

copy() {
    rm -rf "$1" && mkdir -p "$1"
    # Source only: no build outputs, caches or local SDK paths.
    tar -C "$src" \
        --exclude=./build --exclude='./*/build' --exclude=./.gradle --exclude=./.kotlin \
        --exclude=./.git --exclude=./local.properties --exclude='./*/.cxx' \
        --exclude=./native/.cache --exclude=./native/.work \
        -cf - . | tar -C "$1" -xf -
    # Prebuilt wallet2 libraries from scripts/build-native.sh (the native part has its own
    # double-build check in the container; this one covers the JNI link and packaging).
    if [ -d "$src/native/.work/out" ]; then
        mkdir -p "$1/native/.work" && cp -a "$src/native/.work/out" "$1/native/.work/"
    fi
    if [ -f "$src/local.properties" ]; then cp "$src/local.properties" "$1/"; fi
}

# Builds run one at a time with no Gradle daemon left over from earlier work: two 3 GB
# build JVMs at once can exhaust a small host's memory (the OOM killer then ends the build).
"$src/gradlew" -p "$src" --stop --quiet || true
for n in a b; do
    echo "== build $n ($work/$n)"
    copy "$work/$n"
    (cd "$work/$n" && ./gradlew --no-daemon --quiet ${MONEROID_ABIS:+-Pmoneroid.abis=$MONEROID_ABIS} assembleRelease \
        && ./gradlew --stop --quiet)
done

ha=$(sha256sum "$work/a/$apk" | cut -d' ' -f1)
hb=$(sha256sum "$work/b/$apk" | cut -d' ' -f1)
echo "a: $ha"
echo "b: $hb"
if [ "$ha" = "$hb" ]; then
    echo "REPRODUCIBLE"
else
    echo "NOT REPRODUCIBLE" >&2
    command -v diffoscope >/dev/null && diffoscope "$work/a/$apk" "$work/b/$apk" || true
    exit 1
fi
