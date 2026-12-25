// Accounts, subaddresses, payment links and history (wallet_session.h).
#include "wallet_session_internal.h"

#include <algorithm>
#include <list>
#include <map>
#include <set>

namespace moneroid {
using namespace detail;

WalletStatus accounts(std::vector<AccountInfo>& out) {
    out.clear();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        const uint32_t n = static_cast<uint32_t>(w.get_num_subaddress_accounts());
        for (uint32_t i = 0; i < n; ++i) {
            AccountInfo a;
            a.index = i;
            a.label = w.get_subaddress_label({i, 0});
            a.address = w.get_subaddress_as_str({i, 0});
            a.balance = w.balance(i, false);
            a.unlocked = w.unlocked_balance(i, false);
            out.push_back(std::move(a));
        }
        return kOk;
    } catch (...) {
        out.clear();
        return kInternal;
    }
}

WalletStatus addAccount(const std::string& label) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        g_session.wallet->add_subaddress_account(label);
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus setAccountLabel(uint32_t index, const std::string& label) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        if (index >= g_session.wallet->get_num_subaddress_accounts()) return kInvalidInput;
        // An account's label is the label of its subaddress {index, 0}, as simplewallet's
        // "account label" does.
        g_session.wallet->set_subaddress_label({index, 0}, label);
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus primaryAddress(std::string& out) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        out = g_session.wallet->get_address_as_str();
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus subaddresses(uint32_t account, std::vector<SubaddressInfo>& out) {
    out.clear();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        if (account >= w.get_num_subaddress_accounts()) return kInvalidInput;
        const uint32_t n = static_cast<uint32_t>(w.get_num_subaddresses(account));
        std::vector<bool> used(n, false);
        tools::wallet2::transfer_container transfers;
        w.get_transfers(transfers);
        for (const auto& td : transfers) {
            if (td.m_subaddr_index.major == account && td.m_subaddr_index.minor < n) used[td.m_subaddr_index.minor] = true;
        }
        std::list<std::pair<crypto::hash, tools::wallet2::pool_payment_details>> pool;
        w.get_unconfirmed_payments(pool, account);
        for (const auto& p : pool) {
            const auto& i = p.second.m_pd.m_subaddr_index;
            if (i.minor < n) used[i.minor] = true;
        }
        for (uint32_t i = 0; i < n; ++i) {
            SubaddressInfo s;
            s.index = i;
            s.label = w.get_subaddress_label({account, i});
            s.address = w.get_subaddress_as_str({account, i});
            s.used = used[i];
            out.push_back(std::move(s));
        }
        return kOk;
    } catch (...) {
        out.clear();
        return kInternal;
    }
}

WalletStatus addSubaddress(uint32_t account, const std::string& label) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        if (account >= g_session.wallet->get_num_subaddress_accounts()) return kInvalidInput;
        g_session.wallet->add_subaddress(account, label);
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus setSubaddressLabel(uint32_t account, uint32_t index, const std::string& label) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        if (account >= w.get_num_subaddress_accounts() || index >= w.get_num_subaddresses(account)) return kInvalidInput;
        w.set_subaddress_label({account, index}, label);
        return kOk;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus paymentUri(uint32_t account, uint32_t index, uint64_t amount, const std::string& description,
                        const std::string& recipientName, std::string& out) {
    out.clear();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        if (account >= w.get_num_subaddress_accounts() || index >= w.get_num_subaddresses(account)) return kInvalidInput;
        std::string error;
        out = w.make_uri(w.get_subaddress_as_str({account, index}), "", amount, description, recipientName, error);
        if (out.empty()) return kInvalidInput;
        return kOk;
    } catch (...) {
        out.clear();
        return kInternal;
    }
}

