#pragma once
#include <cstdint>

namespace moneroid {

// Bits set when an operation that must fail in the isolated process actually succeeded.
enum ProbeLeak : int32_t {
    kInetSocket = 1 << 0,   // socket(AF_INET, SOCK_STREAM) succeeded
    kInet6Socket = 1 << 1,  // socket(AF_INET6, SOCK_STREAM) succeeded
    kAppFilesRead = 1 << 2, // opendir() of the app's files directory succeeded
};

// Returns 0 when the sandbox holds. Never throws. appFilesDir may be null.
int32_t probeIsolation(const char* appFilesDir);

}  // namespace moneroid
