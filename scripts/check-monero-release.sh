#!/usr/bin/env bash
# Compares the pinned Monero version (native/MONERO_VERSION) with the latest upstream
# release of monero-project/monero on GitHub.
#
#   scripts/check-monero-release.sh
#
# Exit status: 0 = up to date, 10 = newer release available, 1 = error.
# The release-tracking workflow (.github/workflows/monero-release.yml) runs this weekly
# and opens an issue when a newer release appears.
#
# This is a maintainer tool. The app itself never checks for updates.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
pinned="$(tr -d '[:space:]' < "$root/native/MONERO_VERSION")"

# Generic User-Agent: no personal or project-identifying data. GITHUB_TOKEN (set in CI)
# only raises the API rate limit.
auth=()
if [ -n "${GITHUB_TOKEN:-}" ]; then auth=(-H "Authorization: Bearer $GITHUB_TOKEN"); fi
json="$(curl -fsSL --proto '=https' --tlsv1.2 \
    -H 'Accept: application/vnd.github+json' -H 'User-Agent: release-check' "${auth[@]}" \
    https://api.github.com/repos/monero-project/monero/releases/latest)"

latest="$(printf '%s' "$json" | grep -o '"tag_name"[[:space:]]*:[[:space:]]*"[^"]*"' | head -1 | sed 's/.*"\([^"]*\)"$/\1/')"
url="$(printf '%s' "$json" | grep -o '"html_url"[[:space:]]*:[[:space:]]*"[^"]*releases/tag[^"]*"' | head -1 | sed 's/.*"\([^"]*\)"$/\1/')"

if ! [[ "$latest" =~ ^v[0-9]+(\.[0-9]+)+$ ]]; then
    echo "error: unexpected tag from GitHub: '$latest'" >&2
    exit 1
fi

# The submodule must match the pin.
if [ -d "$root/native/monero/.git" ] || [ -f "$root/native/monero/.git" ]; then
    sub="$(git -C "$root/native/monero" describe --tags --exact-match 2>/dev/null || echo unknown)"
    if [ "$sub" != "$pinned" ]; then
        echo "error: native/monero submodule is at '$sub' but MONERO_VERSION pins '$pinned'" >&2
        exit 1
    fi
fi

echo "pinned: $pinned"
echo "latest: $latest"
if [ "$pinned" = "$latest" ]; then
    echo "up to date"
    exit 0
fi
newest="$(printf '%s\n%s\n' "$pinned" "$latest" | sort -V | tail -1)"
if [ "$newest" = "$pinned" ]; then
    echo "pinned version is newer than upstream 'latest'; check the pin" >&2
    exit 1
fi
echo "NEWER RELEASE AVAILABLE: $latest  $url"
echo "Before bumping: read the release notes for security fixes; scripts/verify-monero-tag.sh checks the"
echo "tag signature against native/keys. Then update the submodule and MONERO_VERSION, and re-check native/patches."
exit 10
