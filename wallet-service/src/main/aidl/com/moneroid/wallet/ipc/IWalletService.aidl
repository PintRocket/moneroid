package com.moneroid.wallet.ipc;

import com.moneroid.wallet.ipc.ColdResult;
import com.moneroid.wallet.ipc.IRpcTransport;
import com.moneroid.wallet.ipc.LoadedTx;
import com.moneroid.wallet.ipc.MultisigStatus;
import com.moneroid.wallet.ipc.MultisigTxSummary;
import com.moneroid.wallet.ipc.PaymentRequest;
import com.moneroid.wallet.ipc.ProofCheck;
import com.moneroid.wallet.ipc.SecretResult;
import com.moneroid.wallet.ipc.TxProposal;
import com.moneroid.wallet.ipc.UnsignedTxSummary;
import com.moneroid.wallet.ipc.WalletAccount;
import com.moneroid.wallet.ipc.WalletContact;
import com.moneroid.wallet.ipc.WalletOutput;
import com.moneroid.wallet.ipc.WalletDetails;
import com.moneroid.wallet.ipc.WalletSubaddress;
import com.moneroid.wallet.ipc.WalletTx;

/**
 * App -> isolated wallet process. Versioned: the app checks protocolVersion() right after
 * binding and refuses to continue on mismatch. Append methods only; never reorder (AIDL
 * transaction codes are positional).
 */
interface IWalletService {
    const int PROTOCOL_VERSION = 18;

    int protocolVersion();

    /**
     * Gives the wallet process its only route to the network. Accepted once per process.
     * The isolated process names no host: the app sends every call to the node the user
     * picked and approved.
     */
    void attachTransport(IRpcTransport transport);

    /**
     * Isolation probe: native code in this process tries to open IPv4/IPv6 sockets and
     * to list appFilesDir (the app's private files directory, passed by the app). Returns
     * 0 when all of that fails, as it must; otherwise a bitmask of what succeeded (see
     * NativeBridge.ProbeLeak). Diagnostic only: returns booleans, never data.
     */
    int isolationProbe(String appFilesDir);

    // ---- v2: core wallet. Status codes: WalletCodes. One wallet open at a time.
    // Passwords and seeds are UTF-8 bytes; the caller zeroes its copies after the call.
    // Network: WALLET_NETWORK; the service picks it, not the caller.

    /** New wallet in memory; nothing is written until saveWallet. Offline. */
    int createWallet(in byte[] password, String seedLanguage);

    /** From 25 seed words; scanning starts at restoreHeight. */
    int restoreWallet(in byte[] password, in byte[] seed, long restoreHeight);

    /**
     * Opens a standard wallet2 keys file and cache, read from pipes the app created and
     * writes. cache may be null (new or restored wallet not yet synced).
     */
    int openWallet(in byte[] password, in ParcelFileDescriptor keys, in @nullable ParcelFileDescriptor cache);

    /**
     * Writes "u32 keys length | keys file | cache" (wallet2's formats) into an app-created pipe.
     * The data is complete only if this returns OK.
     */
    int saveWallet(in ParcelFileDescriptor files);

    /** Seed words of the open wallet after re-checking its password; null if wrong. */
    @nullable byte[] seed(in byte[] password);

    @nullable WalletAccount[] accounts();

    int addAccount(String label);

    int setAccountLabel(int index, String label);

    /** Closes the open wallet and wipes it from memory. Save first. */
    void closeWallet();

    // ---- v3: seed passphrase ("seed offset", as Monero GUI/CLI). Empty = none.

    /** As restoreWallet; the words were encrypted with passphrase (wallet2 encrypt_key). */
    int restoreWalletWithPassphrase(in byte[] password, in byte[] seed, in byte[] passphrase, long restoreHeight);

    /** As seed; with a passphrase, returns the encrypted seed (wallet2::get_seed). */
    @nullable byte[] seedWithPassphrase(in byte[] password, in byte[] passphrase);

    // ---- v4: sync. Requests go through the transport given to attachTransport.

    /**
     * Syncs about maxBlocks blocks, then returns: [status, walletHeight, daemonHeight,
     * blocksFetched]. Heights are block counts; status is a WalletCodes value (NETWORK when
     * the node fails). Blocks on the network. Other calls wait until it returns.
     */
    long[] refresh(int maxBlocks);

    /** Makes a running refresh return soon. Returns at once. */
    void stopRefresh();

    // ---- v5: trusted node.

    /**
     * Whether later refresh calls treat the node as trusted (wallet2::set_trusted_daemon).
     * The app sets it before every refresh, from the tapped node's "trusted" setting.
     * Starts false and goes back to false when a wallet is opened or closed.
     */
    void setTrustedDaemon(boolean trusted);

