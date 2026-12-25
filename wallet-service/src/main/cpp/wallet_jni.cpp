// JNI entry points for the wallet session (NativeBridge.native*Wallet*). Every input is
// validated here again; secrets arrive as byte arrays, are copied into wipeable strings
// and released without copy-back; nothing is logged.
#include <algorithm>
#include <jni.h>
#include <unistd.h>

#include <cstring>
#include <string>
#include <vector>

#include "jni_gateway_transport.h"
#include "memwipe.h"
#include "wallet_session.h"

namespace {

constexpr jsize kMaxPasswordBytes = 1024;
constexpr jsize kMaxSeedBytes = 1024;
constexpr jsize kMaxLabelBytes = 256;
constexpr jsize kMaxLanguageBytes = 64;
constexpr jsize kMaxNoteBytes = 1024;  // WalletCodes.MAX_NOTE_BYTES
constexpr jsize kMaxTxidBytes = 64;
constexpr jsize kMaxAddressBytes = 256;  // WalletCodes.MAX_ADDRESS_CHARS; integrated: 106
constexpr jsize kMaxUriBytes = 4096;
constexpr jsize kMaxSendRequestBytes = 64 * 1024;
// Coin control (v15): WalletCodes.MAX_INPUTS chosen outputs, each a 32-byte public key.
constexpr uint32_t kMaxInputs = 1000;
constexpr uint32_t kOutputKeyBytes = 32;
// Proof messages are free text; reserve proofs grow with the number of outputs.
constexpr jsize kMaxProofMessageBytes = 4096;
constexpr jsize kMaxProofBytes = 512 * 1024;  // under Binder's 1 MB transaction limit
constexpr jsize kMaxTxKeyBytes = 64 * 64;
constexpr uint64_t kMaxSignedDataBytes = 16 * 1024 * 1024;  // messages and files to sign or verify

// Copies a Java byte[] (1..max bytes, no NUL) into a wipeable string. Empty allowed if
// allowEmpty. Returns false for anything else.
bool toWipeable(JNIEnv* env, jbyteArray in, jsize max, bool allowEmpty, epee::wipeable_string& out) {
    out.wipe();
    if (in == nullptr) return false;
    const jsize len = env->GetArrayLength(in);
    if (len < 0 || len > max || (len == 0 && !allowEmpty)) return false;
    if (len == 0) return true;
    jbyte* p = env->GetByteArrayElements(in, nullptr);
    if (p == nullptr) return false;
    const bool hasNul = std::memchr(p, 0, static_cast<size_t>(len)) != nullptr;
    if (!hasNul) out = epee::wipeable_string(reinterpret_cast<const char*>(p), static_cast<size_t>(len));
    memwipe(p, static_cast<size_t>(len));
    env->ReleaseByteArrayElements(in, p, JNI_ABORT);
    return !hasNul;
}

bool toString(JNIEnv* env, jbyteArray in, jsize max, bool allowEmpty, std::string& out) {
    out.clear();
    if (in == nullptr) return false;
    const jsize len = env->GetArrayLength(in);
    if (len < 0 || len > max || (len == 0 && !allowEmpty)) return false;
    out.resize(static_cast<size_t>(len));
    if (len > 0) env->GetByteArrayRegion(in, 0, len, reinterpret_cast<jbyte*>(&out[0]));
    return !env->ExceptionCheck() && out.find('\0') == std::string::npos;
}

// Binary request buffers (big-endian lengths and numbers, so zero bytes are normal): like
// toString without the NUL check. Text fields inside are checked where they are parsed.
bool toBytes(JNIEnv* env, jbyteArray in, jsize max, std::string& out) {
    out.clear();
    if (in == nullptr) return false;
    const jsize len = env->GetArrayLength(in);
    if (len <= 0 || len > max) return false;
    out.resize(static_cast<size_t>(len));
    env->GetByteArrayRegion(in, 0, len, reinterpret_cast<jbyte*>(&out[0]));
    return !env->ExceptionCheck();
}

void putU32(std::string& b, uint32_t v) {
    for (int i = 3; i >= 0; --i) b.push_back(static_cast<char>((v >> (8 * i)) & 0xff));
}
void putU64(std::string& b, uint64_t v) {
    for (int i = 7; i >= 0; --i) b.push_back(static_cast<char>((v >> (8 * i)) & 0xff));
}
void putBytes(std::string& b, const std::string& s) {
    putU32(b, static_cast<uint32_t>(s.size()));
    b.append(s);
}

// Big-endian reader for request buffers from Kotlin; every read is bounds-checked.
class Reader {
public:
    explicit Reader(const std::string& b) : b_(b) {}
    bool u32(uint32_t& v) { return num(v, 4); }
    bool u64(uint64_t& v) { return num(v, 8); }
    bool bytes(std::string& s, uint32_t max) {
        uint32_t n;
        if (!u32(n) || n > max || b_.size() - p_ < n) return false;
        s.assign(b_, p_, n);
        p_ += n;
        return true;
    }
    bool done() const { return p_ == b_.size(); }

private:
    template <typename T>
    bool num(T& v, size_t n) {
        if (b_.size() - p_ < n) return false;
        v = 0;
        for (size_t i = 0; i < n; ++i) v = (v << 8) | static_cast<unsigned char>(b_[p_++]);
        return true;
    }
    const std::string& b_;
    size_t p_ = 0;
};

jbyteArray toJava(JNIEnv* env, const char* data, size_t len) {
    jbyteArray a = env->NewByteArray(static_cast<jsize>(len));
    if (a != nullptr && len > 0) env->SetByteArrayRegion(a, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte*>(data));
    return a;
}

std::string proposalBytes(int32_t st, const moneroid::Proposal& p) {
    std::string b;
    putU32(b, static_cast<uint32_t>(st));
    putU64(b, p.available);
    putU64(b, p.needed);
    putU32(b, static_cast<uint32_t>(p.txs.size()));
    for (const auto& t : p.txs) {
        putBytes(b, t.txid);
        putU64(b, t.fee);
        putU64(b, t.weight);
        putU64(b, t.amount);
        putU32(b, static_cast<uint32_t>(t.destinations.size()));
        for (const auto& d : t.destinations) {
            putBytes(b, d.address);
            putU64(b, d.amount);
        }
    }
    return b;
}

// u32 status, u64 a, u64 b, u64 c, u32 n + n * bytes txid, bytes error. Mirrored in ColdCodec.
jbyteArray coldReply(JNIEnv* env, jint st, const moneroid::ColdResult& r) {
    std::string b;
    putU32(b, static_cast<uint32_t>(st));
    putU64(b, r.a);
    putU64(b, r.b);
    putU64(b, r.c);
    putU32(b, static_cast<uint32_t>(r.txids.size()));
    for (const auto& t : r.txids) putBytes(b, t);
    putBytes(b, r.error);
    return toJava(env, b.data(), b.size());
}
std::string summaryBytes(jint st, const moneroid::UnsignedSummary& u) {
    std::string b;
    putU32(b, static_cast<uint32_t>(st));
    putU32(b, u.txCount);
    putU64(b, u.amountIn);
    putU64(b, u.fee);
    putU64(b, u.change);
    putU32(b, u.minRing);
    putU32(b, u.dummyOutputs);
    putU64(b, u.outputsToImport);
    putU32(b, static_cast<uint32_t>(u.destinations.size()));
    for (const auto& x : u.destinations) {
        putBytes(b, x.address);
        putU64(b, x.amount);
    }
    putBytes(b, u.changeAddress);
    putBytes(b, u.paymentId);
    putBytes(b, u.error);
    return b;
}

// u32 n + n * bytes: the kex messages, or the sync-info files read from one pipe.
bool parseList(const std::string& data, uint32_t maxItems, uint32_t maxItemBytes, std::vector<std::string>& out) {
    Reader r(data);
    uint32_t n;
    if (!r.u32(n) || n == 0 || n > maxItems) return false;
    out.resize(n);
    for (auto& item : out)
        if (!r.bytes(item, maxItemBytes)) return false;
    return r.done();
}
}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeCreateWallet(JNIEnv* env, jclass, jbyteArray pw,
                                                                      jint nettype, jbyteArray language) {
    epee::wipeable_string p;
    std::string lang;
    if (!toWipeable(env, pw, kMaxPasswordBytes, true, p) || !toString(env, language, kMaxLanguageBytes, false, lang))
        return moneroid::kInvalidInput;
    return moneroid::createWallet(nettype, p, lang);
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeRestoreWallet(JNIEnv* env, jclass, jbyteArray pw,
                                                                       jint nettype, jbyteArray seed,
                                                                       jbyteArray passphrase, jlong height) {
    epee::wipeable_string p, s, pp;
    if (height < 0 || !toWipeable(env, pw, kMaxPasswordBytes, true, p) ||
        !toWipeable(env, seed, kMaxSeedBytes, false, s) ||
        !toWipeable(env, passphrase, kMaxPasswordBytes, true, pp))
        return moneroid::kInvalidInput;
    return moneroid::restoreWallet(nettype, p, s, pp, static_cast<uint64_t>(height));
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeOpenWallet(JNIEnv* env, jclass, jbyteArray pw,
                                                                    jint nettype, jint keysFd, jint cacheFd) {
    epee::wipeable_string p;
    if (!toWipeable(env, pw, kMaxPasswordBytes, true, p)) {
        // Still owns the fds.
        if (keysFd >= 0) close(keysFd);
        if (cacheFd >= 0) close(cacheFd);
        return moneroid::kInvalidInput;
    }
    return moneroid::openWallet(nettype, p, keysFd, cacheFd);
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSaveWallet(JNIEnv*, jclass, jint fd) {
    return moneroid::saveWallet(fd);
}

// Returns the seed words (UTF-8) or null; status goes to status[0].
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSeed(JNIEnv* env, jclass, jbyteArray pw,
                                                               jbyteArray passphrase, jintArray status) {
    if (status == nullptr || env->GetArrayLength(status) != 1) return nullptr;
    epee::wipeable_string p, pp, words;
    jint st = moneroid::kInvalidInput;
    jbyteArray out = nullptr;
    if (toWipeable(env, pw, kMaxPasswordBytes, true, p) && toWipeable(env, passphrase, kMaxPasswordBytes, true, pp)) {
        st = moneroid::seed(p, pp, words);
        if (st == moneroid::kOk) out = toJava(env, words.data(), words.size());
    }
    env->SetIntArrayRegion(status, 0, 1, &st);
    return out;
}

// Accounts, encoded as: u32 count, then per account: u32 index, bytes label, bytes
// address, u64 balance, u64 unlocked (big-endian; bytes = u32 length + data).
// Mirrored in WalletService.decodeAccounts. Null on failure.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeAccounts(JNIEnv* env, jclass) {
    std::vector<moneroid::AccountInfo> list;
    if (moneroid::accounts(list) != moneroid::kOk) return nullptr;
    std::string b;
    putU32(b, static_cast<uint32_t>(list.size()));
    for (const auto& a : list) {
        putU32(b, a.index);
        putBytes(b, a.label);
        putBytes(b, a.address);
        putU64(b, a.balance);
        putU64(b, a.unlocked);
    }
    return toJava(env, b.data(), b.size());
}

// Subaddresses of one account: u32 count, then per subaddress: u32 index, bytes label,
// bytes address, u8 used. Mirrored in SubaddressCodec. Null on failure.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSubaddresses(JNIEnv* env, jclass, jint account) {
    if (account < 0) return nullptr;
    std::vector<moneroid::SubaddressInfo> list;
    if (moneroid::subaddresses(static_cast<uint32_t>(account), list) != moneroid::kOk) return nullptr;
    std::string b;
    putU32(b, static_cast<uint32_t>(list.size()));
    for (const auto& s : list) {
        putU32(b, s.index);
        putBytes(b, s.label);
        putBytes(b, s.address);
        b.push_back(s.used ? 1 : 0);
    }
    return toJava(env, b.data(), b.size());
}

// u32 n, then per output: bytes publicKey (32), bytes txid (hex), u64 amount, u64 height,
// u32 subaddress, u8 unlocked, u8 frozen. Mirrored in OutputCodec.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeOutputs(JNIEnv* env, jclass, jint account) {
    if (account < 0) return nullptr;
    std::vector<moneroid::OutputInfo> list;
    if (moneroid::outputs(static_cast<uint32_t>(account), list) != moneroid::kOk) return nullptr;
    std::string b;
    putU32(b, static_cast<uint32_t>(list.size()));
    for (const auto& o : list) {
        putBytes(b, o.publicKey);
        putBytes(b, o.txid);
        putU64(b, o.amount);
        putU64(b, o.height);
        putU32(b, o.subaddress);
        b.push_back(o.unlocked ? 1 : 0);
        b.push_back(o.frozen ? 1 : 0);
    }
    return toJava(env, b.data(), b.size());
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeAddSubaddress(JNIEnv* env, jclass, jint account, jbyteArray label) {
    std::string l;
    if (account < 0 || !toString(env, label, kMaxLabelBytes, true, l)) return moneroid::kInvalidInput;
    return moneroid::addSubaddress(static_cast<uint32_t>(account), l);
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSetSubaddressLabel(JNIEnv* env, jclass, jint account, jint index,
                                                                            jbyteArray label) {
    std::string l;
    if (account < 0 || index < 0 || !toString(env, label, kMaxLabelBytes, true, l)) return moneroid::kInvalidInput;
    return moneroid::setSubaddressLabel(static_cast<uint32_t>(account), static_cast<uint32_t>(index), l);
}

// monero: URI (UTF-8) or null; status goes to status[0].
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativePaymentUri(JNIEnv* env, jclass, jint account, jint index,
                                                                    jlong amount, jbyteArray description,
                                                                    jbyteArray name, jintArray status) {
    if (status == nullptr || env->GetArrayLength(status) != 1) return nullptr;
    std::string d, n, uri;
    jint st = moneroid::kInvalidInput;
    jbyteArray out = nullptr;
    if (account >= 0 && index >= 0 && amount >= 0 && toString(env, description, kMaxLabelBytes, true, d) &&
        toString(env, name, kMaxLabelBytes, true, n)) {
        st = moneroid::paymentUri(static_cast<uint32_t>(account), static_cast<uint32_t>(index),
                                  static_cast<uint64_t>(amount), d, n, uri);
        if (st == moneroid::kOk) out = toJava(env, uri.data(), uri.size());
    }
    env->SetIntArrayRegion(status, 0, 1, &st);
    return out;
}

// History of one account: u64 walletHeight, u32 count, then per row: bytes txid, u8 flags
// (1 incoming, 2 pending, 4 failed, 8 coinbase, 16 unlocked), u64 amount, fee, height,
// timestamp, unlockTime, u32 account, u32 n + n * u32 subaddress, bytes paymentId,
// bytes note, u32 n + n * (bytes address, u64 amount). Mirrored in HistoryCodec.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeHistory(JNIEnv* env, jclass, jint account) {
    if (account < 0) return nullptr;
    std::vector<moneroid::TxInfo> list;
    uint64_t height = 0;
    if (moneroid::history(static_cast<uint32_t>(account), list, height) != moneroid::kOk) return nullptr;
    std::string b;
    putU64(b, height);
    putU32(b, static_cast<uint32_t>(list.size()));
    for (const auto& t : list) {
        putBytes(b, t.txid);
        b.push_back(static_cast<char>((t.incoming ? 1 : 0) | (t.pending ? 2 : 0) | (t.failed ? 4 : 0) |
                                      (t.coinbase ? 8 : 0) | (t.unlocked ? 16 : 0)));
        putU64(b, t.amount);
        putU64(b, t.fee);
        putU64(b, t.height);
        putU64(b, t.timestamp);
        putU64(b, t.unlockTime);
        putU32(b, t.account);
        putU32(b, static_cast<uint32_t>(t.subaddresses.size()));
        for (uint32_t s : t.subaddresses) putU32(b, s);
        putBytes(b, t.paymentId);
        putBytes(b, t.note);
        putU32(b, static_cast<uint32_t>(t.destinations.size()));
        for (const auto& d : t.destinations) {
            putBytes(b, d.first);
            putU64(b, d.second);
        }
    }
    return toJava(env, b.data(), b.size());
}

// ---- Send (v7)

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeMaxRecipients(JNIEnv*, jclass) {
    return static_cast<jint>(moneroid::maxRecipients());
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeAddressInfo(JNIEnv* env, jclass, jbyteArray address) {
    std::string a;
    if (!toString(env, address, kMaxAddressBytes, false, a)) return 0;
    return moneroid::addressInfo(a);
}

// Parsed monero: URI: bytes address, bytes paymentId, u64 amount, bytes description,
// bytes recipientName. Null if invalid.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeParseUri(JNIEnv* env, jclass, jbyteArray uri) {
    std::string u, address, pid, description, name;
    uint64_t amount = 0;
    if (!toString(env, uri, kMaxUriBytes, false, u)) return nullptr;
    if (!moneroid::parseUri(u, address, pid, amount, description, name)) return nullptr;
    std::string b;
    putBytes(b, address);
    putBytes(b, pid);
    putU64(b, amount);
    putBytes(b, description);
    putBytes(b, name);
    return toJava(env, b.data(), b.size());
}

// request: u32 n, then n * (bytes address, u64 amount), then u32 m + m * 32-byte output
// public key (coin control, v15; m = 0: wallet2 chooses). Reply: u32 status, u64 available,
// u64 needed, u32 count, then per transaction: bytes txid, u64 fee, u64 weight, u64 amount,
// u32 n + n * (bytes address, u64 amount). Mirrored in ProposalCodec.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeCreateTx(JNIEnv* env, jclass, jint account, jbyteArray request,
                                                                  jboolean sweepAll, jint priority) {
    std::string req;
    std::vector<moneroid::Destination> dests;
    moneroid::Proposal p;
    int32_t st = moneroid::kInvalidInput;
    if (account >= 0 && priority >= 0 && toBytes(env, request, kMaxSendRequestBytes, req)) {
        Reader r(req);
        uint32_t n = 0;
        bool ok = r.u32(n) && n >= 1 && n <= moneroid::maxRecipients();
        for (uint32_t i = 0; ok && i < n; ++i) {
            moneroid::Destination d;
            ok = r.bytes(d.address, kMaxAddressBytes) && d.address.find('\0') == std::string::npos && r.u64(d.amount);
            dests.push_back(std::move(d));
        }
        uint32_t m = 0;
        ok = ok && r.u32(m) && m <= kMaxInputs;
        std::vector<std::string> inputs;
        for (uint32_t i = 0; ok && i < m; ++i) {
            std::string key;
            ok = r.bytes(key, kOutputKeyBytes) && key.size() == kOutputKeyBytes;
            inputs.push_back(std::move(key));
        }
        if (ok && r.done()) {
            st = moneroid::createTx(static_cast<uint32_t>(account), dests, sweepAll == JNI_TRUE,
                                    static_cast<uint32_t>(priority), inputs, p);
        }
    }
    const std::string b = proposalBytes(st, p);
    return toJava(env, b.data(), b.size());
}

