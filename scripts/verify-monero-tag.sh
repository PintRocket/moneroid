#!/usr/bin/env bash
# Verifies that native/monero is checked out at the signed tag pinned in
# native/MONERO_VERSION, using only the keys committed in native/keys/.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tag="$(tr -d '[:space:]' < "$root/native/MONERO_VERSION")"
home="$(mktemp -d)"; trap 'rm -rf "$home"' EXIT
GNUPGHOME="$home" gpg --quiet --import "$root"/native/keys/*.asc 2>/dev/null
sub="$root/native/monero"
git -C "$sub" fetch --quiet --depth 1 origin tag "$tag" 2>/dev/null || true
want="$(git -C "$sub" rev-parse "$tag^{commit}")"
have="$(git -C "$sub" rev-parse HEAD)"
[ "$want" = "$have" ] || { echo "native/monero is at $have, $tag is $want" >&2; exit 1; }
GNUPGHOME="$home" git -C "$sub" verify-tag "$tag" 2>&1 | grep -q 'Good signature' \
    || { echo "tag $tag: signature not valid against native/keys" >&2; exit 1; }
echo "OK: native/monero = $tag ($have), signature good"
