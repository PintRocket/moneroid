#!/usr/bin/env bash
# Checks hardening properties of shared libraries (Android .so files):
#   16 KB-aligned LOAD segments, full RELRO (GNU_RELRO + BIND_NOW), non-executable stack,
#   no text relocations, stack protector in use, FORTIFY in use (if libc calls are made),
#   no RPATH/RUNPATH, stripped of debug info.
# Usage: scripts/check-elf.sh <lib.so|dir|apk> ...   (uses the pinned NDK's llvm-readelf)
set -euo pipefail
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-/opt/android-sdk}/ndk/30.0.16248370}"
readelf="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
[ -x "$readelf" ] || { echo "llvm-readelf not found at $readelf" >&2; exit 2; }

tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
libs=()
for a in "$@"; do
    if [ -d "$a" ]; then while IFS= read -r f; do libs+=("$f"); done < <(find "$a" -name '*.so' | sort)
    elif [[ "$a" == *.apk || "$a" == *.aab ]]; then
        d="$tmp/$(basename "$a")"; mkdir -p "$d"; unzip -q -o "$a" 'lib/*' -d "$d" 2>/dev/null || true
        while IFS= read -r f; do libs+=("$f"); done < <(find "$d" -name '*.so' | sort)
    else libs+=("$a"); fi
done
[ "${#libs[@]}" -gt 0 ] || { echo "no .so files found" >&2; exit 2; }

fail=0
for so in "${libs[@]}"; do
    problems=()
    ph="$("$readelf" -lW "$so")"; dyn="$("$readelf" -dW "$so")"; syms="$("$readelf" --dyn-syms -W "$so")"
    sec="$("$readelf" -SW "$so")"
    while read -r align; do
        [ $((align)) -ge 16384 ] || problems+=("LOAD align $align < 16 KB")
    done < <(awk '$1=="LOAD"{print $NF}' <<<"$ph")
    grep -q 'GNU_RELRO' <<<"$ph" || problems+=("no GNU_RELRO")
    grep -qE 'BIND_NOW|FLAGS_1.*NOW' <<<"$dyn" || problems+=("no BIND_NOW")
    awk '$1=="GNU_STACK"' <<<"$ph" | grep -q 'RWE' && problems+=("executable stack")
    grep -q 'TEXTREL' <<<"$dyn" && problems+=("text relocations")
    grep -qE 'RPATH|RUNPATH' <<<"$dyn" && problems+=("RPATH/RUNPATH set")
    grep -q '__stack_chk_fail' <<<"$syms" || problems+=("no stack protector (__stack_chk_fail)")
    if grep -qE ' (memcpy|read|strlen|memmove|vsnprintf)$' <<<"$syms" && ! grep -q '_chk' <<<"$syms"; then
        problems+=("libc calls without any FORTIFY _chk variants")
    fi
    grep -q '\.debug_' <<<"$sec" && problems+=("debug sections present (not stripped)")
    if [ "${#problems[@]}" -eq 0 ]; then echo "OK   $so"
    else fail=1; echo "FAIL $so"; printf '       - %s\n' "${problems[@]}"; fi
done
exit $fail
