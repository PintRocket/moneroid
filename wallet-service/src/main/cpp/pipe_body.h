#pragma once
// Reads one HTTP response body from the read end of a pipe that the app's :network
// gateway writes (reliable pipe, Content-Length check, 64 MiB default cap).
// Plain POSIX + std; no Monero/JNI dependencies so it is unit-testable on the host.
#include <cstddef>
#include <cstdint>
#include <string>

namespace moneroid {

enum class BodyStatus {
    kOk,
    kInvalidArgument,  // bad fd, negative/oversized declared length
    kTooLarge,         // declared or actual length exceeds the cap
    kTruncated,        // EOF before Content-Length bytes
    kOverlong,         // more bytes than Content-Length
    kIoError,          // read() failed (includes the writer's closeWithError)
    kAborted,          // abort flag set (wallet shutdown / go offline)
};

struct BodyLimits {
    uint64_t maxBytes = 64ull * 1024 * 1024;
};

// Reads exactly `contentLength` bytes from `fd` into `out` and then requires EOF.
// Takes ownership of `fd` and always closes it. `out` is cleared on any failure.
// `abortFlag` (may be null) is polled between reads; a set flag returns kAborted.
BodyStatus readBody(int fd, int64_t contentLength, const BodyLimits& limits,
                    std::string& out, const volatile bool* abortFlag = nullptr);

const char* toString(BodyStatus s);

}  // namespace moneroid
