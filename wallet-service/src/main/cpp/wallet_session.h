#pragma once
// The one open wallet of the isolated process. wallet2 never touches files here: it is
// created, restored, loaded and saved through memory buffers (empty path = buffer mode,
// see docs/ARCHITECTURE.md "Files and wallet storage"). The app moves the buffers in and
// out through pipes it creates.
#include <cstdint>
#include <initializer_list>
#include <memory>
#include <string>
#include <vector>

#include "gateway_transport.h"
#include "wipeable_string.h"

namespace moneroid {

// Mirrored in WalletCodes.kt.
enum WalletStatus : int32_t {
    kOk = 0,
    kWrongPassword = 1,
    kInvalidSeed = 2,
    kInvalidInput = 3,
    kNoWallet = 4,
    kAlreadyOpen = 5,
    kCorrupt = 6,      // keys/cache buffer could not be parsed
    kTooLarge = 7,     // buffer over the cap
    kIoError = 8,      // pipe read/write failed
    kInternal = 9,
    kNetwork = 10,     // the node could not be reached or gave a bad answer
    // v7: send
    kNotEnoughMoney = 11,     // balance (all, locked included) too low for amount + fee
    kNotEnoughUnlocked = 12,  // enough in total, but not enough unlocked yet
    kTxRejected = 13,         // the node refused the transaction
    kTxNotPossible = 14,      // no way to build it: too big, too few outputs to mix, …
    kNoProposal = 15,         // commit without a pending proposal
    kProofFailed = 16,        // wallet2 refused to make or check a proof; Secret/Check error says why
    kNotFound = 17,           // no such transaction, or no transaction key stored for it
    kKeyMismatch = 18,        // view-only restore: the view key doesn't belong to the address
    kNeedsTrusted = 19,       // key image import without a trusted node (as upstream CLI/GUI)
    kFileRejected = 20,       // wallet2 refused an offline-signing file; ColdResult error says why
    kWrongWalletType = 21,    // needs a full wallet, or a view-only one
    kMultisigDisabled = 22,   // multisig not enabled for this wallet (upstream's experimental switch)
    kMultisigSyncNeeded = 23, // wallet2 multisig_export_needed / import_needed: exchange sync info first
};

struct SyncInfo {
    uint64_t walletHeight = 0;  // wallet2's blockchain size (blocks scanned or hashed)
    uint64_t daemonHeight = 0;  // the node's height; 0 if unknown
    uint64_t blocksFetched = 0;
};

struct AccountInfo {
    uint32_t index = 0;
    std::string label;
    std::string address;  // subaddress {index, 0}
    uint64_t balance = 0;
    uint64_t unlocked = 0;
};

struct SubaddressInfo {
    uint32_t index = 0;
    std::string label;
    std::string address;
    bool used = false;  // has received an output (confirmed or in the pool)
};

// One history row, as upstream wallet_api's TransactionHistoryImpl::refresh() builds it
// (src/wallet/api/transaction_history.cpp). An incoming transaction paying several of our
// subaddresses gives one row per subaddress; the service merges them. Unlike upstream, a payment
// to our own subaddress in the same account also gets an incoming row (wallet_accounts.cpp).
struct TxInfo {
    std::string txid;       // hex
    bool incoming = false;
    bool pending = false;   // in the pool (incoming) or not yet mined (outgoing)
    bool failed = false;    // outgoing, rejected
    bool coinbase = false;
    bool unlocked = false;  // wallet2::is_transfer_unlocked (block locks); see history()
    uint64_t amount = 0;    // outgoing: without change and fee
    uint64_t fee = 0;       // outgoing only
    uint64_t height = 0;    // block height; 0 while pending
    uint64_t timestamp = 0;
    uint64_t unlockTime = 0;  // incoming; 0 = standard
    uint32_t account = 0;
    std::vector<uint32_t> subaddresses;  // minor indices
    std::string paymentId;  // hex, empty if none
    std::string note;       // wallet2 tx note
    std::vector<std::pair<std::string, uint64_t>> destinations;  // outgoing: known only if this wallet sent it
};

// Send (v7).
struct Destination {
    std::string address;
    uint64_t amount = 0;
};

struct ProposedTx {
    std::string txid;  // hex
    uint64_t fee = 0;
    uint64_t weight = 0;  // what the fee is charged on
    uint64_t amount = 0;  // to recipients, without change and fee
    std::vector<Destination> destinations;
};

// Coin control (v15): one unspent output of an account, as wallet2's transfer_details.
struct OutputInfo {
    std::string publicKey;  // 32 raw bytes: identifies the output in createTx's inputs
    std::string txid;       // hex
    uint64_t amount = 0;
    uint64_t height = 0;
    uint32_t subaddress = 0;  // minor index
    bool unlocked = false;
    bool frozen = false;  // frozen in the wallet file (CLI freeze): never spent
};

// What createTx reports. available/needed are set for kNotEnoughMoney/kNotEnoughUnlocked.
struct Proposal {
    std::vector<ProposedTx> txs;
    uint64_t available = 0;
    uint64_t needed = 0;
};

// Caps for buffers coming through pipes. A keys file is a few KB; the cache grows with
// history: 32 bytes for every block since the first payment, 120 MiB for the whole chain.
constexpr uint64_t kMaxKeysBytes = 1ull * 1024 * 1024;
constexpr uint64_t kMaxCacheBytes = 256ull * 1024 * 1024;

// All functions are thread-safe (one lock) and never throw.
WalletStatus createWallet(int nettype, const epee::wipeable_string& password, const std::string& language);
// passphrase: optional seed passphrase ("seed offset", as Monero GUI/CLI); empty = none.
WalletStatus restoreWallet(int nettype, const epee::wipeable_string& password,
                           const epee::wipeable_string& seed, const epee::wipeable_string& passphrase,
                           uint64_t restoreHeight);
// Takes ownership of both fds and closes them. cacheFd may be -1 (no cache yet).
WalletStatus openWallet(int nettype, const epee::wipeable_string& password, int keysFd, int cacheFd);
// Writes "u32 keys length (big-endian) | keys | cache" into a pipe, keys and cache in the
// standard wallet2 formats (what store_to() writes). Takes ownership of fd and closes it.
WalletStatus saveWallet(int fd);
// Seed words of the open wallet, after checking the password. Empty on failure. With a
// passphrase the words are the encrypted seed (wallet2::get_seed), restorable only with
// the same passphrase.
WalletStatus seed(const epee::wipeable_string& password, const epee::wipeable_string& passphrase,
                  epee::wipeable_string& out);
WalletStatus accounts(std::vector<AccountInfo>& out);
WalletStatus addAccount(const std::string& label);
WalletStatus setAccountLabel(uint32_t index, const std::string& label);
WalletStatus primaryAddress(std::string& out);
// Receive.
WalletStatus subaddresses(uint32_t account, std::vector<SubaddressInfo>& out);
WalletStatus addSubaddress(uint32_t account, const std::string& label);
WalletStatus setSubaddressLabel(uint32_t account, uint32_t index, const std::string& label);
// monero: URI for subaddress {account, index} (wallet2::make_uri). amount 0 = none.
WalletStatus paymentUri(uint32_t account, uint32_t index, uint64_t amount, const std::string& description,
                        const std::string& recipientName, std::string& out);
// History of one account, in wallet2's order. walletHeight: wallet2's blockchain size.
// Network: only for an incoming transfer with a time-based unlock time, while connected
// (wallet2 asks the node for its time; offline it uses the phone's clock).
WalletStatus history(uint32_t account, std::vector<TxInfo>& out, uint64_t& walletHeight);
// txid: 64 hex digits. An empty note removes it.
WalletStatus setTxNote(const std::string& txid, const std::string& note);
// ---- Send (v7). Port of wallet_api createTransactionMultDest / PendingTransaction::commit.
// BULLETPROOF_MAX_OUTPUTS - 1: one output is kept for change (docs/UI.md "Send rules").
uint32_t maxRecipients();
// Bit 0 valid for this wallet's network, bit 1 subaddress, bit 2 integrated. 0 if invalid.
int32_t addressInfo(const std::string& address);
// wallet2::parse_uri. False if it isn't a valid monero: URI for this network.
bool parseUri(const std::string& uri, std::string& address, std::string& paymentId, uint64_t& amount,
              std::string& description, std::string& recipientName);
// Builds and keeps (unsent) the transactions paying dests from account. sweepAll: the
// account's whole unlocked balance to the single destination (amount ignored).
// priority: 0 = auto (wallet2::adjust_priority), 1..4. Replaces any earlier proposal.
// inputs: output public keys (32 raw bytes) of this account the transactions may spend;
// empty = wallet2 chooses. With sweepAll, exactly these outputs are swept.
// Network: asks the node for decoy outputs and the fee.
WalletStatus createTx(uint32_t account, const std::vector<Destination>& dests, bool sweepAll, uint32_t priority,
                      const std::vector<std::string>& inputs, Proposal& out);
// The account's unspent outputs, in wallet2's order (coin control). Network: only for an
// output with a time-based unlock time, while connected (as history).
WalletStatus outputs(uint32_t account, std::vector<OutputInfo>& out);
// Relays the kept proposal's transactions in order; committed: how many went out. The
// proposal is dropped either way. description: tx note for each sent transaction.
// Checks the wallet password first (always asked before sending);
// a wrong one returns kWrongPassword and keeps the proposal.
WalletStatus commitTx(const epee::wipeable_string& password, const std::string& description, uint32_t& committed);
void discardTx();

// ---- Contacts: wallet2's address book, as in Monero GUI. The name is the row's
// description; integrated addresses keep their short payment ID (wallet_api address_book.cpp).
constexpr uint32_t kMaxContacts = 1000;
struct Contact {
    std::string name;
    std::string address;
};
WalletStatus contacts(std::vector<Contact>& out);
// kTooLarge past kMaxContacts; kInvalidInput for an address of another network.
WalletStatus addContact(const std::string& address, const std::string& name);
// Row index plus the address the app showed, so a list changed meanwhile can't hit the wrong row.
WalletStatus setContact(uint32_t index, const std::string& expectedAddress, const std::string& address,
                        const std::string& name);
WalletStatus deleteContact(uint32_t index, const std::string& expectedAddress);

// wallet2::get_blockchain_current_height(); 0 when no wallet is open.
uint64_t walletHeight();

// ---- Proofs, signing, keys, wallet settings. Every function that reveals a secret
// or signs takes the wallet password and checks it first.
struct Secret {
    epee::wipeable_string text;
    std::string error;  // wallet2's message, English, for kProofFailed
};
struct Check {
    bool good = false;
    uint64_t received = 0;
    bool inPool = false;
    uint64_t confirmations = 0;
    uint64_t total = 0;
    uint64_t spent = 0;
    uint32_t signatureType = 0;  // 1 spend key, 2 view key
    bool oldSignature = false;
    std::string error;
};
// Port of wallet_api WalletImpl::getTxKey: tx key hex, then any additional keys.
WalletStatus txKey(const epee::wipeable_string& password, const std::string& txid, Secret& out);
WalletStatus txProof(const epee::wipeable_string& password, const std::string& txid, const std::string& address,
                     const std::string& message, Secret& out);
WalletStatus spendProof(const epee::wipeable_string& password, const std::string& txid, const std::string& message,
                        Secret& out);
// all: the whole wallet; otherwise at least amount from account.
WalletStatus reserveProof(const epee::wipeable_string& password, bool all, uint32_t account, uint64_t amount,
                          const std::string& message, Secret& out);
// Signs with the primary address (as Monero GUI), spend key or view key.
WalletStatus signData(const epee::wipeable_string& password, const std::string& data, bool viewKey, Secret& out);
// Lines: primary address, secret view key, public view key, secret spend key (empty for
// view-only), public spend key.
WalletStatus keys(const epee::wipeable_string& password, Secret& out);
WalletStatus seedChecked(const epee::wipeable_string& password, const epee::wipeable_string& passphrase, Secret& out);

WalletStatus checkTxKey(const std::string& txid, const std::string& key, const std::string& address, Check& out);
WalletStatus checkTxProof(const std::string& txid, const std::string& address, const std::string& message,
                          const std::string& signature, Check& out);
WalletStatus checkSpendProof(const std::string& txid, const std::string& message, const std::string& signature,
                             Check& out);
WalletStatus checkReserveProof(const std::string& address, const std::string& message, const std::string& signature,
                               Check& out);
WalletStatus verifyData(const std::string& data, const std::string& address, const std::string& signature, Check& out);

// The new password takes effect at the next save (the app saves right after).
WalletStatus changePassword(const epee::wipeable_string& oldPassword, const epee::wipeable_string& newPassword);
struct Details {
    bool watchOnly = false;
    bool deterministic = false;
    uint64_t restoreHeight = 0;
    std::string address;
    // wallet2::has_unknown_key_images: a view-only wallet whose spends are not known yet
    // (simplewallet's "import_key_images needed" hint).
    bool missingKeyImages = false;
};
WalletStatus details(Details& out);
// Soft rescan from the restore height (wallet2 rescan_blockchain(false, false), as
// wallet_api does); the app's sync then scans again. Optionally sets a new restore height.
WalletStatus rescan(bool setHeight, uint64_t height);
// ---- Offline signing. Files in wallet2's own formats, so Monero GUI/CLI can read
// them: outputs (export_outputs_to_str), key images ("Monero key image export\003", as
// wallet2::export_key_images(filename)), unsigned and signed tx sets. All of them are
// encrypted by wallet2 with a key derived from the secret view key.
constexpr uint64_t kMaxColdFileBytes = 16ull * 1024 * 1024;

// View-only wallet from a standard (not sub-) address and its secret view key (64 hex), as
// WalletImpl::recoverFromKeysWithPassword (wallet/api/wallet.cpp).
WalletStatus restoreFromKeys(int nettype, const epee::wipeable_string& password, const std::string& address,
                             const epee::wipeable_string& viewKey, const epee::wipeable_string& spendKey,
                             uint64_t restoreHeight);
WalletStatus restoreViewOnly(int nettype, const epee::wipeable_string& password, const std::string& address,
                             const epee::wipeable_string& viewKey, uint64_t restoreHeight);
struct ColdResult {
    uint64_t a = 0, b = 0, c = 0;    // per call, see below
    std::vector<std::string> txids;  // signUnsignedTx
    std::string error;               // wallet2's message for kFileRejected
};
// All outputs (all = true, so a fresh offline wallet takes them). Writes into fd and closes it.
WalletStatus exportOutputs(int fd, ColdResult& out);
// Full wallet. a = outputs imported.
WalletStatus importOutputs(const std::string& data, ColdResult& out);
// Full wallet; all key images. a = key images written. Writes into fd and closes it.
WalletStatus exportKeyImages(int fd, ColdResult& out);
// Needs a trusted node (kNeedsTrusted otherwise): wallet2 asks it which are spent.
// a = height of the last spent output, b = spent, c = unspent (atomic units).
WalletStatus importKeyImages(const std::string& data, ColdResult& out);
// View-only wallet: writes the kept proposal (createTx) as an unsigned tx set into fd,
// after checking the password; the proposal is dropped either way.
WalletStatus exportUnsignedTx(const epee::wipeable_string& password, int fd);
// What an unsigned tx set does, as simplewallet accept_loaded_tx shows it before signing.
struct UnsignedSummary {
    uint32_t txCount = 0;
    uint64_t amountIn = 0, fee = 0, change = 0;
    uint32_t minRing = 0, dummyOutputs = 0;
    uint64_t outputsToImport = 0;
    std::vector<Destination> destinations;  // without change, merged per address
    std::string changeAddress;              // empty if no change
    std::string paymentId;                  // hex of the encrypted ID, empty if none or dummy
    std::string error;
};
// Full wallet: parses and keeps the set for signUnsignedTx. Refuses a set whose change
// doesn't go back to this wallet.
WalletStatus loadUnsignedTx(const std::string& data, UnsignedSummary& out);
// Signs the kept set after checking the password; writes the signed set into fd. Dropped after.
WalletStatus signUnsignedTx(const epee::wipeable_string& password, int fd, ColdResult& out);
// Parses a signed tx set into the kept proposal; commitTx then relays it.
WalletStatus loadSignedTx(const std::string& data, Proposal& out, std::string& error);
void discardUnsignedTx();

// ---- Multisig. Upstream gates it behind enable-multisig-experimental (simplewallet.cpp
// CHECK_MULTISIG_ENABLED); here the same flag, stored in the keys file, is a per-wallet opt-in.

struct MultisigInfo {
    bool enabled = false;
    bool multisig = false;
    bool ready = false;
    bool canSetup = false;          // full wallet, never used (as simplewallet prepare_multisig)
    bool partialKeyImages = false;  // has_multisig_partial_key_images: exchange sync info
    bool setupMessageKept = false;  // the last setup message is still stored (ready wallets)
    uint32_t threshold = 0, total = 0, roundsPassed = 0, roundsRequired = 0;
};
WalletStatus multisigInfo(MultisigInfo& out);
WalletStatus clearMultisigKexMessage();
WalletStatus setMultisigEnabled(const epee::wipeable_string& password, bool enabled);
// The key-exchange message to share now: get_multisig_first_kex_msg before make_multisig, then the
// one the last round returned (kept in the wallet's attributes). Holds key material for the group.
WalletStatus multisigKexMessage(const epee::wipeable_string& password, Secret& out);
// Round 1 (make_multisig) with the other members' first messages; later rounds
// (exchange_multisig_keys). out.text is the next message, empty once ready.
WalletStatus makeMultisig(const epee::wipeable_string& password, uint32_t threshold,
                          const std::vector<std::string>& messages, Secret& out);
WalletStatus exchangeMultisigKeys(const epee::wipeable_string& password, const std::vector<std::string>& messages,
                                  Secret& out);
// Sync info: export_multisig into fd; import_multisig from the others' files (offline, without
// refresh: wallet2 rewinds to the oldest affected output and the next sync rescans from there).
WalletStatus exportMultisigInfo(int fd, ColdResult& out);
WalletStatus importMultisigInfo(const std::vector<std::string>& files, ColdResult& out);
// A transaction set to co-sign: the summary of accept_loaded_tx plus who has signed.
struct MultisigTxSummary {
    UnsignedSummary summary;
    uint32_t signers = 0, threshold = 0;
    bool signedByMe = false;
};
WalletStatus loadMultisigTx(const std::string& data, MultisigTxSummary& out);
// sign_multisig_tx on the loaded set, written into fd; out.txids is set once fully signed.
WalletStatus signMultisigTx(const epee::wipeable_string& password, int fd, ColdResult& out);
// A fully signed loaded set becomes the proposal commitTx relays.
WalletStatus multisigTxToProposal(Proposal& out, std::string& error);
void discardMultisigTx();
// From the multisig seed (hex, get_multisig_seed), optionally encrypted with a passphrase.
WalletStatus restoreMultisig(int nettype, const epee::wipeable_string& password, const epee::wipeable_string& seedHex,
                             const epee::wipeable_string& passphrase, uint64_t restoreHeight);

// Stops any refresh, then closes and wipes the wallet.
void closeWallet();
bool isOpen();

// wallet2's only route to the node (the app's gateway over JNI). Set once by the app.
void setTransport(std::shared_ptr<GatewayTransport> transport);
// One step of sync: at most about maxBlocks blocks (one or more getblocks.bin pulls), then
// returns, so other calls get the lock in between. Holds the wallet lock meanwhile.
WalletStatus refresh(uint64_t maxBlocks, SyncInfo& out);
// From any thread: makes a running refresh() return soon. No effect when none runs.
void stopRefresh();
// For later refresh() calls: treat the node as trusted (wallet2::set_trusted_daemon).
// Reset to false whenever a wallet is opened or closed.
void setTrustedDaemon(bool trusted);

// Buffer helpers, testable on their own. readAll takes ownership of fd and closes it.
WalletStatus readAll(int fd, uint64_t maxBytes, std::string& out);
// Writes all of data, or the parts in order, and closes fd.
WalletStatus writeAll(int fd, const std::string& data);
WalletStatus writeAll(int fd, std::initializer_list<const std::string*> parts);

}  // namespace moneroid
