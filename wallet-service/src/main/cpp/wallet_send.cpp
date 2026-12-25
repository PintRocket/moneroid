// Building and sending transactions, with coin control (wallet_session.h).
#include "wallet_session_internal.h"

#include <cstring>
#include <set>

namespace moneroid {
using namespace detail;

uint32_t maxRecipients() {
    return BULLETPROOF_MAX_OUTPUTS - 1;
}

int32_t addressInfo(const std::string& address) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return 0;
    try {
        cryptonote::address_parse_info info;
        if (!cryptonote::get_account_address_from_str(info, g_session.wallet->nettype(), address)) return 0;
        return 1 | (info.is_subaddress ? 2 : 0) | (info.has_payment_id ? 4 : 0);
    } catch (...) {
        return 0;
    }
}

bool parseUri(const std::string& uri, std::string& address, std::string& paymentId, uint64_t& amount,
              std::string& description, std::string& recipientName) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return false;
    try {
        std::vector<std::string> unknown;
        std::string error;
        return g_session.wallet->parse_uri(uri, address, paymentId, amount, description, recipientName, unknown, error);
    } catch (...) {
        return false;
    }
}

namespace {
// Coin control. wallet2 v0.18.5.5 takes no input list in create_transactions_2/_all, but
// both skip frozen outputs (wallet2.cpp: "!td.m_frozen" in their candidate loops). So for one
// call every other spendable output of the account is frozen and thawed again before
// g_mutex is released. Nothing stores the wallet in between, so the files never see the
// temporary flags; outputs the user froze (CLI freeze) stay frozen.
class TemporaryFreeze {
public:
    explicit TemporaryFreeze(tools::wallet2& w) : w_(w) {}
    ~TemporaryFreeze() {
        for (size_t i : frozen_) {
            try { w_.thaw(i); } catch (...) {}
        }
    }
    // False if an input isn't an unspent, unfrozen output of account (or is listed twice).
    bool restrictTo(uint32_t account, const std::vector<std::string>& inputs) {
        std::set<std::string> wanted(inputs.begin(), inputs.end());
        if (wanted.size() != inputs.size()) return false;
        size_t found = 0;
        std::vector<size_t> others;
        for (size_t i = 0; i < w_.get_num_transfer_details(); ++i) {
            const auto& td = w_.get_transfer_details(i);
            if (td.m_spent || td.m_frozen || td.m_subaddr_index.major != account) continue;
            const crypto::public_key pk = td.get_public_key();
            if (wanted.count(std::string(reinterpret_cast<const char*>(pk.data), sizeof(pk.data))) == 1) ++found;
            else others.push_back(i);
        }
        if (found != wanted.size()) return false;
        frozen_.reserve(others.size());  // no allocation can fail between a freeze and its record
        for (size_t i : others) {
            w_.freeze(i);
            frozen_.push_back(i);
        }
        return true;
    }

private:
    tools::wallet2& w_;
    std::vector<size_t> frozen_;
};
}  // namespace

WalletStatus outputs(uint32_t account, std::vector<OutputInfo>& out) {
    out.clear();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        if (account >= w.get_num_subaddress_accounts()) return kInvalidInput;
        for (size_t i = 0; i < w.get_num_transfer_details(); ++i) {
            const auto& td = w.get_transfer_details(i);
            if (td.m_spent || td.m_subaddr_index.major != account) continue;  // is_spent(td, false)
            OutputInfo o;
            const crypto::public_key pk = td.get_public_key();
            o.publicKey.assign(reinterpret_cast<const char*>(pk.data), sizeof(pk.data));
            o.txid = epee::string_tools::pod_to_hex(td.m_txid);
            o.amount = td.amount();
            o.height = td.m_block_height;
            o.subaddress = td.m_subaddr_index.minor;
            o.unlocked = w.is_transfer_unlocked(td);
            o.frozen = td.m_frozen;
            out.push_back(std::move(o));
        }
        return kOk;
    } catch (...) {
        out.clear();
        return kInternal;
    }
}

