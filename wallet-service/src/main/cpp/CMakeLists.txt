# JNI bridge loaded in the isolated ":wallet" process: wallet2 + the gateway HTTP client.
# wallet2 and its dependencies come prebuilt from the pinned container
# (scripts/build-native.sh -> native/.work/out/<abi>).
cmake_minimum_required(VERSION 3.22)
project(moneroidjni C CXX)

set(CMAKE_CXX_STANDARD 14)  # same as Monero v0.18 (Boost 1.69 needs pre-C++17 libc++)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(MONERO_OUT "" CACHE PATH "native/.work/out (from scripts/build-native.sh)")
set(M "${MONERO_OUT}/${ANDROID_ABI}")
if(NOT EXISTS "${M}/lib/libwallet.a")
    message(FATAL_ERROR "wallet2 for ${ANDROID_ABI} not found in ${M}: run scripts/build-native.sh first")
endif()

add_library(moneroidjni SHARED
    jni_bridge.cpp isolation_probe.cpp pipe_body.cpp
    jni_gateway_transport.cpp gateway_http_client.cpp
    wallet_session.cpp wallet_accounts.cpp wallet_contacts.cpp wallet_send.cpp
    wallet_secrets.cpp wallet_cold.cpp wallet_multisig.cpp wallet_jni.cpp)

target_include_directories(moneroidjni SYSTEM PRIVATE
    "${M}/include/src" "${M}/include/contrib/epee/include" "${M}/include/external/easylogging++"
    "${M}/include/external/rapidjson/include" "${M}/include/external/supercop/include"
    "${M}/include/external/db_drivers/liblmdb" "${M}/include/external" "${M}/include/depends" "${M}/include/build")

# Static libs, linked as one group so their mutual references resolve in any order.
file(GLOB MONERO_LIBS "${M}/lib/*.a")
target_link_libraries(moneroidjni PRIVATE -Wl,--start-group ${MONERO_LIBS} -Wl,--end-group log)

# Hardening: stack protector, FORTIFY, full RELRO, PIC (shared library),
# no executable stack. 16 KB pages. Reproducibility: no absolute paths.
target_compile_options(moneroidjni PRIVATE
    -fstack-protector-strong -D_FORTIFY_SOURCE=2 -fPIC
    -fvisibility=hidden -Wall -Wextra
    $<$<COMPILE_LANGUAGE:CXX>:-Werror>
    "-ffile-prefix-map=${CMAKE_SOURCE_DIR}=."
    "-ffile-prefix-map=${CMAKE_BINARY_DIR}=build"
    "-ffile-prefix-map=${MONERO_OUT}=monero")
target_link_options(moneroidjni PRIVATE
    -Wl,-z,relro,-z,now -Wl,-z,noexecstack -Wl,-z,max-page-size=16384
    -Wl,--no-undefined -Wl,--exclude-libs,ALL -Wl,--build-id=none)