namespace {
// As wallet_api: an 8-byte (short) payment ID is stored zero-padded to 32 bytes.
std::string paymentIdHex(const crypto::hash& id) {
    if (id == crypto::null_hash) return "";
    std::string hex = epee::string_tools::pod_to_hex(id);
    if (hex.substr(16).find_first_not_of('0') == std::string::npos) hex = hex.substr(0, 16);
    return hex;
}


// Payments to our own subaddresses in the same account. wallet2 records no payment_details for
// them (process_new_transaction removes everything the spending account got back) and, if the
// whole transaction went to ourselves, sets the outgoing amount to 0. wallet2 sends change to
// {account, 0} only (transfer_selected_rct), so an output of our own transaction on any other
// subaddress is such a payment. One to {account, 0} can't be told from change; it stays hidden.
struct SelfPayments {
    std::vector<TxInfo> rows;
    std::map<crypto::hash, uint64_t> change;  // what {account, 0} got, for the txids in rows
};

SelfPayments selfPayments(tools::wallet2& w, uint32_t account, const std::set<crypto::hash>& sent) {
    SelfPayments r;
    std::map<crypto::hash, uint64_t> toPrimary;
    for (size_t i = 0; i < w.get_num_transfer_details(); ++i) {
        const auto& td = w.get_transfer_details(i);
        if (td.m_subaddr_index.major != account || sent.count(td.m_txid) == 0) continue;
        if (td.m_subaddr_index.minor == 0) {
            toPrimary[td.m_txid] += td.amount();
            continue;
        }
        TxInfo t;
        t.txid = epee::string_tools::pod_to_hex(td.m_txid);
        t.incoming = true;
        t.amount = td.amount();
        t.height = td.m_block_height;
        t.unlockTime = td.m_tx.unlock_time;
        t.unlocked = w.is_transfer_unlocked(td);
        t.account = account;
        t.subaddresses = {td.m_subaddr_index.minor};
        t.note = w.get_tx_note(td.m_txid);
        r.rows.push_back(std::move(t));
        r.change[td.m_txid] = 0;
    }
    for (auto& c : r.change) {
        const auto it = toPrimary.find(c.first);
        if (it != toPrimary.end()) c.second = it->second;
    }
    return r;
}
}  // namespace