// Returns the status; out[0] = transactions sent.
JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeCommitTx(JNIEnv* env, jclass, jbyteArray pw, jbyteArray description,
                                                                  jintArray out) {
    if (out == nullptr || env->GetArrayLength(out) != 1) return moneroid::kInvalidInput;
    epee::wipeable_string p;
    std::string d;
    if (!toWipeable(env, pw, kMaxPasswordBytes, true, p) || !toString(env, description, kMaxNoteBytes, true, d)) {
        return moneroid::kInvalidInput;
    }
    uint32_t committed = 0;
    const jint st = moneroid::commitTx(p, d, committed);
    const jint c = static_cast<jint>(committed);
    env->SetIntArrayRegion(out, 0, 1, &c);
    return st;
}

JNIEXPORT void JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeDiscardTx(JNIEnv*, jclass) {
    moneroid::discardTx();
}

// Contacts: u32 count, then per row: bytes name, bytes address. Null if no wallet.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeContacts(JNIEnv* env, jclass) {
    std::vector<moneroid::Contact> list;
    if (moneroid::contacts(list) != moneroid::kOk) return nullptr;
    std::string b;
    putU32(b, static_cast<uint32_t>(list.size()));
    for (const auto& c : list) {
        putBytes(b, c.name);
        putBytes(b, c.address);
    }
    return toJava(env, b.data(), b.size());
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeAddContact(JNIEnv* env, jclass, jbyteArray address, jbyteArray name) {
    std::string a, n;
    if (!toString(env, address, kMaxAddressBytes, false, a) || !toString(env, name, kMaxLabelBytes, true, n))
        return moneroid::kInvalidInput;
    return moneroid::addContact(a, n);
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSetContact(JNIEnv* env, jclass, jint index, jbyteArray expected,
                                                                    jbyteArray address, jbyteArray name) {
    std::string e, a, n;
    if (index < 0 || !toString(env, expected, kMaxAddressBytes, false, e) ||
        !toString(env, address, kMaxAddressBytes, false, a) || !toString(env, name, kMaxLabelBytes, true, n))
        return moneroid::kInvalidInput;
    return moneroid::setContact(static_cast<uint32_t>(index), e, a, n);
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeDeleteContact(JNIEnv* env, jclass, jint index, jbyteArray expected) {
    std::string e;
    if (index < 0 || !toString(env, expected, kMaxAddressBytes, false, e)) return moneroid::kInvalidInput;
    return moneroid::deleteContact(static_cast<uint32_t>(index), e);
}

// ---- Secret replies: u32 status, bytes text, bytes error (the buffer is wiped
// after copying). Check replies: u32 status, u8 good, u64 received, u8 inPool,
// u64 confirmations, u64 total, u64 spent, u32 signatureType, u8 old, bytes error.

static jbyteArray secretReply(JNIEnv* env, jint st, const moneroid::Secret& s) {
    std::string b;
    putU32(b, static_cast<uint32_t>(st));
    putU32(b, static_cast<uint32_t>(s.text.size()));
    b.append(s.text.data(), s.text.size());
    putBytes(b, s.error);
    jbyteArray out = toJava(env, b.data(), b.size());
    memwipe(&b[0], b.size());
    return out;
}

static jbyteArray checkReply(JNIEnv* env, jint st, const moneroid::Check& c) {
    std::string b;
    putU32(b, static_cast<uint32_t>(st));
    b.push_back(c.good ? 1 : 0);
    putU64(b, c.received);
    b.push_back(c.inPool ? 1 : 0);
    putU64(b, c.confirmations);
    putU64(b, c.total);
    putU64(b, c.spent);
    putU32(b, c.signatureType);
    b.push_back(c.oldSignature ? 1 : 0);
    putBytes(b, c.error);
    return toJava(env, b.data(), b.size());
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeTxKey(JNIEnv* env, jclass, jbyteArray pw, jbyteArray txid) {
    epee::wipeable_string p;
    std::string t;
    moneroid::Secret s;
    jint st = moneroid::kInvalidInput;
    if (toWipeable(env, pw, kMaxPasswordBytes, true, p) && toString(env, txid, kMaxTxidBytes, false, t))
        st = moneroid::txKey(p, t, s);
    return secretReply(env, st, s);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeTxProof(JNIEnv* env, jclass, jbyteArray pw, jbyteArray txid,
                                                                 jbyteArray address, jbyteArray message) {
    epee::wipeable_string p;
    std::string t, a, m;
    moneroid::Secret s;
    jint st = moneroid::kInvalidInput;
    if (toWipeable(env, pw, kMaxPasswordBytes, true, p) && toString(env, txid, kMaxTxidBytes, false, t) &&
        toString(env, address, kMaxAddressBytes, false, a) && toString(env, message, kMaxProofMessageBytes, true, m))
        st = moneroid::txProof(p, t, a, m, s);
    return secretReply(env, st, s);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSpendProof(JNIEnv* env, jclass, jbyteArray pw, jbyteArray txid,
                                                                    jbyteArray message) {
    epee::wipeable_string p;
    std::string t, m;
    moneroid::Secret s;
    jint st = moneroid::kInvalidInput;
    if (toWipeable(env, pw, kMaxPasswordBytes, true, p) && toString(env, txid, kMaxTxidBytes, false, t) &&
        toString(env, message, kMaxProofMessageBytes, true, m))
        st = moneroid::spendProof(p, t, m, s);
    return secretReply(env, st, s);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeReserveProof(JNIEnv* env, jclass, jbyteArray pw, jboolean all,
                                                                      jint account, jlong amount, jbyteArray message) {
    epee::wipeable_string p;
    std::string m;
    moneroid::Secret s;
    jint st = moneroid::kInvalidInput;
    if (account >= 0 && amount >= 0 && toWipeable(env, pw, kMaxPasswordBytes, true, p) &&
        toString(env, message, kMaxProofMessageBytes, true, m))
        st = moneroid::reserveProof(p, all, static_cast<uint32_t>(account), static_cast<uint64_t>(amount), m, s);
    return secretReply(env, st, s);
}

// data: a pipe the app writes the message or file into; this call owns and closes it.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSignData(JNIEnv* env, jclass, jbyteArray pw, jint dataFd,
                                                                  jboolean viewKey) {
    epee::wipeable_string p;
    std::string d;
    moneroid::Secret s;
    const bool pwOk = toWipeable(env, pw, kMaxPasswordBytes, true, p);
    jint st = moneroid::readAll(dataFd, kMaxSignedDataBytes, d);
    if (st == moneroid::kOk) st = pwOk ? moneroid::signData(p, d, viewKey, s) : moneroid::kInvalidInput;
    return secretReply(env, st, s);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeKeys(JNIEnv* env, jclass, jbyteArray pw) {
    epee::wipeable_string p;
    moneroid::Secret s;
    jint st = toWipeable(env, pw, kMaxPasswordBytes, true, p) ? moneroid::keys(p, s) : moneroid::kInvalidInput;
    return secretReply(env, st, s);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSeedChecked(JNIEnv* env, jclass, jbyteArray pw,
                                                                     jbyteArray passphrase) {
    epee::wipeable_string p, pp;
    moneroid::Secret s;
    jint st = moneroid::kInvalidInput;
    if (toWipeable(env, pw, kMaxPasswordBytes, true, p) && toWipeable(env, passphrase, kMaxPasswordBytes, true, pp))
        st = moneroid::seedChecked(p, pp, s);
    return secretReply(env, st, s);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeCheckTxKey(JNIEnv* env, jclass, jbyteArray txid, jbyteArray key,
                                                                    jbyteArray address) {
    std::string t, k, a;
    moneroid::Check c;
    jint st = moneroid::kInvalidInput;
    if (toString(env, txid, kMaxTxidBytes, false, t) && toString(env, key, kMaxTxKeyBytes, false, k) &&
        toString(env, address, kMaxAddressBytes, false, a))
        st = moneroid::checkTxKey(t, k, a, c);
    return checkReply(env, st, c);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeCheckTxProof(JNIEnv* env, jclass, jbyteArray txid,
                                                                      jbyteArray address, jbyteArray message,
                                                                      jbyteArray signature) {
    std::string t, a, m, sig;
    moneroid::Check c;
    jint st = moneroid::kInvalidInput;
    if (toString(env, txid, kMaxTxidBytes, false, t) && toString(env, address, kMaxAddressBytes, false, a) &&
        toString(env, message, kMaxProofMessageBytes, true, m) && toString(env, signature, kMaxProofBytes, false, sig))
        st = moneroid::checkTxProof(t, a, m, sig, c);
    return checkReply(env, st, c);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeCheckSpendProof(JNIEnv* env, jclass, jbyteArray txid,
                                                                         jbyteArray message, jbyteArray signature) {
    std::string t, m, sig;
    moneroid::Check c;
    jint st = moneroid::kInvalidInput;
    if (toString(env, txid, kMaxTxidBytes, false, t) && toString(env, message, kMaxProofMessageBytes, true, m) &&
        toString(env, signature, kMaxProofBytes, false, sig))
        st = moneroid::checkSpendProof(t, m, sig, c);
    return checkReply(env, st, c);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeCheckReserveProof(JNIEnv* env, jclass, jbyteArray address,
                                                                           jbyteArray message, jbyteArray signature) {
    std::string a, m, sig;
    moneroid::Check c;
    jint st = moneroid::kInvalidInput;
    if (toString(env, address, kMaxAddressBytes, false, a) && toString(env, message, kMaxProofMessageBytes, true, m) &&
        toString(env, signature, kMaxProofBytes, false, sig))
        st = moneroid::checkReserveProof(a, m, sig, c);
    return checkReply(env, st, c);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeVerifyData(JNIEnv* env, jclass, jint dataFd, jbyteArray address,
                                                                    jbyteArray signature) {
    std::string d, a, sig;
    moneroid::Check c;
    const bool ok = toString(env, address, kMaxAddressBytes, false, a) &&
                    toString(env, signature, kMaxProofBytes, false, sig);
    jint st = moneroid::readAll(dataFd, kMaxSignedDataBytes, d);
    if (st == moneroid::kOk) st = ok ? moneroid::verifyData(d, a, sig, c) : moneroid::kInvalidInput;
    return checkReply(env, st, c);
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeChangePassword(JNIEnv* env, jclass, jbyteArray oldPw,
                                                                        jbyteArray newPw) {
    epee::wipeable_string o, n;
    if (!toWipeable(env, oldPw, kMaxPasswordBytes, true, o) || !toWipeable(env, newPw, kMaxPasswordBytes, true, n))
        return moneroid::kInvalidInput;
    return moneroid::changePassword(o, n);
}

// u32 status, u8 watchOnly, u8 deterministic, u64 restoreHeight, bytes address,
// u8 missingKeyImages (v12).
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeDetails(JNIEnv* env, jclass) {
    moneroid::Details d;
    const jint st = moneroid::details(d);
    std::string b;
    putU32(b, static_cast<uint32_t>(st));
    b.push_back(d.watchOnly ? 1 : 0);
    b.push_back(d.deterministic ? 1 : 0);
    putU64(b, d.restoreHeight);
    putBytes(b, d.address);
    b.push_back(d.missingKeyImages ? 1 : 0);
    return toJava(env, b.data(), b.size());
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeRescan(JNIEnv*, jclass, jboolean setHeight, jlong height) {
    if (height < 0) return moneroid::kInvalidInput;
    return moneroid::rescan(setHeight, static_cast<uint64_t>(height));
}

JNIEXPORT jlong JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeWalletHeight(JNIEnv*, jclass) {
    return static_cast<jlong>(moneroid::walletHeight());
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSetTxNote(JNIEnv* env, jclass, jbyteArray txid, jbyteArray note) {
    std::string id, n;
    if (!toString(env, txid, kMaxTxidBytes, false, id) || !toString(env, note, kMaxNoteBytes, true, n)) {
        return moneroid::kInvalidInput;
    }
    return moneroid::setTxNote(id, n);
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeAddAccount(JNIEnv* env, jclass, jbyteArray label) {
    std::string l;
    if (!toString(env, label, kMaxLabelBytes, true, l)) return moneroid::kInvalidInput;
    return moneroid::addAccount(l);
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSetAccountLabel(JNIEnv* env, jclass, jint index,
                                                                         jbyteArray label) {
    std::string l;
    if (index < 0 || !toString(env, label, kMaxLabelBytes, true, l)) return moneroid::kInvalidInput;
    return moneroid::setAccountLabel(static_cast<uint32_t>(index), l);
}

JNIEXPORT void JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeCloseWallet(JNIEnv*, jclass) {
    moneroid::closeWallet();
}

// transport: a NativeTransport. Returns false on null or a JNI failure.
JNIEXPORT jboolean JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeAttachTransport(JNIEnv* env, jclass, jobject transport) {
    if (transport == nullptr) return JNI_FALSE;
    try {
        moneroid::setTransport(moneroid::makeJniGatewayTransport(env, transport));
        return JNI_TRUE;
    } catch (...) {
        return JNI_FALSE;
    }
}

// Returns [status, walletHeight, daemonHeight, blocksFetched].
JNIEXPORT jlongArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeRefresh(JNIEnv* env, jclass, jint maxBlocks) {
    moneroid::SyncInfo info;
    const moneroid::WalletStatus st = maxBlocks > 0
        ? moneroid::refresh(static_cast<uint64_t>(maxBlocks), info)
        : moneroid::kInvalidInput;
    const jlong v[4] = {st, static_cast<jlong>(info.walletHeight), static_cast<jlong>(info.daemonHeight),
                        static_cast<jlong>(info.blocksFetched)};
    jlongArray out = env->NewLongArray(4);
    if (out != nullptr) env->SetLongArrayRegion(out, 0, 4, v);
    return out;
}

JNIEXPORT void JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeStopRefresh(JNIEnv*, jclass) {
    moneroid::stopRefresh();
}

JNIEXPORT void JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSetTrustedDaemon(JNIEnv*, jclass, jboolean trusted) {
    moneroid::setTrustedDaemon(trusted == JNI_TRUE);
}

// ---- Offline signing

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeRestoreViewOnly(JNIEnv* env, jclass, jbyteArray pw, jint nettype,
                                                                        jbyteArray address, jbyteArray viewKey, jlong height) {
    epee::wipeable_string p, vk;
    std::string a;
    if (height < 0 || !toWipeable(env, pw, kMaxPasswordBytes, true, p) ||
        !toString(env, address, kMaxAddressBytes, false, a) || !toWipeable(env, viewKey, 64, false, vk))
        return moneroid::kInvalidInput;
    return moneroid::restoreViewOnly(nettype, p, a, vk, static_cast<uint64_t>(height));
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeRestoreFromKeys(JNIEnv* env, jclass, jbyteArray pw, jint nettype,
                                                                        jbyteArray address, jbyteArray viewKey,
                                                                        jbyteArray spendKey, jlong height) {
    epee::wipeable_string p, vk, sk;
    std::string a;
    if (height < 0 || !toWipeable(env, pw, kMaxPasswordBytes, true, p) ||
        !toString(env, address, kMaxAddressBytes, false, a) || !toWipeable(env, viewKey, 64, false, vk) ||
        !toWipeable(env, spendKey, 64, false, sk))
        return moneroid::kInvalidInput;
    return moneroid::restoreFromKeys(nettype, p, a, vk, sk, static_cast<uint64_t>(height));
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeExportOutputs(JNIEnv* env, jclass, jint fd) {
    moneroid::ColdResult r;
    const jint st = moneroid::exportOutputs(fd, r);
    return coldReply(env, st, r);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeImportOutputs(JNIEnv* env, jclass, jint fd) {
    moneroid::ColdResult r;
    std::string d;
    jint st = moneroid::readAll(fd, moneroid::kMaxColdFileBytes, d);
    if (st == moneroid::kOk) st = moneroid::importOutputs(d, r);
    return coldReply(env, st, r);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeExportKeyImages(JNIEnv* env, jclass, jint fd) {
    moneroid::ColdResult r;
    const jint st = moneroid::exportKeyImages(fd, r);
    return coldReply(env, st, r);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeImportKeyImages(JNIEnv* env, jclass, jint fd) {
    moneroid::ColdResult r;
    std::string d;
    jint st = moneroid::readAll(fd, moneroid::kMaxColdFileBytes, d);
    if (st == moneroid::kOk) st = moneroid::importKeyImages(d, r);
    return coldReply(env, st, r);
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeExportUnsignedTx(JNIEnv* env, jclass, jbyteArray pw, jint fd) {
    epee::wipeable_string p;
    if (!toWipeable(env, pw, kMaxPasswordBytes, true, p)) {
        if (fd >= 0) close(fd);
        return moneroid::kInvalidInput;
    }
    return moneroid::exportUnsignedTx(p, fd);
}

// u32 status, u32 txCount, u64 amountIn, u64 fee, u64 change, u32 minRing, u32 dummyOutputs,
// u64 outputsToImport, u32 n + n * (bytes address, u64 amount), bytes changeAddress,
// bytes paymentId, bytes error. Mirrored in ColdCodec.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeLoadUnsignedTx(JNIEnv* env, jclass, jint fd) {
    moneroid::UnsignedSummary u;
    std::string d;
    jint st = moneroid::readAll(fd, moneroid::kMaxColdFileBytes, d);
    if (st == moneroid::kOk) st = moneroid::loadUnsignedTx(d, u);
    const std::string b = summaryBytes(st, u);
    return toJava(env, b.data(), b.size());
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSignUnsignedTx(JNIEnv* env, jclass, jbyteArray pw, jint fd) {
    epee::wipeable_string p;
    moneroid::ColdResult r;
    jint st;
    if (!toWipeable(env, pw, kMaxPasswordBytes, true, p)) {
        if (fd >= 0) close(fd);
        st = moneroid::kInvalidInput;
    } else {
        st = moneroid::signUnsignedTx(p, fd, r);
    }
    return coldReply(env, st, r);
}

JNIEXPORT void JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeDiscardUnsignedTx(JNIEnv*, jclass) {
    moneroid::discardUnsignedTx();
}

// u32 status, bytes error, bytes proposal (nativeCreateTx's reply). Mirrored in ColdCodec.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeLoadSignedTx(JNIEnv* env, jclass, jint fd) {
    moneroid::Proposal pr;
    std::string d, error;
    jint st = moneroid::readAll(fd, moneroid::kMaxColdFileBytes, d);
    if (st == moneroid::kOk) st = moneroid::loadSignedTx(d, pr, error);
    std::string b;
    putU32(b, static_cast<uint32_t>(st));
    putBytes(b, error);
    putBytes(b, proposalBytes(st, pr));
    return toJava(env, b.data(), b.size());
}

// ---- Multisig

// Key-exchange messages and multisig seeds grow with the group (binomial in N and M: an 8-of-16
// seed is ~400 KB of hex); Binder caps a call near 1 MB, so this is the practical ceiling.
constexpr jsize kMaxMultisigText = 900 * 1024;

// u8 enabled, u8 multisig, u8 ready, u8 canSetup, u8 partialKeyImages, u32 threshold, u32 total,
// u32 roundsPassed, u32 roundsRequired. Status first. Mirrored in MultisigCodec.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeMultisigInfo(JNIEnv* env, jclass) {
    moneroid::MultisigInfo m;
    const jint st = moneroid::multisigInfo(m);
    std::string b;
    putU32(b, static_cast<uint32_t>(st));
    for (bool f : {m.enabled, m.multisig, m.ready, m.canSetup, m.partialKeyImages, m.setupMessageKept}) b.push_back(f ? 1 : 0);
    putU32(b, m.threshold);
    putU32(b, m.total);
    putU32(b, m.roundsPassed);
    putU32(b, m.roundsRequired);
    return toJava(env, b.data(), b.size());
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeClearMultisigKexMessage(JNIEnv*, jclass) {
    return moneroid::clearMultisigKexMessage();
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSetMultisigEnabled(JNIEnv* env, jclass, jbyteArray pw,
                                                                           jboolean enabled) {
    epee::wipeable_string p;
    if (!toWipeable(env, pw, kMaxPasswordBytes, true, p)) return moneroid::kInvalidInput;
    return moneroid::setMultisigEnabled(p, enabled);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeMultisigKexMessage(JNIEnv* env, jclass, jbyteArray pw) {
    epee::wipeable_string p;
    moneroid::Secret s;
    const jint st = toWipeable(env, pw, kMaxPasswordBytes, true, p) ? moneroid::multisigKexMessage(p, s)
                                                                     : moneroid::kInvalidInput;
    return secretReply(env, st, s);
}

// round 1: threshold >= 2 (make_multisig); later rounds: threshold 0 (exchange_multisig_keys).
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeMultisigRound(JNIEnv* env, jclass, jbyteArray pw,
                                                                      jint threshold, jbyteArray messages) {
    epee::wipeable_string p;
    std::string list;
    std::vector<std::string> msgs;
    moneroid::Secret s;
    jint st = moneroid::kInvalidInput;
    if (threshold >= 0 && toWipeable(env, pw, kMaxPasswordBytes, true, p) &&
        toBytes(env, messages, kMaxMultisigText, list) && parseList(list, 15, kMaxMultisigText, msgs) &&
        std::none_of(msgs.begin(), msgs.end(), [](const std::string& m) { return m.find('\0') != std::string::npos; })) {
        st = threshold == 0 ? moneroid::exchangeMultisigKeys(p, msgs, s)
                            : moneroid::makeMultisig(p, static_cast<uint32_t>(threshold), msgs, s);
    }
    return secretReply(env, st, s);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeExportMultisigInfo(JNIEnv* env, jclass, jint fd) {
    moneroid::ColdResult r;
    const jint st = moneroid::exportMultisigInfo(fd, r);
    return coldReply(env, st, r);
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeImportMultisigInfo(JNIEnv* env, jclass, jint fd) {
    moneroid::ColdResult r;
    std::string d;
    std::vector<std::string> files;
    jint st = moneroid::readAll(fd, moneroid::kMaxColdFileBytes, d);
    if (st == moneroid::kOk && !parseList(d, 15, static_cast<uint32_t>(moneroid::kMaxColdFileBytes), files))
        st = moneroid::kInvalidInput;
    if (st == moneroid::kOk) st = moneroid::importMultisigInfo(files, r);
    return coldReply(env, st, r);
}

// u32 status, u32 signers, u32 threshold, u8 signedByMe, bytes summary (nativeLoadUnsignedTx's reply).
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeLoadMultisigTx(JNIEnv* env, jclass, jint fd) {
    moneroid::MultisigTxSummary m;
    std::string d;
    jint st = moneroid::readAll(fd, moneroid::kMaxColdFileBytes, d);
    if (st == moneroid::kOk) st = moneroid::loadMultisigTx(d, m);
    std::string b;
    putU32(b, static_cast<uint32_t>(st));
    putU32(b, m.signers);
    putU32(b, m.threshold);
    b.push_back(m.signedByMe ? 1 : 0);
    putBytes(b, summaryBytes(st, m.summary));
    return toJava(env, b.data(), b.size());
}

JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeSignMultisigTx(JNIEnv* env, jclass, jbyteArray pw, jint fd) {
    epee::wipeable_string p;
    moneroid::ColdResult r;
    jint st;
    if (!toWipeable(env, pw, kMaxPasswordBytes, true, p)) {
        if (fd >= 0) close(fd);
        st = moneroid::kInvalidInput;
    } else {
        st = moneroid::signMultisigTx(p, fd, r);
    }
    return coldReply(env, st, r);
}

// As nativeLoadSignedTx: u32 status, bytes error, bytes proposal.
JNIEXPORT jbyteArray JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeMultisigTxToProposal(JNIEnv* env, jclass) {
    moneroid::Proposal pr;
    std::string error;
    const jint st = moneroid::multisigTxToProposal(pr, error);
    std::string b;
    putU32(b, static_cast<uint32_t>(st));
    putBytes(b, error);
    putBytes(b, proposalBytes(st, pr));
    return toJava(env, b.data(), b.size());
}

JNIEXPORT void JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeDiscardMultisigTx(JNIEnv*, jclass) {
    moneroid::discardMultisigTx();
}

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeRestoreMultisig(JNIEnv* env, jclass, jbyteArray pw, jint nettype,
                                                                        jbyteArray seed, jbyteArray passphrase,
                                                                        jlong height) {
    epee::wipeable_string p, sd, pp;
    if (height < 0 || !toWipeable(env, pw, kMaxPasswordBytes, true, p) || !toWipeable(env, seed, kMaxMultisigText, false, sd) ||
        !toWipeable(env, passphrase, kMaxPasswordBytes, true, pp))
        return moneroid::kInvalidInput;
    return moneroid::restoreMultisig(nettype, p, sd, pp, static_cast<uint64_t>(height));
}

}  // extern "C"
