#include "isolation_probe.h"

#include <dirent.h>
#include <sys/socket.h>
#include <unistd.h>

namespace moneroid {

namespace {
bool canOpenSocket(int family) {
    const int fd = ::socket(family, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return false;  // expected: no inet group in an isolated process
    ::close(fd);
    return true;
}
}  // namespace

int32_t probeIsolation(const char* appFilesDir) {
    int32_t leaks = 0;
    if (canOpenSocket(AF_INET)) leaks |= kInetSocket;
    if (canOpenSocket(AF_INET6)) leaks |= kInet6Socket;
    if (appFilesDir != nullptr) {
        if (DIR* d = ::opendir(appFilesDir)) {
            ::closedir(d);
            leaks |= kAppFilesRead;
        }
    }
    return leaks;
}

}  // namespace moneroid
