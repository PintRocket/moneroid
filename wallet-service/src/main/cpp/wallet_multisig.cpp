// Multisig (wallet_session.h).
#include "wallet_session_internal.h"

#include <unistd.h>

#include <cstring>

#include "multisig/multisig_account.h"

namespace moneroid {
using namespace detail;

// The checks follow simplewallet.cpp's *_multisig_main commands.

namespace {
constexpr const char kKexAttribute[] = "moneroid.multisig_kex_message";
// The message of the round just finished: members who are slower still need it.
// wallet2.cpp's MULTISIG_EXPORT_FILE_MAGIC (not in a header).
constexpr const char kMultisigExportMagic[] = "Monero multisig export\001";
constexpr const char kKexPreviousAttribute[] = "moneroid.multisig_kex_previous";

WalletStatus multisigGate(tools::wallet2& w, bool needReady, bool* readyOut = nullptr) {
    if (!w.is_multisig_enabled()) return kMultisigDisabled;
    bool ready = false;
    if (!w.multisig(&ready)) return kWrongWalletType;
    if (readyOut) *readyOut = ready;
    if (needReady && !ready) return kWrongWalletType;
    return kOk;
}

bool kexMessagesValid(const std::vector<std::string>& messages) {
    if (messages.empty() || messages.size() >= config::MULTISIG_MAX_SIGNERS) return false;
    for (const auto& m : messages)
        if (m.empty()) return false;
    return true;
}

// The message a round returned, kept so the setup screen can show it again after a restart.
// [previous] is the message this member shared for the round just finished.
void keepKexMessage(tools::wallet2& w, const std::string& previous, const std::string& next, Secret& out) {
    bool ready = false;
    w.multisig(&ready);
    w.set_attribute(kKexPreviousAttribute, previous);
    w.set_attribute(kKexAttribute, ready ? std::string() : next);
    if (!ready) out.text = epee::wipeable_string(next.data(), next.size());
}
}  // namespace

WalletStatus multisigInfo(MultisigInfo& out) {
    out = MultisigInfo();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        out.enabled = w.is_multisig_enabled();
        out.multisig = w.multisig(&out.ready, &out.threshold, &out.total);
        out.canSetup = !out.multisig && !w.watch_only() && w.get_num_transfer_details() == 0;
        out.partialKeyImages = out.ready && w.has_multisig_partial_key_images();
        std::string previous;
        out.setupMessageKept = out.ready && w.get_attribute(kKexPreviousAttribute, previous) && !previous.empty();
        if (!previous.empty()) memwipe(&previous[0], previous.size());
        if (out.multisig) {
            out.roundsRequired = multisig::multisig_setup_rounds_required(out.total, out.threshold);
            auto state = w.get_multisig_wallet_state();  // the MMS's view of it
            out.roundsPassed = state.multisig_rounds_passed;
            memwipe(&state.view_secret_key, sizeof state.view_secret_key);
        }
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus clearMultisigKexMessage() {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    bool ready = false;
    if (!w.multisig(&ready) || !ready) return kWrongWalletType;  // still needed during setup
    w.set_attribute(kKexPreviousAttribute, std::string());
    return kOk;
}

WalletStatus setMultisigEnabled(const epee::wipeable_string& password, bool enabled) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    std::string error;
    return guarded(error, [&] {
        checkPasswordLocked(password);
        g_session.wallet->enable_multisig(enabled);  // stored in the keys file, as the CLI's setting
        return kOk;
    }, kInternal);
}

WalletStatus multisigKexMessage(const epee::wipeable_string& password, Secret& out) {
    out = Secret();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    if (!w.is_multisig_enabled()) return kMultisigDisabled;
    return guarded(out.error, [&] {
        checkPasswordLocked(password);
        // Reply: this round's message, '\n', the previous round's (either may be empty;
        // kex messages are base58 and hold no newline).
        bool ready = false;
        std::string msg, previous;
        if (!w.multisig(&ready)) {
            if (w.watch_only() || w.get_num_transfer_details() != 0) return kWrongWalletType;
            msg = w.get_multisig_first_kex_msg();
        } else {
            if (ready || !w.get_attribute(kKexAttribute, msg)) msg.clear();
            if (!w.get_attribute(kKexPreviousAttribute, previous)) previous.clear();
            if (msg.empty() && previous.empty()) return kNotFound;
        }
        epee::wipeable_string text(msg.data(), msg.size());
        text.push_back('\n');
        text.append(previous.data(), previous.size());
        out.text = std::move(text);
        if (!msg.empty()) memwipe(&msg[0], msg.size());
        if (!previous.empty()) memwipe(&previous[0], previous.size());
        return kOk;
    }, kFileRejected);
}

WalletStatus makeMultisig(const epee::wipeable_string& password, uint32_t threshold,
                          const std::vector<std::string>& messages, Secret& out) {
    out = Secret();
    if (!kexMessagesValid(messages)) return kInvalidInput;
    const uint32_t total = static_cast<uint32_t>(messages.size()) + 1;
    if (threshold < 2 || threshold > total) return kInvalidInput;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    if (!w.is_multisig_enabled()) return kMultisigDisabled;
    if (w.multisig() || w.watch_only() || w.get_num_transfer_details() != 0) return kWrongWalletType;
    return guarded(out.error, [&] {
        checkPasswordLocked(password);
        g_session.pending.clear();
        const std::string previous = w.get_multisig_first_kex_msg();
        const std::string next = w.make_multisig(g_session.password, messages, threshold);
        keepKexMessage(w, previous, next, out);
        return kOk;
    }, kFileRejected);
}

WalletStatus exchangeMultisigKeys(const epee::wipeable_string& password, const std::vector<std::string>& messages,
                                  Secret& out) {
    out = Secret();
    if (!kexMessagesValid(messages)) return kInvalidInput;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    bool ready = false;
    const WalletStatus gate = multisigGate(w, false, &ready);
    if (gate != kOk) return gate;
    if (ready) return kWrongWalletType;
    return guarded(out.error, [&] {
        checkPasswordLocked(password);
        std::string previous;
        if (!w.get_attribute(kKexAttribute, previous)) previous.clear();
        const std::string next = w.exchange_multisig_keys(g_session.password, messages, false);
        keepKexMessage(w, previous, next, out);
        return kOk;
    }, kFileRejected);
}

WalletStatus exportMultisigInfo(int fd, ColdResult& out) {
    out = ColdResult();
    std::string data;
    WalletStatus st;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_session.wallet) st = kNoWallet;
        else if ((st = multisigGate(*g_session.wallet, true)) == kOk) st = cold(out.error, [&] {
            // Also generates and remembers new nonces: the app saves the wallet afterwards.
            data = g_session.wallet->export_multisig();
            out.a = g_session.wallet->get_num_transfer_details();
            return kOk;
        });
    }
    if (st != kOk) {
        if (fd >= 0) ::close(fd);
        return st;
    }
    return writeCapped(fd, data);
}

