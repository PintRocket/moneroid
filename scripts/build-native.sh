#!/usr/bin/env bash
# Builds the native Monero libraries in the pinned container (native/Containerfile).
#   scripts/build-native.sh <aarch64-linux-android|x86_64-linux-android> [depends|wallet|all]
# Downloads and built packages are cached in native/.cache; the work tree is in native/.work.
# The container gets a memory cap so a compile can't push the host into the OOM killer.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
"$root/scripts/verify-monero-tag.sh"
mkdir -p "$root/native/.cache" "$root/native/.work"
# The container's build user (uid 1000) writes to both folders. Root hands them over; for anyone
# else podman maps the caller to that user.
user=()
if [ "$(id -u)" = 0 ]; then chown 1000:1000 "$root/native/.cache" "$root/native/.work"
else user=(--userns=keep-id:uid=1000,gid=1000); fi
podman build -q -t moneroid-native:m2 -f "$root/native/Containerfile" "$root/native" >/dev/null
exec podman run --rm "${user[@]}" --memory="${MEMORY:-4g}" -e JOBS="${JOBS:-3}" \
    -v "$root:/src:ro" -v "$root/native/.cache:/cache" -v "$root/native/.work:/work" \
    moneroid-native:m2 bash /src/native/build-in-container.sh "$@"
