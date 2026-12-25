#!/usr/bin/env bash
# Host tests for the wallet-service native code that has no Android/Monero dependencies.
# Built with ASan + UBSan.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; src="$here/../../main/cpp"
out="$(mktemp -d)"; trap 'rm -rf "$out"' EXIT
c++ -std=c++14 -O1 -g -Wall -Wextra -Werror -fsanitize=address,undefined -fno-sanitize-recover=all \
    -I"$src" "$src/pipe_body.cpp" "$here/pipe_body_test.cpp" -o "$out/pipe_body_test" -pthread
"$out/pipe_body_test"
