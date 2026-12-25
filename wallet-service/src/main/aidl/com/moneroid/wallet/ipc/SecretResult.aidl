package com.moneroid.wallet.ipc;

/**
 * A proof, signature, transaction key, seed or key list (v10). text is UTF-8 bytes so the
 * app can zero it after use; null unless status is OK.
 */
parcelable SecretResult {
    int status;
    @nullable byte[] text;
    /** wallet2's own message (English) when status is PROOF_FAILED; otherwise empty. */
    String error;
}
