// The isolated process's one open wallet: lifecycle, storage, sync. See wallet_session.h;
// the other parts are in wallet_accounts.cpp, wallet_contacts.cpp, wallet_send.cpp,
// wallet_secrets.cpp, wallet_cold.cpp and wallet_multisig.cpp.
#include "wallet_session_internal.h"

#include <errno.h>
#include <unistd.h>

#include <cstring>

#include "gateway_http_client.h"
#include "mnemonics/electrum-words.h"
// After wallet2.h, as in wallet2.cpp: needs the serialize() overloads declared first.
#include "serialization/binary_utils.h"
#include "serialization/string.h"

namespace moneroid {
namespace detail {

std::mutex g_mutex;
Session g_session;
std::mutex g_refreshMutex;
std::atomic<bool> g_abort{false};
std::atomic<bool> g_trusted{false};

}  // namespace detail
using namespace detail;

namespace {

// wallet2's route to the node: the app's gateway, reached over JNI once the app attaches
// its transport. Until then every request fails at once, without any I/O (the isolated
// process can't reach the network anyway).
std::mutex g_transportMutex;
std::shared_ptr<GatewayTransport> g_transport;
class ForwardingTransport final : public GatewayTransport {
public:
    GatewayReply call(const std::string& method, const std::string& path, const std::string& contentType,
                      const std::string& body, std::chrono::milliseconds timeout) override {
        auto t = current();
        if (!t || g_abort.load()) {
            GatewayReply r;
            r.status = -5;  // RpcCodes.NO_NODE
            return r;
        }
        return t->call(method, path, contentType, body, timeout);
    }
    bool online() override {
        auto t = current();
        return t && !g_abort.load() && t->online();
    }

private:
    static std::shared_ptr<GatewayTransport> current() {
        std::lock_guard<std::mutex> lock(g_transportMutex);
        return g_transport;
    }
};

// wallet2 wants a daemon address; GatewayHttpClient ignores it (the app picks the node).
// Not a local address, so nothing treats it as the user's own trusted node.
constexpr const char* kGatewayAddress = "http://gateway.invalid:38081";

// Height to scan from for a new wallet, computed offline: wallet2's clock-based estimate
// minus a month of margin (what generate() does when it can't ask a daemon).
uint64_t offlineStartHeight(tools::wallet2& w) {
    const uint64_t month = 60 * 60 * 24 * 30 / DIFFICULTY_TARGET_V2;
    const uint64_t h = w.get_approximate_blockchain_height();
    return h > month ? h - month : 1;
}

// Points wallet2 at the gateway. Untrusted daemon, as Monero GUI does for remote nodes:
// wallet2 then checks what the node says instead of relying on it.
void attachDaemon(tools::wallet2& w) {
    if (!w.init(kGatewayAddress, boost::none, "", 0, false /* trusted_daemon */,
                epee::net_utils::ssl_support_t::e_ssl_support_disabled))
        throw std::runtime_error("init");
}

// The wallet that is inside refresh() right now, so stopRefresh() can reach it without
// g_mutex (which refresh holds). Guarded by g_refreshMutex.
tools::wallet2* g_refreshing = nullptr;

}  // namespace

namespace detail {

bool validNettype(int n) {
    // Mainnet in releases, stagenet in dev builds (WalletNetwork.kt picks).
    return n == cryptonote::MAINNET || n == cryptonote::STAGENET;
}

std::unique_ptr<tools::wallet2> makeWallet(int nettype) {
    std::unique_ptr<tools::wallet2> w(new tools::wallet2(
        static_cast<cryptonote::network_type>(nettype), 1 /* kdf_rounds, as Monero GUI/CLI */,
        true /* unattended: never prompt */,
        std::unique_ptr<epee::net_utils::http::http_client_factory>(
            new GatewayHttpClientFactory(std::make_shared<ForwardingTransport>()))));
    return w;
}

void adopt(std::unique_ptr<tools::wallet2> w, const epee::wipeable_string& password) {
    g_trusted = false;
    g_session.pending.clear();
    g_session.unsignedSet.reset();
    g_session.multisigSet.reset();
    g_session.pendingNeedsCosign = false;
    attachDaemon(*w);
    g_session.wallet = std::move(w);
    g_session.password = password;
}

bool hexTxid(const std::string& s, crypto::hash& out) {
    return s.size() == 64 && epee::string_tools::hex_to_pod(s, out);
}

bool checkPasswordLocked(const epee::wipeable_string& password) {
    // Throws invalid_password for a wrong one; works without a keys file.
    g_session.wallet->get_keys_file_data(password, false);
    return true;
}

}  // namespace detail

WalletStatus readAll(int fd, uint64_t maxBytes, std::string& out) {
    out.clear();
    if (fd < 0) return kInvalidInput;
    WalletStatus st = kOk;
    char buf[64 * 1024];
    for (;;) {
        const ssize_t n = ::read(fd, buf, sizeof buf);
        if (n == 0) break;
        if (n < 0) {
            if (errno == EINTR) continue;
            st = kIoError;
            break;
        }
        if (out.size() + static_cast<uint64_t>(n) > maxBytes) {
            st = kTooLarge;
            break;
        }
        out.append(buf, static_cast<size_t>(n));
    }
    ::close(fd);
    if (st != kOk) {
        memwipe(&out[0], out.size());
        out.clear();
    }
    memwipe(buf, sizeof buf);
    return st;
}

WalletStatus writeAll(int fd, std::initializer_list<const std::string*> parts) {
    if (fd < 0) return kInvalidInput;
    WalletStatus st = kOk;
    for (const std::string* data : parts) {
        size_t off = 0;
        while (st == kOk && off < data->size()) {
            const ssize_t n = ::write(fd, data->data() + off, data->size() - off);
            if (n >= 0) off += static_cast<size_t>(n);
            else if (errno != EINTR) st = kIoError;
        }
    }
    ::close(fd);
    return st;
}

WalletStatus writeAll(int fd, const std::string& data) { return writeAll(fd, {&data}); }

WalletStatus createWallet(int nettype, const epee::wipeable_string& password, const std::string& language) {
    if (!validNettype(nettype) || !crypto::ElectrumWords::is_valid_language(language)) return kInvalidInput;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_session.wallet) return kAlreadyOpen;
    try {
        auto w = makeWallet(nettype);
        w->set_seed_language(language);
        w->set_refresh_from_block_height(offlineStartHeight(*w));
        w->generate("", password);  // empty path: nothing is written anywhere
        adopt(std::move(w), password);
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus restoreWallet(int nettype, const epee::wipeable_string& password,
                           const epee::wipeable_string& seedWords, const epee::wipeable_string& passphrase,
                           uint64_t restoreHeight) {
    if (!validNettype(nettype)) return kInvalidInput;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_session.wallet) return kAlreadyOpen;
    try {
        crypto::secret_key key;
        std::string language;
        // Checks the words and, for 25 words, the checksum word.
        if (!crypto::ElectrumWords::words_to_bytes(seedWords, key, language)) return kInvalidSeed;
        // As WalletImpl::recover (wallet/api/wallet.cpp): the words are the seed encrypted
        // with the passphrase.
        if (!passphrase.empty()) key = cryptonote::decrypt_key(key, passphrase);
        auto w = makeWallet(nettype);
        w->set_seed_language(language);
        w->set_refresh_from_block_height(restoreHeight);
        w->generate("", password, key, true /* recover */, false);
        memwipe(&key, sizeof key);
        adopt(std::move(w), password);
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus openWallet(int nettype, const epee::wipeable_string& password, int keysFd, int cacheFd) {
    std::string keys, cache;
    WalletStatus st = readAll(keysFd, kMaxKeysBytes, keys);
    if (cacheFd >= 0) {
        const WalletStatus c = readAll(cacheFd, kMaxCacheBytes, cache);
        if (st == kOk) st = c;
    }
    if (st != kOk) return st;
    if (!validNettype(nettype) || keys.empty()) return kInvalidInput;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_session.wallet) return kAlreadyOpen;
    try {
        auto w = makeWallet(nettype);
        w->load("", password, keys, cache);  // empty path: buffer mode, no file access
        adopt(std::move(w), password);
        st = kOk;
    } catch (const tools::error::invalid_password&) {
        st = kWrongPassword;
    } catch (const tools::error::file_read_error&) {
        // load_keys_buf() returns false for both a wrong password and a damaged buffer.
        st = kWrongPassword;
    } catch (...) {
        st = kCorrupt;
    }
    memwipe(&keys[0], keys.size());
    return st;
}

WalletStatus saveWallet(int fd) {
    std::string keysBuf, cacheBuf;
    WalletStatus st = kOk;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_session.wallet) {
            st = kNoWallet;
        } else {
            try {
                auto k = g_session.wallet->get_keys_file_data(g_session.password, false);
                auto c = g_session.wallet->get_cache_file_data();
                // Same serialization as wallet2::store_keys_file_data() and store_to(), so
                // the result is a standard wallet2 .keys file and cache file.
                if (!k || !c || !::serialization::dump_binary(*k, keysBuf) ||
                    !::serialization::dump_binary(*c, cacheBuf)) {
                    st = kInternal;
                }
            } catch (...) {
                st = kInternal;
            }
        }
    }
    if (st != kOk) {
        if (fd >= 0) ::close(fd);
        return st;
    }
    const uint32_t n = static_cast<uint32_t>(keysBuf.size());
    const std::string length{static_cast<char>(n >> 24), static_cast<char>(n >> 16),
                             static_cast<char>(n >> 8), static_cast<char>(n)};
    st = writeAll(fd, {&length, &keysBuf, &cacheBuf});
    memwipe(&keysBuf[0], keysBuf.size());
    return st;
}

