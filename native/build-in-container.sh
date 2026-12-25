#!/usr/bin/env bash
# Runs inside the moneroid-native container. Builds Monero's dependencies and the
# wallet libraries for one Android ABI from the read-only source tree at /src.
#   build-in-container.sh <aarch64-linux-android|x86_64-linux-android> [depends|wallet|all]
set -euo pipefail
host="$1"; what="${2:-all}"
case "$host" in aarch64-linux-android|x86_64-linux-android) ;; *) echo "bad host: $host" >&2; exit 2;; esac
jobs="${JOBS:-3}"
work="/work/$host/monero"

# Re-create the work tree whenever the patch set changes.
patchset="$(cat /src/native/patches/*.patch | sha256sum | cut -d' ' -f1)"
if [ "$(cat "$work/.moneroid-patched" 2>/dev/null)" != "$patchset" ]; then
    rm -rf "$work" && mkdir -p "$work"
    # Copy the pinned sources without the submodule's git metadata.
    tar -C /src/native/monero --exclude=.git -cf - . | tar -C "$work" -xf -
    for p in /src/native/patches/*.patch; do patch -s -p1 -d "$work" < "$p"; done
    echo "$patchset" > "$work/.moneroid-patched"
fi

if [ "$what" = depends ] || [ "$what" = all ]; then
    make -C "$work/contrib/depends" HOST="$host" -j"$jobs" \
        SOURCES_PATH=/cache/sources BASE_CACHE=/cache/built
fi

if [ "$what" = wallet ] || [ "$what" = all ]; then
    cmake -S "$work" -B "$work/build" \
        -DCMAKE_TOOLCHAIN_FILE="$work/contrib/depends/$host/share/toolchain.cmake" \
        -DCMAKE_BUILD_TYPE=Release -DBUILD_GUI_DEPS=ON -DSTATIC=ON \
        -DUSE_DEVICE_TREZOR=OFF -DBUILD_TESTS=OFF -DBUILD_DOCUMENTATION=OFF -DMANUAL_SUBMODULES=1
    # v0.18 has no wallet_merged target: wallet_api pulls in wallet and every library
    # it depends on. Our JNI uses wallet2 directly; wallet_api is built only for its deps.
    cmake --build "$work/build" --target wallet_api -j"$jobs"

    # Collect static libs and headers for the Gradle/CMake JNI build.
    case "$host" in aarch64-*) abi=arm64-v8a;; x86_64-*) abi=x86_64;; esac
    out="/work/out/$abi"; rm -rf "$out"; mkdir -p "$out/lib" "$out/include"
    find "$work/build" -name '*.a' -exec cp {} "$out/lib/" \;
    cp "$work/contrib/depends/$host/lib/"*.a "$out/lib/"
    rm -f "$out/lib/"libboost_*test*.a "$out/lib/"libboost_prg_exec_monitor.a
    ( cd "$work" && find src contrib/epee/include external/easylogging++ external/db_drivers/liblmdb \
        external/rapidjson/include external/supercop/include external/boost -name '*.h' -o -name '*.hpp' -o -name '*.inl' \
      | tar -cf - -T - ) | tar -C "$out/include" -xf -
    cp -r "$work/contrib/depends/$host/include/." "$out/include/depends/"
    ( cd "$work/build" && find . -name '*.h' | tar -cf - -T - ) | tar -C "$out/include/build" -xf - 2>/dev/null \
      || { mkdir -p "$out/include/build" && ( cd "$work/build" && find . -name '*.h' | tar -cf - -T - ) | tar -C "$out/include/build" -xf -; }
    ls "$out/lib" | wc -l
fi
