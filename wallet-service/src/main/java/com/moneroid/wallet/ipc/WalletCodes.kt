package com.moneroid.wallet.ipc

/** Status codes of the v2 wallet methods. Mirrors wallet_session.h WalletStatus. */
public object WalletCodes {
    public const val OK: Int = 0
    public const val WRONG_PASSWORD: Int = 1
    public const val INVALID_SEED: Int = 2
    public const val INVALID_INPUT: Int = 3
    public const val NO_WALLET: Int = 4
    public const val ALREADY_OPEN: Int = 5
    public const val CORRUPT: Int = 6
    public const val TOO_LARGE: Int = 7
    public const val IO_ERROR: Int = 8
    public const val INTERNAL: Int = 9
    /** The node could not be reached or gave a bad answer (v4: refresh). */
    public const val NETWORK: Int = 10
    /** v7 send: balance (locked included) too low for amount + fee. */
    public const val NOT_ENOUGH_MONEY: Int = 11
    /** v7 send: enough in total, not enough unlocked yet. */
    public const val NOT_ENOUGH_UNLOCKED: Int = 12
    /** v7 send: the node refused the transaction. */
    public const val TX_REJECTED: Int = 13
    /** v7 send: wallet2 found no way to build it (too big, too few decoys, …). */
    public const val TX_NOT_POSSIBLE: Int = 14
    /** v7 send: commit with no proposal (already sent or discarded). */
    public const val NO_PROPOSAL: Int = 15
    /** v10: wallet2 refused to make or check a proof; SecretResult/ProofCheck.error says why. */
    public const val PROOF_FAILED: Int = 16
    /** v10: no such transaction, no stored transaction key, or no seed. */
    public const val NOT_FOUND: Int = 17
    /** v10 proof message limit, in UTF-8 bytes. */
    public const val MAX_PROOF_MESSAGE_BYTES: Int = 4096
    public const val MAX_PROOF_CHARS: Int = 512 * 1024
    public const val MAX_SIGNED_DATA_BYTES: Int = 16 * 1024 * 1024
    /** v11: the view key doesn't belong to the address (view-only restore). */
    public const val KEY_MISMATCH: Int = 18
    /** v11: importing key images needs a trusted node, as in Monero GUI/CLI. */
    public const val NEEDS_TRUSTED: Int = 19
    /** v11: wallet2 refused an offline-signing file; ColdResult/UnsignedTxSummary/LoadedTx.error says why. */
    public const val FILE_REJECTED: Int = 20
    /** v11: the call needs a full wallet, or a view-only one. */
    public const val WRONG_WALLET_TYPE: Int = 21
    /** v13: multisig isn't switched on for this wallet (upstream's experimental switch). */
    public const val MULTISIG_DISABLED: Int = 22
    /** v13: exchange multisig sync info first (wallet2 multisig_export_needed). */
    public const val MULTISIG_SYNC_NEEDED: Int = 23
    /** v13: key-exchange messages and multisig seeds, total per call (Binder's limit is ~1 MB). */
    public const val MAX_MULTISIG_TEXT: Int = 900 * 1024
    /** v11: outputs, key images, unsigned and signed transaction files. */
    public const val MAX_COLD_FILE_BYTES: Int = 16 * 1024 * 1024

    public const val MAX_LABEL_BYTES: Int = 256
    /** Transaction notes (v6), in UTF-8 bytes. */
    public const val MAX_NOTE_BYTES: Int = 1024
    /** Longest address accepted (integrated addresses are 106 characters). */
    public const val MAX_ADDRESS_CHARS: Int = 256
    public const val MAX_URI_CHARS: Int = 4096

    /** Coin control (v15): most outputs one createTxFrom may be limited to (wallet_jni.cpp kMaxInputs). */
    public const val MAX_INPUTS: Int = 1000
    /** wallet2 priorities: 0 auto (adjust_priority), 1 slow … 4 fastest. */
    public const val PRIORITY_AUTO: Int = 0
    public const val PRIORITY_MAX: Int = 4
    /** addressInfo() bits. */
    public const val ADDRESS_VALID: Int = 1
    public const val ADDRESS_SUBADDRESS: Int = 2
    public const val ADDRESS_INTEGRATED: Int = 4
}