WalletStatus seed(const epee::wipeable_string& password, const epee::wipeable_string& passphrase,
                  epee::wipeable_string& out) {
    out.wipe();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        // Throws invalid_password for a wrong password; works without a keys file.
        g_session.wallet->get_keys_file_data(password, false);
        if (!g_session.wallet->get_seed(out, passphrase)) return kInternal;
        return kOk;
    } catch (const tools::error::invalid_password&) {
        return kWrongPassword;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus changePassword(const epee::wipeable_string& oldPassword, const epee::wipeable_string& newPassword) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    std::string ignored;
    return guarded(ignored, [&] {
        checkPasswordLocked(oldPassword);
        // Re-keys the cache and every later password check. Empty path: nothing is written;
        // saveWallet writes both files with the new password.
        g_session.wallet->change_password("", oldPassword, newPassword);
        g_session.password = newPassword;
        return kOk;
    });
}

WalletStatus details(Details& out) {
    out = Details();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        out.watchOnly = w.watch_only();
        out.deterministic = w.is_deterministic();
        out.restoreHeight = w.get_refresh_from_block_height();
        out.address = w.get_address_as_str();
        out.missingKeyImages = w.watch_only() && w.has_unknown_key_images();
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus rescan(bool setHeight, uint64_t height) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        if (setHeight) w.set_refresh_from_block_height(height);
        w.rescan_blockchain(false /* hard */, false /* refresh: the app's sync does it */);
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

void setTransport(std::shared_ptr<GatewayTransport> transport) {
    std::lock_guard<std::mutex> lock(g_transportMutex);
    g_transport = std::move(transport);
}

WalletStatus refresh(uint64_t maxBlocks, SyncInfo& out) {
    out = SyncInfo{};
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    {
        std::lock_guard<std::mutex> r(g_refreshMutex);
        g_abort = false;
        g_refreshing = &w;
    }
    WalletStatus st = kOk;
    try {
        uint64_t fetched = 0;
        bool received = false;
        // Trusted only if the user marked the tapped node so. check_pool: incoming pool
        // transactions show up too.
        const bool trusted = g_trusted.load();
        w.set_trusted_daemon(trusted);
        w.refresh(trusted, 0, fetched, received, true, true, maxBlocks);
        out.blocksFetched = fetched;
        std::string err;
        out.daemonHeight = w.get_daemon_blockchain_height(err);
        if (!err.empty() || out.daemonHeight == 0) st = kNetwork;
    } catch (const tools::error::wallet_internal_error&) {
        st = kInternal;
    } catch (const std::bad_alloc&) {
        st = kInternal;
    } catch (...) {
        // no_connection_to_daemon, daemon_busy, wrong replies, Go offline: all "the node".
        st = kNetwork;
    }
    {
        std::lock_guard<std::mutex> r(g_refreshMutex);
        g_refreshing = nullptr;
    }
    out.walletHeight = w.get_blockchain_current_height();
    return st;
}

void stopRefresh() {
    std::lock_guard<std::mutex> r(g_refreshMutex);
    g_abort = true;
    if (g_refreshing) g_refreshing->stop();
}

void setTrustedDaemon(bool trusted) {
    g_trusted = trusted;
}

WalletStatus restoreViewOnly(int nettype, const epee::wipeable_string& password, const std::string& address,
                             const epee::wipeable_string& viewKey, uint64_t restoreHeight) {
    if (!validNettype(nettype)) return kInvalidInput;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_session.wallet) return kAlreadyOpen;
    try {
        cryptonote::address_parse_info info;
        if (!cryptonote::get_account_address_from_str(info, static_cast<cryptonote::network_type>(nettype), address))
            return kInvalidInput;
        // The main address: a subaddress or integrated address has no wallet of its own.
        if (info.is_subaddress || info.has_payment_id) return kInvalidInput;
        auto bytes = viewKey.parse_hexstr();
        if (!bytes || bytes->size() != sizeof(crypto::secret_key)) return kInvalidInput;
        crypto::secret_key vk;
        memcpy(&unwrap(unwrap(vk)), bytes->data(), sizeof(crypto::secret_key));
        crypto::public_key pk;
        if (!crypto::secret_key_to_public_key(vk, pk) || pk != info.address.m_view_public_key) {
            memwipe(&vk, sizeof vk);
            return kKeyMismatch;
        }
        auto w = makeWallet(nettype);
        w->set_refresh_from_block_height(restoreHeight);
        w->generate("", password, info.address, vk);
        memwipe(&vk, sizeof vk);
        adopt(std::move(w), password);
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

namespace {
// 64 hex digits → secret key, and whether it belongs to [pub]. Wipes on failure.
WalletStatus parseSecretKey(const epee::wipeable_string& hex, const crypto::public_key& pub, crypto::secret_key& out) {
    auto bytes = hex.parse_hexstr();
    if (!bytes || bytes->size() != sizeof(crypto::secret_key)) return kInvalidInput;
    memcpy(&unwrap(unwrap(out)), bytes->data(), sizeof(crypto::secret_key));
    crypto::public_key pk;
    if (!crypto::secret_key_to_public_key(out, pk) || pk != pub) {
        memwipe(&out, sizeof out);
        return kKeyMismatch;
    }
    return kOk;
}
} // namespace

// Full wallet from the main address and both secret keys, as Monero GUI's "Restore from keys"
// (wallet2::generate with spend and view key; upstream doesn't check that the keys match the
// address there, so this does, like WalletImpl::recoverFromKeysWithPassword).
WalletStatus restoreFromKeys(int nettype, const epee::wipeable_string& password, const std::string& address,
                             const epee::wipeable_string& viewKey, const epee::wipeable_string& spendKey,
                             uint64_t restoreHeight) {
    if (!validNettype(nettype)) return kInvalidInput;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_session.wallet) return kAlreadyOpen;
    crypto::secret_key vk, sk;
    try {
        cryptonote::address_parse_info info;
        if (!cryptonote::get_account_address_from_str(info, static_cast<cryptonote::network_type>(nettype), address))
            return kInvalidInput;
        if (info.is_subaddress || info.has_payment_id) return kInvalidInput;
        WalletStatus st = parseSecretKey(viewKey, info.address.m_view_public_key, vk);
        if (st != kOk) return st;
        st = parseSecretKey(spendKey, info.address.m_spend_public_key, sk);
        if (st != kOk) {
            memwipe(&vk, sizeof vk);
            return st;
        }
        auto w = makeWallet(nettype);
        w->set_refresh_from_block_height(restoreHeight);
        w->generate("", password, info.address, sk, vk);
        memwipe(&vk, sizeof vk);
        memwipe(&sk, sizeof sk);
        adopt(std::move(w), password);
        return kOk;
    } catch (...) {
        memwipe(&vk, sizeof vk);
        memwipe(&sk, sizeof sk);
        return kInternal;
    }
}

void closeWallet() {
    stopRefresh();
    g_trusted = false;
    std::lock_guard<std::mutex> lock(g_mutex);
    try {
        if (g_session.wallet) g_session.wallet->deinit();
    } catch (...) {
    }
    g_session.pending.clear();
    g_session.unsignedSet.reset();
    g_session.multisigSet.reset();
    g_session.pendingNeedsCosign = false;
    g_session.wallet.reset();
    g_session.password.wipe();
}

bool isOpen() {
    std::lock_guard<std::mutex> lock(g_mutex);
    return static_cast<bool>(g_session.wallet);
}

}  // namespace moneroid
