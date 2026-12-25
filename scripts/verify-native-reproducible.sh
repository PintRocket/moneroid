#!/usr/bin/env bash
# Rebuilds the native libraries for one ABI from scratch (depends cache included; only
# the verified source downloads are reused) and compares every output with the previous
# build. Usage: scripts/verify-native-reproducible.sh [aarch64-linux-android|x86_64-linux-android]
# Takes about an hour per ABI on 3 cores. Run it alone (memory).
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
host="${1:-aarch64-linux-android}"
case "$host" in aarch64-*) abi=arm64-v8a;; x86_64-*) abi=x86_64;; *) echo "bad host" >&2; exit 2;; esac
out="$root/native/.work/out/$abi"
[ -d "$out/lib" ] || { echo "no previous build in $out: run scripts/build-native.sh $host first" >&2; exit 2; }

hashes() { (cd "$out" && find lib include -type f -print0 | sort -z | xargs -0 sha256sum); }
before="$(mktemp)"; after="$(mktemp)"; trap 'rm -f "$before" "$after"' EXIT
hashes > "$before"

rm -rf "$root/native/.work/$host" "$root/native/.cache/built/$host"
"$root/scripts/build-native.sh" "$host" all
hashes > "$after"

if diff -u "$before" "$after"; then
    echo "REPRODUCIBLE: $abi native outputs ($(wc -l < "$after") files) identical"
else
    echo "NOT REPRODUCIBLE: $abi (diff above)"; exit 1
fi