    // ---- v6: receive. Only history() may reach the node: see WalletTx.unlocked.

    /** Subaddresses of account, index order. Null if there is no such account. */
    @nullable WalletSubaddress[] subaddresses(int account);

    int addSubaddress(int account, String label);

    int setSubaddressLabel(int account, int index, String label);

    /**
     * monero: URI for subaddress {account, index} (wallet2::make_uri). amount in atomic
     * units, 0 for none; description and recipientName may be empty. Null on failure.
     */
    @nullable String paymentUri(int account, int index, long amount, String description, String recipientName);

    /** wallet2's blockchain size, for confirmation counts. */
    long walletHeight();

    /**
     * Account history, newest first (pending first), rows [start, start + count). Pages
     * keep each reply well under the Binder limit. Null if there is no such account.
     */
    @nullable WalletTx[] history(int account, int start, int count);

    /** wallet2 set_tx_note; an empty note removes it. txid: 64 hex digits. */
    int setTxNote(String txid, String note);

    // ---- v7: send. createTx and commitTx reach the tapped node.

    /** BULLETPROOF_MAX_OUTPUTS - 1, from wallet2's build (docs/UI.md "Send rules"). */
    int maxRecipients();

    /** WalletCodes.ADDRESS_* bits for this wallet's network; 0 if invalid. */
    int addressInfo(String address);

    /** Null if not a valid monero: URI for this network. */
    @nullable PaymentRequest parseUri(String uri);

    /**
     * Builds (does not send) the transactions paying addresses[i] amounts[i] from account.
     * sweepAll: the account's whole unlocked balance to the one address (amounts ignored).
     * priority: WalletCodes.PRIORITY_AUTO..PRIORITY_MAX. Replaces any earlier proposal.
     */
    TxProposal createTx(int account, in String[] addresses, in long[] amounts, boolean sweepAll, int priority);

    /** Replaced in v8 by commitTxWithPassword; always returns [INVALID_INPUT, 0]. */
    int[] commitTx(String description);

    void discardTx();

    // ---- v8: the wallet password is required to send.

    /**
     * Sends the kept proposal's transactions; description becomes their tx note. Returns
     * [status, transactions sent]. WRONG_PASSWORD keeps the proposal; otherwise it is gone
     * afterwards, whatever happened.
     */
    int[] commitTxWithPassword(in byte[] password, String description);

    // ---- v9: contacts, kept in the wallet's address book (desktop-compatible).

    /** In wallet2 order; null if no wallet is open. */
    @nullable WalletContact[] contacts();

    /** TOO_LARGE past 1000 contacts; INVALID_INPUT for an address of another network. */
    int addContact(String address, String name);

    /** expectedAddress: the row's address as last listed; INVALID_INPUT if it no longer matches. */
    int setContact(int index, String expectedAddress, String address, String name);

    int deleteContact(int index, String expectedAddress);

    // ---- v10: proofs, signing, keys. Everything that reveals a secret or signs takes the wallet password,
    // checked in this process. Checks need none. Calls that read the
    // blockchain go to the connected node (NETWORK without one).

    SecretResult txKey(in byte[] password, String txid);
    /** Payment proof: OutProof for a sent transaction, InProof for a received one. */
    SecretResult txProof(in byte[] password, String txid, String address, String message);
    SecretResult spendProof(in byte[] password, String txid, String message);
    /** all: the whole balance; otherwise at least amount from account. */
    SecretResult reserveProof(in byte[] password, boolean all, int account, long amount, String message);
    /** Signs the bytes written to data (at most 16 MiB) with the primary address. */
    SecretResult signData(in byte[] password, in ParcelFileDescriptor data, boolean viewKey);
    /** Lines: address, secret view key, public view key, secret spend key (empty if view-only), public spend key. */
    SecretResult keys(in byte[] password);
    /** passphrase: the seed passphrase used at creation, or empty. NOT_FOUND for wallets without a seed. */
    SecretResult seedChecked(in byte[] password, in byte[] passphrase);

    ProofCheck checkTxKey(String txid, String txKey, String address);
    ProofCheck checkTxProof(String txid, String address, String message, String signature);
    ProofCheck checkSpendProof(String txid, String message, String signature);
    ProofCheck checkReserveProof(String address, String message, String signature);
    ProofCheck verifyData(in ParcelFileDescriptor data, String address, String signature);

    /** Takes effect at the next saveWallet, which the app does right after. */
    int changePassword(in byte[] oldPassword, in byte[] newPassword);
    @nullable WalletDetails details();
    /** Soft rescan from the restore height; setHeight first changes it. The app's sync then rescans. */
    int rescan(boolean setHeight, long height);