WalletStatus importMultisigInfo(const std::vector<std::string>& files, ColdResult& out) {
    out = ColdResult();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    const WalletStatus gate = multisigGate(w, true);
    if (gate != kOk) return gate;
    if (files.empty() || files.size() >= config::MULTISIG_MAX_SIGNERS) return kInvalidInput;
    return cold(out.error, [&] {
        std::vector<cryptonote::blobdata> info(files.begin(), files.end());
        out.a = w.import_multisig(info, false /* the app's sync rescans: no request here */);
        // Sync info from every other member means all finished setup: the kept setup
        // message is no longer needed.
        // Same header parsing as wallet2::import_multisig, which ignores self and duplicates.
        uint32_t total = 0;
        w.multisig(nullptr, nullptr, &total);
        std::unordered_set<crypto::public_key> others;
        const size_t magiclen = sizeof kMultisigExportMagic - 1;
        const crypto::public_key self = w.get_multisig_signer_public_key();
        for (const auto& f : files) {
            std::string plain = w.decrypt_with_view_secret_key(f.substr(magiclen));
            if (plain.size() >= 3 * sizeof(crypto::public_key)) {
                crypto::public_key signer;
                memcpy(&signer, &plain[2 * sizeof(crypto::public_key)], sizeof signer);
                if (signer != self) others.insert(signer);
            }
            memwipe(&plain[0], plain.size());
        }
        if (total > 0 && others.size() + 1 >= total) w.set_attribute(kKexPreviousAttribute, std::string());
        return kOk;
    });
}

