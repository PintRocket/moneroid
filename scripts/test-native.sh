#!/usr/bin/env bash
# Native host tests. pipe_body runs on the host; tests needing epee/Boost run in the
# test image and need the patched work tree from scripts/build-native.sh. The wallet session
# test links the x86_64 wallet2 (scripts/build-native.sh x86_64-linux-android all) and is
# skipped without it.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
"$root/wallet-service/src/test/cpp/run.sh"
if [ -f "$root/native/.work/out/x86_64/lib/libwallet.a" ]; then
    "$root/wallet-service/src/test/cpp/run-wallet-session.sh"
else
    echo "wallet_session_test: skipped, no x86_64 libraries"
fi
podman build -q -t moneroid-native:m2 -f "$root/native/Containerfile" "$root/native" >/dev/null
podman build -q -t moneroid-native-test:m2 -f "$root/native/Containerfile.test" "$root/native" >/dev/null
podman run --rm --memory=3g -v "$root:/src:ro" -v "$root/native/.work:/work:ro" \
    moneroid-native-test:m2 bash /src/wallet-service/src/test/cpp/run-in-container.sh
