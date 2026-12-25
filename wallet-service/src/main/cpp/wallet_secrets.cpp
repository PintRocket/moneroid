// Proofs, message and file signatures, keys and seed (wallet_session.h).
#include "wallet_session_internal.h"

namespace moneroid {
using namespace detail;

namespace {
std::string hexKey(const crypto::secret_key& k) {
    return epee::string_tools::pod_to_hex(unwrap(unwrap(k)));
}
}  // namespace

WalletStatus txKey(const epee::wipeable_string& password, const std::string& txid, Secret& out) {
    out = Secret();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    crypto::hash id;
    if (!hexTxid(txid, id)) return kInvalidInput;
    return guarded(out.error, [&] {
        checkPasswordLocked(password);
        crypto::secret_key k;
        std::vector<crypto::secret_key> extra;
        if (!g_session.wallet->get_tx_key(id, k, extra)) return kNotFound;
        std::string s = hexKey(k);
        for (const auto& e : extra) s += hexKey(e);
        out.text = epee::wipeable_string(s.data(), s.size());
        memwipe(&s[0], s.size());
        return kOk;
    });
}

WalletStatus txProof(const epee::wipeable_string& password, const std::string& txid, const std::string& address,
                     const std::string& message, Secret& out) {
    out = Secret();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    crypto::hash id;
    cryptonote::address_parse_info info;
    if (!hexTxid(txid, id) || !cryptonote::get_account_address_from_str(info, g_session.wallet->nettype(), address))
        return kInvalidInput;
    return guarded(out.error, [&] {
        checkPasswordLocked(password);
        const std::string s = g_session.wallet->get_tx_proof(id, info.address, info.is_subaddress, message);
        out.text = epee::wipeable_string(s.data(), s.size());
        return kOk;
    });
}

WalletStatus spendProof(const epee::wipeable_string& password, const std::string& txid, const std::string& message,
                        Secret& out) {
    out = Secret();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    crypto::hash id;
    if (!hexTxid(txid, id)) return kInvalidInput;
    return guarded(out.error, [&] {
        checkPasswordLocked(password);
        const std::string s = g_session.wallet->get_spend_proof(id, message);
        out.text = epee::wipeable_string(s.data(), s.size());
        return kOk;
    });
}

WalletStatus reserveProof(const epee::wipeable_string& password, bool all, uint32_t account, uint64_t amount,
                          const std::string& message, Secret& out) {
    out = Secret();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    if (!all && (account >= g_session.wallet->get_num_subaddress_accounts() || amount == 0)) return kInvalidInput;
    return guarded(out.error, [&] {
        checkPasswordLocked(password);
        boost::optional<std::pair<uint32_t, uint64_t>> minReserve;
        if (!all) minReserve = std::make_pair(account, amount);
        const std::string s = g_session.wallet->get_reserve_proof(minReserve, message);
        out.text = epee::wipeable_string(s.data(), s.size());
        return kOk;
    });
}

WalletStatus signData(const epee::wipeable_string& password, const std::string& data, bool viewKey, Secret& out) {
    out = Secret();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    return guarded(out.error, [&] {
        checkPasswordLocked(password);
        auto& w = *g_session.wallet;
        if (!viewKey && w.watch_only()) return kInvalidInput;  // no spend key to sign with
        const std::string s =
            w.sign(data, viewKey ? tools::wallet2::sign_with_view_key : tools::wallet2::sign_with_spend_key);
        if (s.empty()) return kInternal;
        out.text = epee::wipeable_string(s.data(), s.size());
        return kOk;
    });
}

WalletStatus keys(const epee::wipeable_string& password, Secret& out) {
    out = Secret();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    return guarded(out.error, [&] {
        checkPasswordLocked(password);
        auto& w = *g_session.wallet;
        const auto& k = w.get_account().get_keys();
        std::string s = w.get_account().get_public_address_str(w.nettype());
        s += "\n" + hexKey(k.m_view_secret_key);
        s += "\n" + epee::string_tools::pod_to_hex(k.m_account_address.m_view_public_key);
        s += "\n" + (w.watch_only() ? std::string() : hexKey(k.m_spend_secret_key));
        s += "\n" + epee::string_tools::pod_to_hex(k.m_account_address.m_spend_public_key);
        out.text = epee::wipeable_string(s.data(), s.size());
        memwipe(&s[0], s.size());
        return kOk;
    });
}

WalletStatus seedChecked(const epee::wipeable_string& password, const epee::wipeable_string& passphrase, Secret& out) {
    out = Secret();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    return guarded(out.error, [&] {
        checkPasswordLocked(password);
        bool ready = false;
        if (g_session.wallet->multisig(&ready)) {
            // The multisig seed (hex), as simplewallet's seed command shows it.
            if (!ready) return kNotFound;
            return g_session.wallet->get_multisig_seed(out.text, passphrase) ? kOk : kInternal;
        }
        if (!g_session.wallet->is_deterministic()) return kNotFound;
        return g_session.wallet->get_seed(out.text, passphrase) ? kOk : kInternal;
    });
}

WalletStatus checkTxKey(const std::string& txid, const std::string& key, const std::string& address, Check& out) {
    out = Check();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    crypto::hash id;
    cryptonote::address_parse_info info;
    if (!hexTxid(txid, id) || !cryptonote::get_account_address_from_str(info, g_session.wallet->nettype(), address))
        return kInvalidInput;
    // 64 hex characters per key: the tx key, then any additional keys (wallet_api checkTxKey).
    if (key.empty() || key.size() % 64 != 0 || key.size() > 64 * 64) return kInvalidInput;
    crypto::secret_key k;
    std::vector<crypto::secret_key> extra;
    if (!epee::string_tools::hex_to_pod(key.substr(0, 64), k)) return kInvalidInput;
    for (size_t i = 64; i < key.size(); i += 64) {
        extra.resize(extra.size() + 1);
        if (!epee::string_tools::hex_to_pod(key.substr(i, 64), extra.back())) return kInvalidInput;
    }
    return guarded(out.error, [&] {
        g_session.wallet->check_tx_key(id, k, extra, info.address, out.received, out.inPool, out.confirmations);
        out.good = true;
        return kOk;
    });
}

WalletStatus checkTxProof(const std::string& txid, const std::string& address, const std::string& message,
                          const std::string& signature, Check& out) {
    out = Check();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    crypto::hash id;
    cryptonote::address_parse_info info;
    if (!hexTxid(txid, id) || !cryptonote::get_account_address_from_str(info, g_session.wallet->nettype(), address))
        return kInvalidInput;
    return guarded(out.error, [&] {
        out.good = g_session.wallet->check_tx_proof(id, info.address, info.is_subaddress, message, signature,
                                                    out.received, out.inPool, out.confirmations);
        return kOk;
    });
}

WalletStatus checkSpendProof(const std::string& txid, const std::string& message, const std::string& signature,
                             Check& out) {
    out = Check();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    crypto::hash id;
    if (!hexTxid(txid, id)) return kInvalidInput;
    return guarded(out.error, [&] {
        out.good = g_session.wallet->check_spend_proof(id, message, signature);
        return kOk;
    });
}

WalletStatus checkReserveProof(const std::string& address, const std::string& message, const std::string& signature,
                               Check& out) {
    out = Check();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    cryptonote::address_parse_info info;
    if (!cryptonote::get_account_address_from_str(info, g_session.wallet->nettype(), address) || info.is_subaddress)
        return kInvalidInput;  // wallet_api: "Address must not be a subaddress"
    return guarded(out.error, [&] {
        out.good = g_session.wallet->check_reserve_proof(info.address, message, signature, out.total, out.spent);
        return kOk;
    });
}

WalletStatus verifyData(const std::string& data, const std::string& address, const std::string& signature, Check& out) {
    out = Check();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    cryptonote::address_parse_info info;
    if (!cryptonote::get_account_address_from_str(info, g_session.wallet->nettype(), address)) return kInvalidInput;
    return guarded(out.error, [&] {
        const auto r = g_session.wallet->verify(data, info.address, signature);
        out.good = r.valid;
        out.oldSignature = r.old;
        out.signatureType = r.type == tools::wallet2::sign_with_spend_key ? 1
                            : r.type == tools::wallet2::sign_with_view_key ? 2
                                                                            : 0;
        return kOk;
    });
}

}  // namespace moneroid