WalletStatus createTx(uint32_t account, const std::vector<Destination>& dests, bool sweepAll, uint32_t priority,
                      const std::vector<std::string>& inputs, Proposal& out) {
    out = Proposal{};
    if (dests.empty() || dests.size() > maxRecipients() || priority > 4) return kInvalidInput;
    if (sweepAll && dests.size() != 1) return kInvalidInput;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    g_session.pending.clear();
    g_session.pendingNeedsCosign = false;
    if (account >= w.get_num_subaddress_accounts()) return kInvalidInput;
    bool ready = false;
    const bool multisig = w.multisig(&ready);
    if (multisig && !w.is_multisig_enabled()) return kMultisigDisabled;
    if (multisig && !ready) return kWrongWalletType;
    {
        std::lock_guard<std::mutex> r(g_refreshMutex);
        g_abort = false;
    }
    try {
        // As wallet_api: at most one payment ID (from an integrated address) per transaction.
        std::string extraNonce;
        crypto::hash paymentId = crypto::null_hash;  // first 8 bytes: the integrated address's ID
        std::vector<cryptonote::tx_destination_entry> dsts;
        cryptonote::address_parse_info info;
        for (const auto& d : dests) {
            if (!cryptonote::get_account_address_from_str(info, w.nettype(), d.address)) return kInvalidInput;
            if (info.has_payment_id) {
                if (!extraNonce.empty()) return kInvalidInput;
                cryptonote::set_encrypted_payment_id_to_tx_extra_nonce(extraNonce, info.payment_id);
                memcpy(paymentId.data, info.payment_id.data, sizeof(info.payment_id.data));
            }
            if (!sweepAll && d.amount == 0) return kInvalidInput;
            cryptonote::tx_destination_entry de;
            de.original = d.address;
            de.addr = info.address;
            de.amount = d.amount;
            de.is_subaddress = info.is_subaddress;
            de.is_integrated = info.has_payment_id;
            dsts.push_back(de);
        }
        std::vector<uint8_t> extra;
        if (!extraNonce.empty() && !cryptonote::add_extra_nonce_to_tx_extra(extra, extraNonce)) return kInternal;

        TemporaryFreeze coinControl(w);  // declared before ptx: thaws after wallet2 is done
        if (!inputs.empty() && !coinControl.restrictTo(account, inputs)) return kInvalidInput;
        w.set_trusted_daemon(g_trusted.load());
        const uint32_t prio = w.adjust_priority(priority);
        const size_t fakeOuts = w.adjust_mixin(0);
        std::vector<tools::wallet2::pending_tx> ptx;
        if (sweepAll) {
            std::set<uint32_t> indices;
            for (uint32_t i = 0; i < w.get_num_subaddresses(account); ++i) indices.insert(i);
            ptx = w.create_transactions_all(0, info.address, info.is_subaddress, 1, fakeOuts, prio, extra, account, indices);
        } else {
            ptx = w.create_transactions_2(dsts, fakeOuts, prio, extra, account, {});
        }
        if (ptx.empty()) return kTxNotPossible;
        for (const auto& p : ptx) {
            ProposedTx t;
            t.txid = epee::string_tools::pod_to_hex(cryptonote::get_transaction_hash(p.tx));
            t.fee = p.fee;
            t.weight = cryptonote::get_transaction_weight(p.tx);
            for (auto d : p.dests) {
                // Rebuilt from the keys being paid, not the typed text (de.original), so
                // the review shows what the transaction really does.
                d.original.clear();
                t.destinations.push_back({d.address(w.nettype(), paymentId), d.amount});
                t.amount += d.amount;
            }
            out.txs.push_back(std::move(t));
        }
        g_session.pending = std::move(ptx);
        g_session.pendingNeedsCosign = multisig;
        return kOk;
    } catch (const tools::error::multisig_export_needed&) {
        return kMultisigSyncNeeded;
    } catch (const tools::error::multisig_import_needed&) {
        return kMultisigSyncNeeded;
    } catch (const tools::error::not_enough_unlocked_money& e) {
        out.available = e.available();
        out.needed = e.tx_amount();
        return kNotEnoughUnlocked;
    } catch (const tools::error::not_enough_money& e) {
        out.available = e.available();
        out.needed = e.tx_amount();
        return kNotEnoughMoney;
    } catch (const tools::error::tx_not_possible& e) {
        out.available = e.available();
        out.needed = e.tx_amount() + e.fee();
        return kNotEnoughMoney;
    } catch (const tools::error::zero_amount&) {
        return kInvalidInput;
    } catch (const tools::error::zero_destination&) {
        return kInvalidInput;
    } catch (const tools::error::not_enough_outs_to_mix&) {
        return kTxNotPossible;
    } catch (const tools::error::tx_too_big&) {
        return kTxNotPossible;
    } catch (const tools::error::tx_not_constructed&) {
        return kTxNotPossible;
    } catch (const tools::error::tx_sum_overflow&) {
        return kInvalidInput;
    } catch (const tools::error::daemon_busy&) {
        return kNetwork;
    } catch (const tools::error::no_connection_to_daemon&) {
        return kNetwork;
    } catch (const tools::error::wallet_rpc_error&) {
        return kNetwork;
    } catch (const tools::error::get_outs_error&) {
        return kNetwork;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus commitTx(const epee::wipeable_string& password, const std::string& description, uint32_t& committed) {
    committed = 0;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    if (g_session.pending.empty()) return kNoProposal;
    if (g_session.pendingNeedsCosign) return kWrongWalletType;  // partly signed: co-sign first
    try {
        // As seed(): wallet2 decrypts the keys with it, throwing for a wrong password.
        w.get_keys_file_data(password, false);
    } catch (const tools::error::invalid_password&) {
        return kWrongPassword;
    } catch (...) {
        return kInternal;
    }
    std::vector<tools::wallet2::pending_tx> ptx;
    ptx.swap(g_session.pending);  // used once, whatever happens
    {
        std::lock_guard<std::mutex> r(g_refreshMutex);
        g_abort = false;
    }
    try {
        for (auto& p : ptx) {
            w.commit_tx(p);
            ++committed;
            if (!description.empty()) w.set_tx_note(cryptonote::get_transaction_hash(p.tx), description);
        }
        return kOk;
    } catch (const tools::error::tx_rejected&) {
        return kTxRejected;
    } catch (const tools::error::daemon_busy&) {
        return kNetwork;
    } catch (const tools::error::no_connection_to_daemon&) {
        return kNetwork;
    } catch (const tools::error::wallet_rpc_error&) {
        return kNetwork;
    } catch (...) {
        return kInternal;
    }
}

void discardTx() {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_session.pending.clear();
}

}  // namespace moneroid
