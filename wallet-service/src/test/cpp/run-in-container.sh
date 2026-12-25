#!/usr/bin/env bash
# Runs inside moneroid-native-test: tests that need Monero's epee and Boost.
# Host build against Debian's Boost/OpenSSL (Containerfile.test): this tests our logic,
# not the Boost 1.69 the Android build links.
set -euo pipefail
host="${1:-aarch64-linux-android}"
m="/work/$host/monero"
src=/src/wallet-service/src/main/cpp; t=/src/wallet-service/src/test/cpp
out="$(mktemp -d)"; trap 'rm -rf "$out"' EXIT
c++ -std=c++14 -O1 -g -Wall -Wextra -fsanitize=address,undefined -fno-sanitize-recover=all \
    -I"$src" -I"$m/contrib/epee/include" -I"$m/src" -I"$m/external/easylogging++" -DAUTO_INITIALIZE_EASYLOGGINGPP -DBOOST_ALL_NO_LIB \
    "$src/pipe_body.cpp" "$src/gateway_http_client.cpp" "$t/gateway_http_client_test.cpp" \
    "$m/contrib/epee/src/memwipe.c" "$m/contrib/epee/src/wipeable_string.cpp" \
    "$m/contrib/epee/src/http_base.cpp" "$m/contrib/epee/src/abstract_http_client.cpp" \
    "$m/contrib/epee/src/portable_storage.cpp" "$m/contrib/epee/src/parserse_base_utils.cpp" \
    "$m/contrib/epee/src/string_tools.cpp" "$m/contrib/epee/src/hex.cpp" "$m/contrib/epee/src/int-util.cpp" "$m/contrib/epee/src/net_parse_helpers.cpp" \
    "$m/external/easylogging++/easylogging++.cc" "$m/contrib/epee/src/byte_slice.cpp" "$m/contrib/epee/src/byte_stream.cpp" \
    -o "$out/gateway_test" -pthread -lboost_regex -lboost_filesystem -lboost_thread -lssl -lcrypto
"$out/gateway_test"
