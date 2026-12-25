// Offline signing (wallet_session.h): outputs, key images, unsigned and signed
// transaction files, in wallet2's formats.
#include "wallet_session_internal.h"

#include <unistd.h>

#include <algorithm>
#include <climits>
#include <cstdint>
#include <cstring>

namespace moneroid {
using namespace detail;

namespace {
// wallet2.cpp's KEY_IMAGE_EXPORT_FILE_MAGIC (not in its header).
constexpr const char kKeyImageMagic[] = "Monero key image export\003";
}  // namespace

namespace detail {

// The summary simplewallet's accept_loaded_tx prints before signing, and the same refusals
// (simplewallet.cpp), plus Moneroid's check that change comes back to this wallet.
void summarize(tools::wallet2& w, const std::vector<const tools::wallet2::tx_construction_data*>& txes,
               UnsignedSummary& out) {
    if (txes.empty()) throw std::runtime_error("No transactions in the file");
    uint64_t toDests = 0;
    uint32_t minRing = UINT32_MAX;
    std::vector<std::pair<cryptonote::account_public_address, Destination>> dests;
    bool haveChange = false;
    cryptonote::account_public_address changeAddr{};
    for (const auto* cdp : txes) {
        const auto& cd = *cdp;
        crypto::hash8 pid8 = crypto::null_hash8;
        bool hasPid = false;
        std::vector<cryptonote::tx_extra_field> fields;
        if (cryptonote::parse_tx_extra(cd.extra, fields)) {
            cryptonote::tx_extra_nonce nonce;
            if (cryptonote::find_tx_extra_field_by_type(fields, nonce) &&
                cryptonote::get_encrypted_payment_id_from_tx_extra_nonce(nonce.nonce, pid8) && pid8 != crypto::null_hash8) {
                hasPid = true;
                out.paymentId = epee::string_tools::pod_to_hex(pid8);
            }
        }
        for (const auto& src : cd.sources) {
            out.amountIn += src.amount;
            minRing = std::min<uint32_t>(minRing, static_cast<uint32_t>(src.outputs.size()));
        }
        for (const auto& e : cd.splitted_dsts) {
            auto it = std::find_if(dests.begin(), dests.end(), [&](const std::pair<cryptonote::account_public_address, Destination>& d) {
                return d.first == e.addr;
            });
            if (it == dests.end()) {
                Destination d;
                d.address = hasPid && !e.is_subaddress
                                ? cryptonote::get_account_integrated_address_as_str(w.nettype(), e.addr, pid8)
                                : cryptonote::get_account_address_as_str(w.nettype(), e.is_subaddress, e.addr);
                d.amount = e.amount;
                dests.emplace_back(e.addr, d);
            } else {
                it->second.amount += e.amount;
            }
            toDests += e.amount;
        }
        if (cd.change_dts.amount > 0) {
            auto it = std::find_if(dests.begin(), dests.end(), [&](const std::pair<cryptonote::account_public_address, Destination>& d) {
                return d.first == cd.change_dts.addr;
            });
            if (it == dests.end()) throw std::runtime_error("Claimed change does not go to a paid address");
            if (it->second.amount < cd.change_dts.amount) throw std::runtime_error("Claimed change is larger than payment to the change address");
            if (haveChange && !(changeAddr == cd.change_dts.addr)) throw std::runtime_error("Change goes to more than one address");
            // Moneroid's own check: the change must come back to this wallet.
            if (!w.get_subaddress_index(cd.change_dts.addr)) throw std::runtime_error("Change does not go to this wallet");
            haveChange = true;
            changeAddr = cd.change_dts.addr;
            out.change += cd.change_dts.amount;
            it->second.amount -= cd.change_dts.amount;
        }
    }
    for (const auto& d : dests) {
        if (d.second.amount > 0) out.destinations.push_back(d.second);
        else if (!(haveChange && d.first == changeAddr)) ++out.dummyOutputs;
    }
    if (haveChange) {
        const auto idx = w.get_subaddress_index(changeAddr);
        out.changeAddress = w.get_subaddress_as_str(*idx);
    }
    out.txCount = static_cast<uint32_t>(txes.size());
    out.fee = out.amountIn - toDests;
    out.minRing = minRing == UINT32_MAX ? 0 : minRing;
}

// The review list for transactions about to be relayed (as createTx).
void proposalFrom(tools::wallet2& w, const std::vector<tools::wallet2::pending_tx>& ptx, Proposal& out) {
    for (const auto& p : ptx) {
        ProposedTx t;
        t.txid = epee::string_tools::pod_to_hex(cryptonote::get_transaction_hash(p.tx));
        t.fee = p.fee;
        t.weight = cryptonote::get_transaction_weight(p.tx);
        for (auto d : p.dests) {
            d.original.clear();  // as createTx: rebuilt from the keys being paid
            t.destinations.push_back({d.address(w.nettype(), crypto::null_hash), d.amount});
            t.amount += d.amount;
        }
        out.txs.push_back(std::move(t));
    }
}

WalletStatus writeCapped(int fd, const std::string& data) {
    if (data.size() > kMaxColdFileBytes) {
        if (fd >= 0) ::close(fd);
        return kTooLarge;
    }
    return writeAll(fd, data);
}

}  // namespace detail

WalletStatus exportOutputs(int fd, ColdResult& out) {
    out = ColdResult();
    std::string data;
    WalletStatus st;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_session.wallet) st = kNoWallet;
        else st = cold(out.error, [&] {
            data = g_session.wallet->export_outputs_to_str(true);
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

WalletStatus importOutputs(const std::string& data, ColdResult& out) {
    out = ColdResult();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    if (w.watch_only()) return kWrongWalletType;
    return cold(out.error, [&] {
        out.a = w.import_outputs_from_str(data);
        return kOk;
    });
}

// Port of wallet2::export_key_images(filename, all), into a buffer instead of a file.
WalletStatus exportKeyImages(int fd, ColdResult& out) {
    out = ColdResult();
    std::string file;
    WalletStatus st;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_session.wallet) st = kNoWallet;
        else if (g_session.wallet->watch_only()) st = kWrongWalletType;
        else st = cold(out.error, [&] {
            auto& w = *g_session.wallet;
            const auto ski = w.export_key_images(true);
            const auto& keys = w.get_account().get_keys().m_account_address;
            const uint32_t offset = static_cast<uint32_t>(ski.first);
            std::string data;
            data.reserve(4 + 2 * sizeof(crypto::public_key) +
                         ski.second.size() * (sizeof(crypto::key_image) + sizeof(crypto::signature)));
            data.push_back(static_cast<char>(offset & 0xff));
            data.push_back(static_cast<char>((offset >> 8) & 0xff));
            data.push_back(static_cast<char>((offset >> 16) & 0xff));
            data.push_back(static_cast<char>((offset >> 24) & 0xff));
            data.append(reinterpret_cast<const char*>(&keys.m_spend_public_key), sizeof(crypto::public_key));
            data.append(reinterpret_cast<const char*>(&keys.m_view_public_key), sizeof(crypto::public_key));
            for (const auto& i : ski.second) {
                data.append(reinterpret_cast<const char*>(&i.first), sizeof(crypto::key_image));
                data.append(reinterpret_cast<const char*>(&i.second), sizeof(crypto::signature));
            }
            file = std::string(kKeyImageMagic, sizeof(kKeyImageMagic) - 1) + w.encrypt_with_view_secret_key(data);
            out.a = ski.second.size();
            return kOk;
        });
    }
    if (st != kOk) {
        if (fd >= 0) ::close(fd);
        return st;
    }
    return writeCapped(fd, file);
}

// Port of wallet2::import_key_images(filename, spent, unspent), from a buffer. The trusted-node
// rule is upstream's (simplewallet.cpp import_key_images, wallet/api/wallet.cpp importKeyImages).
WalletStatus importKeyImages(const std::string& file, ColdResult& out) {
    out = ColdResult();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    if (!g_trusted.load()) return kNeedsTrusted;
    auto& w = *g_session.wallet;
    {
        std::lock_guard<std::mutex> r(g_refreshMutex);
        g_abort = false;
    }
    return cold(out.error, [&] {
        const size_t magiclen = sizeof(kKeyImageMagic) - 1;
        if (file.size() < magiclen || memcmp(file.data(), kKeyImageMagic, magiclen) != 0)
            throw std::runtime_error("Not a key image file");
        const std::string data = w.decrypt_with_view_secret_key(file.substr(magiclen));
        const size_t headerlen = 4 + 2 * sizeof(crypto::public_key);
        if (data.size() < headerlen) throw std::runtime_error("Bad key image file size");
        const uint32_t offset = static_cast<uint8_t>(data[0]) | (static_cast<uint8_t>(data[1]) << 8) |
                                (static_cast<uint8_t>(data[2]) << 16) | (static_cast<uint32_t>(static_cast<uint8_t>(data[3])) << 24);
        crypto::public_key spendPub, viewPub;
        memcpy(&spendPub, &data[4], sizeof spendPub);
        memcpy(&viewPub, &data[4 + sizeof(crypto::public_key)], sizeof viewPub);
        const auto& keys = w.get_account().get_keys().m_account_address;
        if (spendPub != keys.m_spend_public_key || viewPub != keys.m_view_public_key)
            throw std::runtime_error("Key images are for a different wallet");
        if (offset > w.get_num_transfer_details()) throw std::runtime_error("Offset larger than known outputs");
        const size_t record = sizeof(crypto::key_image) + sizeof(crypto::signature);
        if ((data.size() - headerlen) % record) throw std::runtime_error("Bad key image file size");
        const size_t n = (data.size() - headerlen) / record;
        std::vector<std::pair<crypto::key_image, crypto::signature>> ski(n);
        for (size_t i = 0; i < n; ++i) {
            memcpy(&ski[i].first, &data[headerlen + i * record], sizeof(crypto::key_image));
            memcpy(&ski[i].second, &data[headerlen + i * record + sizeof(crypto::key_image)], sizeof(crypto::signature));
        }
        w.set_trusted_daemon(true);
        uint64_t spent = 0, unspent = 0;
        out.a = w.import_key_images(ski, offset, spent, unspent, true);
        out.b = spent;
        out.c = unspent;
        return kOk;
    });
}

WalletStatus exportUnsignedTx(const epee::wipeable_string& password, int fd) {
    std::string data;
    WalletStatus st = kOk;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_session.wallet) st = kNoWallet;
        else if (!g_session.wallet->watch_only() && !g_session.pendingNeedsCosign) st = kWrongWalletType;
        else if (g_session.pending.empty()) st = kNoProposal;
        else {
            try {
                checkPasswordLocked(password);
                std::vector<tools::wallet2::pending_tx> ptx;
                ptx.swap(g_session.pending);  // used once
                // Multisig: the set the other members sign (simplewallet's multisig_monero_tx).
                data = g_session.pendingNeedsCosign ? g_session.wallet->save_multisig_tx(ptx)
                                                    : g_session.wallet->dump_tx_to_str(ptx);
                g_session.pendingNeedsCosign = false;
                if (data.empty()) st = kInternal;
            } catch (const tools::error::invalid_password&) {
                st = kWrongPassword;  // proposal kept, as commitTx
            } catch (...) {
                st = kInternal;
            }
        }
    }
    if (st != kOk) {
        if (fd >= 0) ::close(fd);
        return st;
    }
    return writeCapped(fd, data);
}

