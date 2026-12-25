// Shared by the wallet_*.cpp files that implement wallet_session.h: the one open wallet,
// its lock, and helpers more than one of them uses. Not part of the JNI-facing API.
#pragma once

#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "cryptonote_basic/cryptonote_format_utils.h"
#include "cryptonote_config.h"
#include "memwipe.h"
#include "wallet/wallet2.h"
#include "wallet/wallet_errors.h"
#include "wallet_session.h"

namespace moneroid {
namespace detail {

struct Session {
    std::unique_ptr<tools::wallet2> wallet;
    // wallet2 needs the password again to write the keys file (get_keys_file_data).
    // Kept only while the wallet is open; wipeable_string clears it on destruction.
    epee::wipeable_string password;
    // The proposal createTx built and commitTx sends (holds the tx secret keys, which
    // wallet2 keeps in self-wiping types).
    std::vector<tools::wallet2::pending_tx> pending;
    // The unsigned tx set loadUnsignedTx parsed and signUnsignedTx signs (offline wallet).
    std::unique_ptr<tools::wallet2::unsigned_tx_set> unsignedSet;
    // Multisig: createTx's proposal is only partly signed; it goes to a file, never to commitTx.
    bool pendingNeedsCosign = false;
    // The multisig transaction set loadMultisigTx parsed (signMultisigTx / multisigTxToProposal).
    std::unique_ptr<tools::wallet2::multisig_tx_set> multisigSet;
};

// Every function in wallet_session.h takes g_mutex (refresh holds it while scanning).
extern std::mutex g_mutex;
extern Session g_session;
// Guards the wallet inside refresh() (wallet_session.cpp), and g_abort's reset.
extern std::mutex g_refreshMutex;
// Set by stopRefresh(): fails every request until the next refresh() starts. Covers the
// moment before wallet2::refresh() resets its own stop flag (m_run) on entry.
extern std::atomic<bool> g_abort;
// The tapped node's "trusted" setting (setTrustedDaemon), applied at each refresh().
extern std::atomic<bool> g_trusted;

// Wallet lifecycle (wallet_session.cpp).
bool validNettype(int n);
std::unique_ptr<tools::wallet2> makeWallet(int nettype);
// Makes [w] the open wallet, pointed at the gateway (untrusted daemon).
void adopt(std::unique_ptr<tools::wallet2> w, const epee::wipeable_string& password);
bool hexTxid(const std::string& s, crypto::hash& out);
// Throws tools::error::invalid_password for a wrong one. Call with g_mutex held.
bool checkPasswordLocked(const epee::wipeable_string& password);

// Runs a wallet2 call that may reach the node; maps its exceptions.
template <typename F>
WalletStatus guarded(std::string& error, F&& f, WalletStatus failed = kProofFailed) {
    try {
        return f();
    } catch (const tools::error::invalid_password&) {
        return kWrongPassword;
    } catch (const tools::error::no_connection_to_daemon&) {
        return kNetwork;
    } catch (const tools::error::daemon_busy&) {
        return kNetwork;
    } catch (const tools::error::wallet_rpc_error&) {
        return kNetwork;
    } catch (const std::exception& e) {
        error = e.what();
        if (error.size() > 512) error.resize(512);
        return failed;
    } catch (...) {
        return kInternal;
    }
}

// Offline signing and multisig files (wallet_cold.cpp).
template <typename F>
WalletStatus cold(std::string& error, F&& f) {
    return guarded(error, std::forward<F>(f), kFileRejected);
}
// The summary simplewallet's accept_loaded_tx prints before signing, and the same refusals
// (simplewallet.cpp), plus Moneroid's check that change comes back to this wallet.
void summarize(tools::wallet2& w, const std::vector<const tools::wallet2::tx_construction_data*>& txes,
               UnsignedSummary& out);
// The review list for transactions about to be relayed (as createTx).
void proposalFrom(tools::wallet2& w, const std::vector<tools::wallet2::pending_tx>& ptx, Proposal& out);
// kTooLarge past kMaxColdFileBytes (closing fd), else writeAll.
WalletStatus writeCapped(int fd, const std::string& data);

}  // namespace detail
}  // namespace moneroid
