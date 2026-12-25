package com.moneroid.wallet.ipc;

/** One row of the wallet's address book (wallet2 address_book_row). */
parcelable WalletContact {
    /** Position in the address book; pass back with the address to change or delete it. */
    int index;
    /** wallet2 description; may be empty. */
    String name;
    /** Standard, subaddress or integrated (when the row keeps a payment ID). */
    String address;
}
