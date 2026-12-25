// Host unit tests + randomized fuzz for pipe_body. Run: wallet-service/src/test/cpp/run.sh
#include "pipe_body.h"

#include <dirent.h>
#include <csignal>
#include <fcntl.h>
#include <sys/socket.h>
#include <unistd.h>

#include <cstdio>
#include <cstdlib>
#include <random>
#include <string>
#include <thread>

using namespace moneroid;

static int failures = 0;
#define EXPECT(c) do { if (!(c)) { std::fprintf(stderr, "FAIL %s:%d %s\n", __FILE__, __LINE__, #c); ++failures; } } while (0)

static int openFds() {
    int n = 0;
    if (DIR* d = opendir("/proc/self/fd")) { while (readdir(d)) ++n; closedir(d); }
    return n;
}

// Writer behaviour on the gateway side.
struct Plan { std::string data; bool shutdownWithError = false; int delayMs = 0; };

// Socketpair stands in for the Android pipe: shutdown with RST mimics closeWithError's
// read-side error. A plain pipe() is used where only EOF matters.
static BodyStatus run(const Plan& plan, int64_t contentLength, BodyLimits lim, std::string& out,
                      const volatile bool* abort = nullptr) {
    int fds[2];
    if (plan.shutdownWithError) {
        if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, fds) != 0) std::abort();
    } else if (pipe2(fds, O_CLOEXEC) != 0) {
        std::abort();
    }
    std::thread w([&, wfd = fds[1]] {
        if (plan.delayMs) usleep(plan.delayMs * 1000);
        size_t off = 0;
        while (off < plan.data.size()) {
            ssize_t r = write(wfd, plan.data.data() + off, plan.data.size() - off);
            if (r <= 0) break;  // reader went away (EPIPE ignored below)
            off += static_cast<size_t>(r);
        }
        if (plan.shutdownWithError) shutdown(wfd, SHUT_RDWR);
        close(wfd);
    });
    BodyStatus s = readBody(fds[0], contentLength, lim, out, abort);
    w.join();
    return s;
}

int main() {
    signal(SIGPIPE, SIG_IGN);
    const int fdsBefore = openFds();
    std::string out;
    BodyLimits lim;

    EXPECT(run({"hello"}, 5, lim, out) == BodyStatus::kOk && out == "hello");
    EXPECT(run({""}, 0, lim, out) == BodyStatus::kOk && out.empty());
    EXPECT(run({"hell"}, 5, lim, out) == BodyStatus::kTruncated && out.empty());
    EXPECT(run({"hello!"}, 5, lim, out) == BodyStatus::kOverlong && out.empty());
    EXPECT(run({"x"}, -1, lim, out) == BodyStatus::kInvalidArgument);
    EXPECT(readBody(-1, 1, lim, out) == BodyStatus::kInvalidArgument);

    BodyLimits small; small.maxBytes = 4;
    EXPECT(run({"hello"}, 5, small, out) == BodyStatus::kTooLarge);  // declared > cap
    EXPECT(run({"abcd"}, 4, small, out) == BodyStatus::kOk);         // exactly at cap
    EXPECT(run({std::string(1 << 20, 'z')}, 1 << 20, lim, out) == BodyStatus::kOk && out.size() == (1u << 20));

    // Writer delivers part of the body, then signals an error.
    {
        int fds[2]; socketpair(AF_UNIX, SOCK_STREAM, 0, fds);
        linger l{1, 0}; setsockopt(fds[1], SOL_SOCKET, SO_LINGER, &l, sizeof l);
        EXPECT(write(fds[1], "abc", 3) == 3);
        close(fds[1]);  // EOF after 3 of 10: truncated (closeWithError maps to error or EOF)
        BodyStatus s = readBody(fds[0], 10, lim, out);
        EXPECT(s == BodyStatus::kTruncated || s == BodyStatus::kIoError);
    }

    // Abort while the writer stalls (go-offline mid-stream).
    {
        volatile bool abortFlag = false;
        std::thread t([&] { usleep(100 * 1000); abortFlag = true; });
        EXPECT(run({"late", false, 800}, 4, lim, out, &abortFlag) == BodyStatus::kAborted);
        t.join();
    }

    // Fuzz: random lengths and declared lengths; result must match a simple model.
    std::mt19937_64 rng(0x6d6f6e65);  // fixed seed: reproducible
    BodyLimits fz; fz.maxBytes = 300000;
    for (int i = 0; i < 400; ++i) {
        const size_t actual = rng() % 400000;
        const int64_t declared = static_cast<int64_t>(rng() % 3 == 0 ? actual : rng() % 400000);
        std::string data(actual, static_cast<char>('a' + i % 26));
        BodyStatus s = run({data}, declared, fz, out);
        BodyStatus expect =
            static_cast<uint64_t>(declared) > fz.maxBytes ? BodyStatus::kTooLarge
            : actual < static_cast<size_t>(declared)     ? BodyStatus::kTruncated
            : actual > static_cast<size_t>(declared)     ? BodyStatus::kOverlong
                                                          : BodyStatus::kOk;
        if (s != expect) {
            std::fprintf(stderr, "fuzz %d: actual=%zu declared=%lld got=%s want=%s\n", i, actual,
                         static_cast<long long>(declared), toString(s), toString(expect));
            ++failures;
        }
        if (s == BodyStatus::kOk) EXPECT(out == data); else EXPECT(out.empty());
    }

    EXPECT(openFds() == fdsBefore);  // no fd leaks on any path
    std::printf("%s (%d failures)\n", failures ? "FAILED" : "OK", failures);
    return failures ? 1 : 0;
}