WalletStatus loadMultisigTx(const std::string& data, MultisigTxSummary& out) {
    out = MultisigTxSummary();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    const WalletStatus gate = multisigGate(w, true);
    if (gate != kOk) return gate;
    g_session.multisigSet.reset();
    return cold(out.summary.error, [&] {
        std::unique_ptr<tools::wallet2::multisig_tx_set> set(new tools::wallet2::multisig_tx_set());
        if (!w.load_multisig_tx(data, *set, nullptr)) throw std::runtime_error("Not a multisig transaction for this wallet");
        std::vector<const tools::wallet2::tx_construction_data*> txes;
        for (const auto& p : set->m_ptx) txes.push_back(&p.construction_data);
        summarize(w, txes, out.summary);
        uint32_t threshold = 0;
        w.multisig(nullptr, &threshold);
        out.threshold = threshold;
        out.signers = static_cast<uint32_t>(set->m_signers.size());
        out.signedByMe = set->m_signers.count(w.get_multisig_signer_public_key()) != 0;
        g_session.multisigSet = std::move(set);
        return kOk;
    });
}

WalletStatus signMultisigTx(const epee::wipeable_string& password, int fd, ColdResult& out) {
    out = ColdResult();
    std::string data;
    WalletStatus st;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_session.wallet) st = kNoWallet;
        else if (!g_session.multisigSet) st = kNoProposal;
        else if ((st = multisigGate(*g_session.wallet, true)) == kOk) st = cold(out.error, [&] {
            auto& w = *g_session.wallet;
            checkPasswordLocked(password);  // throws invalid_password: the set is kept
            if (g_session.multisigSet->m_signers.count(w.get_multisig_signer_public_key()))
                throw std::runtime_error("Already signed by this wallet");
            std::vector<crypto::hash> txids;
            if (!w.sign_multisig_tx(*g_session.multisigSet, txids)) throw std::runtime_error("Signing failed");
            data = w.save_multisig_tx(*g_session.multisigSet);
            if (data.empty()) throw std::runtime_error("Signing failed");
            for (const auto& id : txids) out.txids.push_back(epee::string_tools::pod_to_hex(id));
            out.a = g_session.multisigSet->m_signers.size();
            return kOk;
        });
    }
    if (st != kOk) {
        if (fd >= 0) ::close(fd);
        return st;
    }
    return writeCapped(fd, data);
}

WalletStatus multisigTxToProposal(Proposal& out, std::string& error) {
    out = Proposal{};
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    if (!g_session.multisigSet) return kNoProposal;
    const WalletStatus gate = multisigGate(w, true);
    if (gate != kOk) return gate;
    return cold(error, [&] {
        uint32_t threshold = 0;
        w.multisig(nullptr, &threshold);
        // As simplewallet submit_multisig.
        if (g_session.multisigSet->m_signers.size() < threshold) throw std::runtime_error("Not enough signatures yet");
        std::unique_ptr<tools::wallet2::multisig_tx_set> set;
        set.swap(g_session.multisigSet);  // used once
        g_session.pending.clear();
        proposalFrom(w, set->m_ptx, out);
        g_session.pending = std::move(set->m_ptx);
        g_session.pendingNeedsCosign = false;
        return kOk;
    });
}

void discardMultisigTx() {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_session.multisigSet.reset();
}

// As simplewallet's --restore-multisig-wallet (new_wallet with multisig_keys).
WalletStatus restoreMultisig(int nettype, const epee::wipeable_string& password, const epee::wipeable_string& seedHex,
                             const epee::wipeable_string& passphrase, uint64_t restoreHeight) {
    if (!validNettype(nettype)) return kInvalidInput;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_session.wallet) return kAlreadyOpen;
    try {
        auto parsed = seedHex.parse_hexstr();
        if (!parsed) return kInvalidSeed;
        auto w = makeWallet(nettype);
        epee::wipeable_string keys = *parsed;
        if (!passphrase.empty()) {
            crypto::secret_key key;
            crypto::cn_slow_hash(passphrase.data(), passphrase.size(), (crypto::hash&)key);
            sc_reduce32((unsigned char*)key.data);
            keys = w->decrypt<epee::wipeable_string>(std::string(parsed->data(), parsed->size()), key, true);
            memwipe(&key, sizeof key);
        }
        w->generate("", password, keys);
        bool ready = false;
        if (!w->multisig(&ready) || !ready) return kInvalidSeed;
        w->set_refresh_from_block_height(restoreHeight);
        w->enable_multisig(true);  // restoring one is the opt-in
        adopt(std::move(w), password);
        return kOk;
    } catch (const tools::error::invalid_multisig_seed&) {
        return kInvalidSeed;
    } catch (const std::exception&) {
        return kInvalidSeed;  // wrong passphrase: decrypt's authentication fails
    } catch (...) {
        return kInternal;
    }
}

}  // namespace moneroid
