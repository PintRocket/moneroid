// The wallet session against the real wallet2, offline: create, save, open, change password.
// Built with the NDK as a static x86_64 executable, which runs on a Linux host
// (scripts/test-native.sh).
#include <unistd.h>

#include <cstdio>
#include <cstdlib>
#include <future>
#include <string>

#include "wallet_session.h"

using namespace moneroid;

namespace {
constexpr int kStagenet = 2;

#define CHECK(cond)                                                      \
    do {                                                                 \
        if (!(cond)) {                                                   \
            std::fprintf(stderr, "FAIL %s:%d %s\n", __FILE__, __LINE__, #cond); \
            std::_Exit(1);                                                \
        }                                                                \
    } while (0)

struct Files {
    std::string keys, cache;
};

std::future<std::string> readEnd(int fd) {
    return std::async(std::launch::async, [fd] {
        std::string s;
        CHECK(readAll(fd, kMaxKeysBytes + kMaxCacheBytes, s) == kOk);
        return s;
    });
}

WalletStatus save(Files& out) {
    int p[2];
    CHECK(pipe(p) == 0);
    auto end = readEnd(p[0]);
    const WalletStatus st = saveWallet(p[1]);
    const std::string all = end.get();
    size_t keysLength = 0;
    CHECK(all.size() > 4);
    for (int i = 0; i < 4; ++i) keysLength = keysLength << 8 | static_cast<unsigned char>(all[i]);
    CHECK(keysLength > 0 && 4 + keysLength < all.size());
    out.keys = all.substr(4, keysLength);
    out.cache = all.substr(4 + keysLength);
    return st;
}

WalletStatus open(const Files& f, const char* password) {
    int k[2], c[2];
    CHECK(pipe(k) == 0 && pipe(c) == 0);
    auto keys = std::async(std::launch::async, [&] { return writeAll(k[1], f.keys); });
    auto cache = std::async(std::launch::async, [&] { return writeAll(c[1], f.cache); });
    const WalletStatus st = openWallet(kStagenet, epee::wipeable_string(password), k[0], c[0]);
    keys.get();
    cache.get();
    return st;
}

void changedPasswordOpensTheSavedWallet() {
    const epee::wipeable_string oldPw("old password"), newPw("new password");
    CHECK(createWallet(kStagenet, oldPw, "English") == kOk);
    CHECK(addAccount("savings") == kOk);
    Files before, after;
    CHECK(save(before) == kOk);

    CHECK(changePassword(newPw, oldPw) == kWrongPassword);
    CHECK(changePassword(oldPw, newPw) == kOk);
    CHECK(save(after) == kOk);

    // The open wallet asks for the new password at once.
    Secret s;
    CHECK(keys(oldPw, s) == kWrongPassword);
    CHECK(keys(newPw, s) == kOk);
    closeWallet();

    CHECK(open(after, "old password") == kWrongPassword);
    CHECK(open(after, "new password") == kOk);
    std::vector<AccountInfo> list;
    CHECK(accounts(list) == kOk && list.size() == 2 && list[1].label == "savings");  // from the cache
    closeWallet();

    CHECK(open(before, "old password") == kOk);
    closeWallet();
}

void damagedFilesAreRefused() {
    CHECK(createWallet(kStagenet, epee::wipeable_string("pw"), "English") == kOk);
    Files f;
    CHECK(save(f) == kOk);
    closeWallet();
    for (size_t cut : {size_t(0), size_t(1), f.keys.size() / 2, f.keys.size() - 1}) {
        Files d = f;
        d.keys.resize(cut);
        CHECK(open(d, "pw") != kOk);
        CHECK(!isOpen());
    }
    for (size_t cut : {size_t(1), f.cache.size() / 2}) {
        Files d = f;
        d.cache.resize(cut);
        CHECK(open(d, "pw") != kOk);
        CHECK(!isOpen());
    }
    CHECK(open(f, "pw") == kOk);
    closeWallet();
}
}  // namespace

int main() {
    changedPasswordOpensTheSavedWallet();
    damagedFilesAreRefused();
    std::puts("wallet_session_test: ok");
}