WalletStatus history(uint32_t account, std::vector<TxInfo>& out, uint64_t& walletHeight) {
    out.clear();
    walletHeight = 0;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        if (account >= w.get_num_subaddress_accounts()) return kInvalidInput;
        walletHeight = w.get_blockchain_current_height();
        const auto nettype = w.nettype();

        std::list<std::pair<crypto::hash, tools::wallet2::payment_details>> in;
        w.get_payments(in, 0, static_cast<uint64_t>(-1), account);
        for (const auto& p : in) {
            const auto& pd = p.second;
            TxInfo t;
            t.txid = epee::string_tools::pod_to_hex(pd.m_tx_hash);
            t.incoming = true;
            t.coinbase = pd.m_coinbase;
            t.amount = pd.m_amount;
            t.height = pd.m_block_height;
            t.timestamp = pd.m_timestamp;
            t.unlockTime = pd.m_unlock_time;
            // Time-based unlock times (rare): wallet2 asks the connected node for its time
            // (get_info, cached by NodeRPCProxy) and uses the phone's clock if that fails,
            // which it does at once, with no I/O, while offline.
            t.unlocked = w.is_transfer_unlocked(pd.m_unlock_time, pd.m_block_height);
            t.account = pd.m_subaddr_index.major;
            t.subaddresses = {pd.m_subaddr_index.minor};
            t.paymentId = paymentIdHex(p.first);
            t.note = w.get_tx_note(pd.m_tx_hash);
            out.push_back(std::move(t));
        }

        std::list<std::pair<crypto::hash, tools::wallet2::confirmed_transfer_details>> outs;
        w.get_payments_out(outs, 0, static_cast<uint64_t>(-1), account);
        std::set<crypto::hash> sent;
        for (const auto& p : outs) sent.insert(p.first);
        SelfPayments self = selfPayments(w, account, sent);
        std::map<std::string, uint64_t> sentAt;  // txid → block time, for the self-payment rows
        for (const auto& p : outs) {
            const auto& pd = p.second;
            uint64_t change = pd.m_change == static_cast<uint64_t>(-1) ? 0 : pd.m_change;
            const auto own = self.change.find(p.first);
            // m_change may include what we paid ourselves: count only the real change.
            if (own != self.change.end()) change = std::min(change, own->second);
            const uint64_t fee = pd.m_amount_in - pd.m_amount_out;
            TxInfo t;
            t.txid = epee::string_tools::pod_to_hex(p.first);
            sentAt[t.txid] = pd.m_timestamp;
            t.amount = pd.m_amount_in - change - fee;
            t.fee = fee;
            t.height = pd.m_block_height;
            t.timestamp = pd.m_timestamp;
            t.unlocked = true;
            t.account = pd.m_subaddr_account;
            t.subaddresses.assign(pd.m_subaddr_indices.begin(), pd.m_subaddr_indices.end());
            t.paymentId = paymentIdHex(pd.m_payment_id);
            t.note = w.get_tx_note(p.first);
            for (const auto& d : pd.m_dests) t.destinations.emplace_back(d.address(nettype, pd.m_payment_id), d.amount);
            out.push_back(std::move(t));
        }

        for (auto& t : self.rows) {
            t.timestamp = sentAt[t.txid];
            out.push_back(std::move(t));
        }

        std::list<std::pair<crypto::hash, tools::wallet2::unconfirmed_transfer_details>> pendingOut;
        w.get_unconfirmed_payments_out(pendingOut, account);
        for (const auto& p : pendingOut) {
            const auto& pd = p.second;
            const uint64_t fee = pd.m_amount_in - pd.m_amount_out;
            TxInfo t;
            t.txid = epee::string_tools::pod_to_hex(p.first);
            t.pending = true;
            t.failed = pd.m_state == tools::wallet2::unconfirmed_transfer_details::failed;
            t.amount = pd.m_amount_in - pd.m_change - fee;
            t.fee = fee;
            t.timestamp = pd.m_timestamp;
            t.account = pd.m_subaddr_account;
            t.subaddresses.assign(pd.m_subaddr_indices.begin(), pd.m_subaddr_indices.end());
            t.paymentId = paymentIdHex(pd.m_payment_id);
            t.note = w.get_tx_note(p.first);
            for (const auto& d : pd.m_dests) t.destinations.emplace_back(d.address(nettype, pd.m_payment_id), d.amount);
            const bool failed = t.failed;
            out.push_back(std::move(t));
            if (failed) continue;
            // Payments to our own subaddresses, as selfPayments() once mined.
            for (const auto& d : pd.m_dests) {
                const auto index = w.get_subaddress_index(d.addr);
                if (!index || index->major != account || index->minor == 0) continue;
                TxInfo r;
                r.txid = epee::string_tools::pod_to_hex(p.first);
                r.incoming = true;
                r.pending = true;
                r.amount = d.amount;
                r.timestamp = pd.m_timestamp;
                r.account = account;
                r.subaddresses = {index->minor};
                r.note = w.get_tx_note(p.first);
                out.push_back(std::move(r));
            }
        }

        std::list<std::pair<crypto::hash, tools::wallet2::pool_payment_details>> pool;
        w.get_unconfirmed_payments(pool, account);
        for (const auto& p : pool) {
            const auto& pd = p.second.m_pd;
            TxInfo t;
            t.txid = epee::string_tools::pod_to_hex(pd.m_tx_hash);
            t.incoming = true;
            t.pending = true;
            t.amount = pd.m_amount;
            t.timestamp = pd.m_timestamp;
            t.unlockTime = pd.m_unlock_time;
            t.account = pd.m_subaddr_index.major;
            t.subaddresses = {pd.m_subaddr_index.minor};
            t.paymentId = paymentIdHex(p.first);
            t.note = w.get_tx_note(pd.m_tx_hash);
            out.push_back(std::move(t));
        }
        return kOk;
    } catch (...) {
        out.clear();
        return kInternal;
    }
}

WalletStatus setTxNote(const std::string& txid, const std::string& note) {
    crypto::hash h;
    if (txid.size() != 64 || !epee::string_tools::hex_to_pod(txid, h)) return kInvalidInput;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        g_session.wallet->set_tx_note(h, note);
        return kOk;
    } catch (...) {
        return kInternal;
    }
}


uint64_t walletHeight() {
    std::lock_guard<std::mutex> lock(g_mutex);
    return g_session.wallet ? g_session.wallet->get_blockchain_current_height() : 0;
}

}  // namespace moneroid
