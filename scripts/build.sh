#!/usr/bin/env bash
# Release build (docs/ARCHITECTURE.md "Signing key custody"): builds the unsigned release
# APK, checks it, and signs a copy with the maintainer's key. The key is read from the
# person building; it is never stored in the repository, CI or a build container.
#
#   scripts/build.sh                    # unsigned APK only (what CI builds and compares)
#   scripts/build.sh --sign <keystore>  # plus a signed copy; asks for the key alias and passwords
#
# Output: dist/moneroid-<version>-unsigned.apk, dist/moneroid-<version>.apk (signed),
# dist/SHA256SUMS. Needs the native libraries (scripts/build-native.sh) first.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-/opt/android-sdk}"
tools="$sdk/build-tools/37.0.0"
abis="${MONEROID_ABIS:-arm64-v8a}"
keystore=""
if [ "${1:-}" = "--sign" ]; then keystore="${2:?keystore path}"; fi

cd "$root"
if [ -n "$keystore" ] && ! grep -q '"info_source_url"[^>]*>https://' app/src/main/res/values/strings.xml; then
    echo "info_source_url is empty: a release must name its source (docs/RELEASING.md)" >&2; exit 2
fi
[ -d native/.work/out ] || { echo "native libraries missing: run scripts/build-native.sh aarch64-linux-android all" >&2; exit 2; }
./gradlew --stop --quiet || true
./gradlew --no-daemon --quiet -Pmoneroid.abis="$abis" ${MONEROID_COMMIT:+-Pmoneroid.commit=$MONEROID_COMMIT} \
    checkApiPolicyRelease checkManifestPolicyRelease assembleRelease
unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
scripts/check-elf.sh "$unsigned"

version="$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts | head -1)"
mkdir -p dist
cp "$unsigned" "dist/moneroid-$version-unsigned.apk"
if [ -n "$keystore" ]; then
    read -r -p "Key alias: " alias
    # apksigner prompts for the passwords itself, so they never appear in argv or the environment.
    "$tools/zipalign" -c -P 16 4 "$unsigned"
    # --alignment-preserved keeps the bytes of the unsigned APK, which docs/VERIFYING.md compares.
    "$tools/apksigner" sign --ks "$keystore" --ks-key-alias "$alias" \
        --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
        --alignment-preserved true \
        --out "dist/moneroid-$version.apk" "$unsigned"
    "$tools/apksigner" verify --print-certs "dist/moneroid-$version.apk"
    rm -f "dist/moneroid-$version.apk.idsig"
fi
(cd dist && sha256sum moneroid-"$version"*.apk > SHA256SUMS && cat SHA256SUMS)