    // ---- v11: offline signing. Files in wallet2's formats (Monero GUI/CLI can read
    // them), passed through pipes and capped at MAX_COLD_FILE_BYTES.

    /** View-only wallet from the main address and its secret view key (64 hex, ASCII). KEY_MISMATCH if they don't match. */
    int restoreViewOnly(in byte[] password, String address, in byte[] viewKey, long restoreHeight);

    /** Writes all outputs into out (closed after). */
    ColdResult exportOutputs(in ParcelFileDescriptor target);

    /** Full wallet only. */
    ColdResult importOutputs(in ParcelFileDescriptor data);

    /** Full wallet only; all key images. */
    ColdResult exportKeyImages(in ParcelFileDescriptor target);

    /** Needs the tapped node to be trusted (NEEDS_TRUSTED otherwise); asks it which key images are spent. */
    ColdResult importKeyImages(in ParcelFileDescriptor data);

    /** View-only wallet: the createTx proposal as an unsigned transaction file, after the password. */
    int exportUnsignedTx(in byte[] password, in ParcelFileDescriptor target);

    /** Full wallet: parses an unsigned transaction file and keeps it for signUnsignedTx. */
    UnsignedTxSummary loadUnsignedTx(in ParcelFileDescriptor data);

    /** Signs the kept unsigned file after the password; writes the signed file into out. */
    ColdResult signUnsignedTx(in byte[] password, in ParcelFileDescriptor target);

    void discardUnsignedTx();

    /** Parses a signed transaction file into the kept proposal; commitTxWithPassword relays it. */
    LoadedTx loadSignedTx(in ParcelFileDescriptor data);

    // ---- v13: multisig. Every call but restoreMultisig needs the wallet's multisig
    // switch on (MULTISIG_DISABLED). A multisig createTx proposal can't be committed: it goes
    // to a file through exportUnsignedTx (wallet2 save_multisig_tx).

    MultisigStatus multisigStatus();

    /** Upstream's enable-multisig-experimental, per wallet, after the password. The app saves. */
    int setMultisigEnabled(in byte[] password, boolean enabled);

    /** The key-exchange message to share in the current round. */
    SecretResult multisigKexMessage(in byte[] password);

    /**
     * One key-exchange round with the other members' messages (u32 n + n * (u32 length + bytes),
     * big-endian). threshold >= 2 for the first round (make_multisig), 0 for later ones. The
     * result's text is the next message; empty once the wallet is ready. The app saves.
     */
    SecretResult multisigRound(in byte[] password, int threshold, in byte[] messages);

    /** Sync info for the other members (export_multisig). The app saves: it records new nonces. */
    ColdResult exportMultisigInfo(in ParcelFileDescriptor target);

    /** The others' sync info, as u32 n + n * (u32 length + file). Offline; the next sync rescans. */
    ColdResult importMultisigInfo(in ParcelFileDescriptor data);

    /** Parses a multisig transaction file and keeps it for signMultisigTx or multisigTxToProposal. */
    MultisigTxSummary loadMultisigTx(in ParcelFileDescriptor data);

    /** Adds this member's signature; writes the set into target. txids are set once fully signed. */
    ColdResult signMultisigTx(in byte[] password, in ParcelFileDescriptor target);

    /** A fully signed kept set becomes the proposal commitTxWithPassword relays. */
    LoadedTx multisigTxToProposal();

    void discardMultisigTx();

    /** From the multisig seed (hex), as the CLI's --restore-multisig-wallet; turns the switch on. */
    int restoreMultisig(in byte[] password, in byte[] seed, in byte[] passphrase, long restoreHeight);

    /**
     * Forgets the last setup message of a ready wallet (also done on importing sync info
     * from every other member). WRONG_WALLET_TYPE during setup.
     */
    int clearMultisigKexMessage();

    // ---- v14: restore from keys

    /**
     * Full wallet from the main address, its secret view key and secret spend key (64 hex
     * each, ASCII). KEY_MISMATCH if either key doesn't belong to the address.
     */
    int restoreFromKeys(in byte[] password, String address, in byte[] viewKey, in byte[] spendKey, long restoreHeight);

    // ---- v15: coin control (Send › Advanced › Outputs)

    /**
     * The account's unspent outputs, confirmed only, newest first, rows [start, start + count);
     * paged as history() (v16). Null on error.
     */
    @nullable WalletOutput[] outputs(int account, int start, int count);

    /**
     * As createTx, but the transactions may spend only the outputs named in inputs (their
     * public keys, from outputs()); with sweepAll exactly those are swept. Empty inputs: as
     * createTx. INVALID_INPUT if one is spent, frozen, from another account or listed twice.
     */
    TxProposal createTxFrom(int account, in String[] addresses, in long[] amounts, boolean sweepAll, int priority, in String[] inputs);
}
