#!/usr/bin/env bash
# The wallet session against the real wallet2: a static x86_64 Android executable, which a
# Linux host can run. Includes and libraries as in src/main/cpp/CMakeLists.txt.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; src="$here/../../main/cpp"
m="$here/../../../../native/.work/out/x86_64"
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-/opt/android-sdk}/ndk/30.0.16248370}"
cxx="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/x86_64-linux-android29-clang++"
out="$(mktemp -d)"; trap 'rm -rf "$out"' EXIT
includes=(-I"$src")
for d in src contrib/epee/include external/easylogging++ external/rapidjson/include \
    external/supercop/include external/db_drivers/liblmdb external depends build; do
    includes+=(-isystem "$m/include/$d")
done
printf '%s\n' "$src"/{pipe_body,gateway_http_client}.cpp "$src"/wallet_{session,accounts,contacts,send,secrets,cold,multisig}.cpp \
    "$here/wallet_session_test.cpp" |
    xargs -P "${JOBS:-3}" -I{} sh -c 'f="$1"; shift; exec "$@" -c "$f" -o "$0/$(basename "$f" .cpp).o"' \
        "$out" {} "$cxx" -std=c++14 -O1 -Wall "${includes[@]}"
"$cxx" -static "$out"/*.o -Wl,--start-group "$m"/lib/*.a -Wl,--end-group -o "$out/wallet_session_test"
"$out/wallet_session_test"
