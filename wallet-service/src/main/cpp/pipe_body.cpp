#include "pipe_body.h"

#include <cerrno>
#include <poll.h>
#include <unistd.h>

namespace moneroid {

namespace {
constexpr size_t kChunk = 64 * 1024;
constexpr int kPollMs = 250;  // abort-flag latency

struct FdCloser {
    int fd;
    ~FdCloser() { if (fd >= 0) ::close(fd); }
};

// Waits for data or EOF; returns false on abort or poll failure.
bool waitReadable(int fd, const volatile bool* abortFlag, BodyStatus& err) {
    for (;;) {
        if (abortFlag != nullptr && *abortFlag) { err = BodyStatus::kAborted; return false; }
        pollfd p{fd, POLLIN, 0};
        const int r = ::poll(&p, 1, kPollMs);
        if (r > 0) return true;  // readable, hung up, or error: read() will tell
        if (r < 0 && errno != EINTR) { err = BodyStatus::kIoError; return false; }
    }
}
}  // namespace

BodyStatus readBody(int fd, int64_t contentLength, const BodyLimits& limits,
                    std::string& out, const volatile bool* abortFlag) {
    FdCloser closer{fd};
    out.clear();
    if (fd < 0 || contentLength < 0) return BodyStatus::kInvalidArgument;
    if (static_cast<uint64_t>(contentLength) > limits.maxBytes) return BodyStatus::kTooLarge;

    const size_t want = static_cast<size_t>(contentLength);
    out.resize(want);
    size_t got = 0;
    BodyStatus err = BodyStatus::kOk;
    auto fail = [&](BodyStatus s) { std::string().swap(out); return s; };

    while (got < want) {
        if (!waitReadable(fd, abortFlag, err)) return fail(err);
        const size_t n = want - got < kChunk ? want - got : kChunk;
        const ssize_t r = ::read(fd, &out[got], n);
        if (r < 0) {
            if (errno == EINTR || errno == EAGAIN) continue;
            return fail(BodyStatus::kIoError);
        }
        if (r == 0) return fail(BodyStatus::kTruncated);
        got += static_cast<size_t>(r);
    }
    // The body must end exactly at Content-Length.
    char extra;
    for (;;) {
        if (!waitReadable(fd, abortFlag, err)) return fail(err);
        const ssize_t r = ::read(fd, &extra, 1);
        if (r == 0) return BodyStatus::kOk;
        if (r > 0) return fail(BodyStatus::kOverlong);
        if (errno == EINTR || errno == EAGAIN) continue;
        return fail(BodyStatus::kIoError);
    }
}

const char* toString(BodyStatus s) {
    switch (s) {
        case BodyStatus::kOk: return "ok";
        case BodyStatus::kInvalidArgument: return "invalid-argument";
        case BodyStatus::kTooLarge: return "too-large";
        case BodyStatus::kTruncated: return "truncated";
        case BodyStatus::kOverlong: return "overlong";
        case BodyStatus::kIoError: return "io-error";
        case BodyStatus::kAborted: return "aborted";
    }
    return "?";
}

}  // namespace moneroid