// The summary simplewallet's accept_loaded_tx prints before signing (simplewallet.cpp).
WalletStatus loadUnsignedTx(const std::string& data, UnsignedSummary& out) {
    out = UnsignedSummary();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    if (w.watch_only()) return kWrongWalletType;
    g_session.unsignedSet.reset();
    return cold(out.error, [&] {
        std::unique_ptr<tools::wallet2::unsigned_tx_set> set(new tools::wallet2::unsigned_tx_set());
        if (!w.parse_unsigned_tx_from_str(data, *set)) throw std::runtime_error("Not an unsigned transaction for this wallet");
        std::vector<const tools::wallet2::tx_construction_data*> txes;
        for (const auto& cd : set->txes) txes.push_back(&cd);
        summarize(w, txes, out);
        out.outputsToImport = !std::get<2>(set->new_transfers).empty() ? std::get<2>(set->new_transfers).size()
                                                                        : std::get<2>(set->transfers).size();
        g_session.unsignedSet = std::move(set);
        return kOk;
    });
}

WalletStatus signUnsignedTx(const epee::wipeable_string& password, int fd, ColdResult& out) {
    out = ColdResult();
    std::string data;
    WalletStatus st;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_session.wallet) st = kNoWallet;
        else if (!g_session.unsignedSet) st = kNoProposal;
        else st = cold(out.error, [&] {
            auto& w = *g_session.wallet;
            checkPasswordLocked(password);  // throws invalid_password: the set is kept
            std::unique_ptr<tools::wallet2::unsigned_tx_set> set;
            set.swap(g_session.unsignedSet);  // used once
            std::vector<tools::wallet2::pending_tx> ptx;
            tools::wallet2::signed_tx_set signedSet;
            data = w.sign_tx_dump_to_str(*set, ptx, signedSet);
            if (data.empty()) throw std::runtime_error("Signing failed");
            for (const auto& p : ptx) out.txids.push_back(epee::string_tools::pod_to_hex(cryptonote::get_transaction_hash(p.tx)));
            return kOk;
        });
    }
    if (st != kOk) {
        if (fd >= 0) ::close(fd);
        return st;
    }
    return writeCapped(fd, data);
}

WalletStatus loadSignedTx(const std::string& data, Proposal& out, std::string& error) {
    out = Proposal{};
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    auto& w = *g_session.wallet;
    g_session.pending.clear();
    g_session.pendingNeedsCosign = false;
    return cold(error, [&] {
        std::vector<tools::wallet2::pending_tx> ptx;
        if (!w.parse_tx_from_str(data, ptx, nullptr)) throw std::runtime_error("Not a signed transaction for this wallet");
        if (ptx.empty()) throw std::runtime_error("No transactions in the file");
        proposalFrom(w, ptx, out);
        g_session.pending = std::move(ptx);
        g_session.pendingNeedsCosign = false;
        return kOk;
    });
}

void discardUnsignedTx() {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_session.unsignedSet.reset();
}

}  // namespace moneroid
