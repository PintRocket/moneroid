// The address book (wallet_session.h): wallet2's, saved with the wallet.
#include "wallet_session_internal.h"

namespace moneroid {
using namespace detail;

namespace {
std::string contactAddress(const tools::wallet2& w, const tools::wallet2::address_book_row& r) {
    return r.m_has_payment_id
               ? cryptonote::get_account_integrated_address_as_str(w.nettype(), r.m_address, r.m_payment_id)
               : cryptonote::get_account_address_as_str(w.nettype(), r.m_is_subaddress, r.m_address);
}

bool rowMatches(const tools::wallet2& w, uint32_t index, const std::string& expected) {
    const auto book = w.get_address_book();
    return index < book.size() && contactAddress(w, book[index]) == expected;
}
}  // namespace

WalletStatus contacts(std::vector<Contact>& out) {
    out.clear();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        const auto& w = *g_session.wallet;
        for (const auto& r : w.get_address_book()) out.push_back({r.m_description, contactAddress(w, r)});
        return kOk;
    } catch (...) {
        out.clear();
        return kInternal;
    }
}

WalletStatus addContact(const std::string& address, const std::string& name) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        if (w.get_address_book().size() >= kMaxContacts) return kTooLarge;
        cryptonote::address_parse_info info;
        if (!cryptonote::get_account_address_from_str(info, w.nettype(), address)) return kInvalidInput;
        return w.add_address_book_row(info.address, info.has_payment_id ? &info.payment_id : nullptr, name,
                                      info.is_subaddress)
                   ? kOk
                   : kInternal;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus setContact(uint32_t index, const std::string& expectedAddress, const std::string& address,
                        const std::string& name) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        if (!rowMatches(w, index, expectedAddress)) return kInvalidInput;
        cryptonote::address_parse_info info;
        if (!cryptonote::get_account_address_from_str(info, w.nettype(), address)) return kInvalidInput;
        return w.set_address_book_row(index, info.address, info.has_payment_id ? &info.payment_id : nullptr, name,
                                      info.is_subaddress)
                   ? kOk
                   : kInternal;
    } catch (...) {
        return kInternal;
    }
}

WalletStatus deleteContact(uint32_t index, const std::string& expectedAddress) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session.wallet) return kNoWallet;
    try {
        auto& w = *g_session.wallet;
        if (!rowMatches(w, index, expectedAddress)) return kInvalidInput;
        return w.delete_address_book_row(index) ? kOk : kInternal;
    } catch (...) {
        return kInternal;
    }
}

}  // namespace moneroid
