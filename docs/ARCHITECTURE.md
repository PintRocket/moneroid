# Architecture

## Trust boundaries

```
┌──────────────────────────── app UID (main process) ────────────────────────────┐
│  :app (Compose UI, composition root)                                            │
│    │  Settings › Node: tapping a node = consent (docs/CONSENT.md)               │
│    ▼                                                                            │
│  :network  ── the ONLY bytecode allowed to use networking APIs (build-enforced) │
│    consent state machine · node list · Tor/Orbot SOCKS · TLS · kill switch      │
│  :crypto-storage  ── Keystore-wrapped AES-GCM files (no network)                │
│  :core  ── pure Kotlin models + NetworkGateway interface                        │
└──────────────────────────────▲────────────────────────────────────────────────── ┘
          IWalletService       │  ▲ IRpcTransport callback (path + body only, no host)
                               ▼  │
┌──────────── isolated UID, process ":wallet" (no permissions, no files) ─────────┐
│  :wallet-service  WalletService → JNI → wallet2 (C++)                           │
│  socket() fails here regardless of what wallet2 does (no inet group)            │
└──────────────────────────────────────────────────────────────────────────────────┘
```

The isolated process **cannot choose where its traffic goes.** It asks the app to call a
path on "the node". The app maps that to the node the user selected and approved, then
asks the gateway, which applies consent, Tor or clearnet routing and TLS, and
the kill switch.

## Wallet process ↔ app IPC

- `IWalletService` (app → wallet process) and `IRpcTransport` (wallet process → app),
  protocol version 18 (`IWalletService.PROTOCOL_VERSION`, matched by the native
  `kNativeApiVersion`). Methods are only ever appended. Everything from the isolated
  process is untrusted input.
- **Lists** (accounts, subaddresses, history) cross JNI as one length-prefixed big-endian
  byte buffer (format comments in `wallet_jni.cpp`), decoded by a Kotlin codec in
  `wallet-service` that fails closed on any malformed input, then sent as parcelables.
  History is ported from upstream wallet_api (`transaction_history.cpp`); the service
  merges wallet2's per-subaddress incoming rows into one row per transaction and pages
  the result (500 rows a call) to stay under Binder's 1 MiB limit. Receive makes no network
  call. History makes one: for an incoming transfer with a time-based unlock time, wallet2's
  `is_transfer_unlocked` asks the connected node for its time (`get_info`, cached), and
  uses the phone's clock while offline.
  A payment to an own subaddress in the same account gets a Received row next to the Sent
  one. wallet2 treats it as change; since real change only goes to subaddress #0, outputs of
  the wallet's own transactions on any other subaddress are such payments. One to #0 can't
  be told from change and gets no row.
- **Send:** `createTx` builds a proposal that stays in the wallet process
  (with its transaction secret keys) until `commitTx` relays it or `discardTx` drops it;
  `commitTx` uses it once whatever happens. Both reach only the tapped node, through
  the same grant as sync. The app compares the proposal's destinations with what the
  user entered before it offers "Send now" (`SendRules.proposalMatches`).
- **Requests:** metadata and the body go inline in the Binder call, with a request ID
  chosen by the caller. Hard cap: 256 KiB (`RpcRequest.MAX_REQUEST_BYTES`). Anything
  larger is rejected, never truncated.
- **Responses** (`RpcReply`, returned immediately): request ID, status, headers and
  Content-Length, plus the read end of a **reliable pipe**
  (`ParcelFileDescriptor.createReliablePipe()`). The body **never** goes inline.
  - **Gateway side:** it writes the body on a background coroutine, never on the Binder
    thread, so a full pipe buffer can't deadlock the call. It enforces the configurable
    response cap (`NetworkLimits.DEFAULT_MAX_RESPONSE_BYTES`, 64 MiB). On any failure,
    cap overrun or "Go offline", it calls `closeWithError()`. Both ends are closed in
    `finally` blocks, and tests check for leaked fds.
  - **Native side:** it takes the fd with `detachFd()` and passes it to JNI, so bodies
    never touch the isolated process's Java heap. It reads until EOF, then checks the
    byte count against Content-Length and calls `checkError()`. A short, long or
    error-closed body is a failed request.
  - The only descriptors that cross the boundary are pipes the app creates. No file
    descriptor is ever passed to the wallet process.

## Keys at rest

Each wallet file has its own password, as in the official Monero wallets. There is no app password.

```
wallet2 keys file + cache   (standard formats; wallet2 encrypts them with the wallet's
        │                    own password, kdf_rounds = 1, as Monero GUI/CLI)
        ▼
AES-256-GCM, 1 MiB blocks, random data key per write (KeystoreFileStore, :crypto-storage)
        │  data key wrapped by a Keystore key: StrongBox when present, else TEE,
        │  setUserAuthenticationRequired(false), non-exportable, NEW KEY ON EVERY WRITE
        ▼
files/vault/w-<id> (keys and cache in one file), attempts-<id>, wallets
```

- **One device-bound layer.** Copied files can't be decrypted off-device. On the device,
  someone who can run code as this app (or root) gets the wallet2 files and can guess
  the wallet password at wallet2's KDF speed (one slow-hash round). Weak passwords are
  warned about, not blocked.
- **Lock** saves and closes the wallet but keeps it selected; **Exit** saves, closes and
  returns to the first screen.
- **Blocks.** Each 1 MiB block has its own tag, bound to its position, to the file and to the
  end of the file (`ChunkedGcm`). Android's AES-GCM holds everything in memory until the tag, so one
  tag per file would need several times a wallet's size. Neither saving nor opening keeps a whole
  wallet file in the app process.
- **Size.** The cache holds 32 bytes for every block since the first payment: about 8 MiB per
  year, about 120 MiB for the whole chain. The cap is 256 MiB.
- **Data key per write.** Only the 32-byte data key goes through the Keystore (wrap and
  unwrap); a large cache doesn't stream through StrongBox.
- **Rotation per write:** new Keystore key, file written to
  `.tmp`, fsync'd and renamed, the directory fsync'd, then old keys deleted. `cleanUp()` at
  startup deletes leftovers. Restoring an older copy fails closed.
- **Fail closed:** missing key, bad tag, wrong name or truncated file is an error, never "no
  data", so an unreadable wallet list is not overwritten.
- **Passwords** are typed into Compose text fields, which hold Strings that can't be
  zeroed. From the submit on, they are CharArray → UTF-8 ByteArray, zeroed after the
  Binder call; the wallet process zeroes its copy, and wallet2 keeps the password in a
  `wipeable_string` while the wallet is open (needed to write the keys file on save).
- **Failed attempts, per wallet:** increasing delays, **no automatic wipe**.
  - Counted *before* the attempt and reset only on success.
  - Stored in `attempts-<id>` (Keystore layer, rotated per write), so restoring an
    older copy fails closed. A missing counter for an existing wallet counts as six
    failures, not zero.
  - The deadline uses `elapsedRealtime` plus the boot count, so a clock change doesn't
    shorten it; after a reboot the full delay starts again.
  - Schedule: attempts 1–5 free, then 30 s, doubling, capped at 1 h
    (`AttemptPolicy`, :core).
  - Limit: these delays bind only the app. Someone with code execution as the app
    reads the wallet2 file and skips them (see the first point).
- **Enforced at build time:** no `USE_BIOMETRIC`/`USE_FINGERPRINT`, no biometric APIs,
  and no `setUnlockedDeviceRequired` / `setUserAuthenticationParameters` /
  validity-duration calls.

## Files and wallet storage

1. **No storage permissions.** File import and export use the Storage Access Framework
   only: `ACTION_OPEN_DOCUMENT` and `ACTION_CREATE_DOCUMENT`.
2. **Wallets live in app-private storage**, encrypted via `:crypto-storage`. "Open" means
   import: copy into private storage. "Save" means export of the wallet2 `.keys` file
   and cache, with a warning about shared storage.
3. **The isolated process never touches files.** The main app does all file I/O and
   passes wallet data to it through pipes.

How this maps onto wallet2 (upstream `src/wallet/wallet2.h` at v0.18.5.5):

- **Open:** `wallet2::load(wallet = "", password, keys_buf, cache_buf)`. An empty path
  selects the buffer path (`use_fs = false` in `wallet2.cpp`). That path skips the
  keys-file lock, the MMS file and the background-sync cache; it reads neither the
  file system nor the wallet's companion files. The app decrypts its `:crypto-storage`
  layer and streams both buffers into **pipes it creates**. They are still encrypted
  by wallet2 with the wallet password, so the pipe never carries raw keys.
- **Save:** `get_keys_file_data(password, watch_only)` and `get_cache_file_data()`
  return the data `store_to()` would write. Our JNI serializes them and writes them, keys
  first, into a pipe whose **write end the app creates and hands over**. The app encrypts what
  arrives with `:crypto-storage`, up to a cap, and replaces the file atomically once the wallet
  process reports success. It uses
  the same calls as `store_keys_file_data()` and `store_to()`
  (`serialization::dump_binary` of the same structs; `wallet_session.cpp`).
- **Ring database** (`set_ring_database`, an LMDB on disk): wallet2 only enables it when
  given a path. We construct wallet2 with no path, so it stays **disabled**.
- **No file descriptors.** Wallet files are never passed as file fds, so compromised
  native code can't corrupt or truncate them.

**Import** (wallet list › "Open wallet file"): a `.keys` file, optionally with its cache (caps 1 MiB
and 256 MiB), and the file's wallet2 password. The app copies the SAF documents and hands them through
pipes to the isolated process, which parses them in buffer mode. A file for another network fails as
damaged (wallet2's nettype check). After a successful load the app saves through wallet2 and stores
what it writes, not the original bytes.

**Export:** two `ACTION_CREATE_DOCUMENT` dialogs, `<name>.keys` then `<name>` (the cache: history,
labels, attributes). The app first saves through wallet2, then writes the stored wallet2 files,
unwrapped from the Keystore layer. They are protected by the wallet's own password, as a desktop
wallet's files are. Before export the app repeats the weak-password warning and warns that other apps
and backup tools can read shared storage.

**Enforced at build time:**
- storage permissions are rejected even if someone adds them to list A
  (`NEVER_PERMISSIONS`), and so is `requestLegacyExternalStorage`/`preserve…`;
- every module: no `Environment`, `MediaStore` or `ACTION_OPEN_DOCUMENT_TREE`
  (constant-pool scan);
- `:wallet-service`: no `java.io.File*`, `RandomAccessFile`, `java.nio.file`,
  `FileChannel`, `ContentResolver`, SQLite or `android.provider`, and no `Context` file
  methods (`getFilesDir`, `openFileInput`, …).

Native code isn't scanned. Its barrier is the OS sandbox (isolated UID, `isolated_app`
SELinux domain). On every connection native code in the wallet process tries to open sockets and
to list the app's files directory (`isolationProbe`); if either succeeds, the app gives the
process no transport and no wallet data.

## Storage rule

> **Only non-sensitive UI preferences may go in unencrypted storage. Everything else
> goes through `:crypto-storage`.**

- Unencrypted (platform `SharedPreferences`, `ui_settings`): UI preferences that must be
  readable before unlock, such as theme, language, hidden balances and the auto-lock
  timeout. Someone who can write app data could lengthen the timeout; the screen-off lock
  still applies. Backups are disabled, so the file never leaves the device.
- **Enforced at build time:** only classes in `com.moneroid.app.settings` may reference
  `SharedPreferences`, `android.preference`, `androidx.preference` or DataStore
  (`checkApiPolicy*`). Raw file writes aren't detected.
- Encrypted (`:crypto-storage`, see "Keys at rest"): wallet files, the node list (with
  node logins), and everything else. The outer Keystore key is
  **rotated on every write**, so tampering fails authentication and an older copy can't
  be decrypted. Any failure fails closed (an unreadable node list starts empty).
- Network consent is never stored: it is the user's tap on a node, for one unlocked
  session (docs/CONSENT.md).

## Enforcement (build time)

`build-logic/src/main/kotlin/PolicyPlugin.kt`, applied at the root, fails the build if:

| Check | Task | Rule |
|---|---|---|
| Module graph | configuration time | Only `:app` may depend on `:network`. |
| USB | `checkApiPolicy<Variant>`, `checkManifestPolicy<Variant>` | No `android.hardware.usb` APIs and no USB `uses-feature`: no hardware wallets, no USB host access. |
| Shared storage | `checkApiPolicy<Variant>` | No `Environment`, `MediaStore` or SAF tree picker anywhere. `:wallet-service` (isolated process): no file APIs at all. See "Files and wallet storage". |
| Network isolation | `checkApiPolicy<Variant>` | Classes of every module except `:network` must not reference `java.net` sockets/URL/InetAddress, `javax.net`, NIO socket channels, `android.net` (except `Uri`), `android.webkit`, `DownloadManager`, `android.system.Os`, OkHttp, Apache HTTP, Volley or Ktor. The check reads class-file constant pools, so it also catches fully-qualified use and reflection by string literal. |
| Unencrypted preferences | `checkApiPolicy<Variant>` | Only `com.moneroid.app.settings` may use `SharedPreferences`, `android.preference`, `androidx.preference` or DataStore. |
| Manifest | `checkManifestPolicy<Variant>` | Requested permissions ⊆ list A ∪ list B. Every declared `<permission>` is in list B and has `protectionLevel="signature"`. `allowBackup=false`; `usesCleartextTraffic=false`; `WalletService` is `isolatedProcess` and not exported; exported components ⊆ the approved list (only `MainActivity`); release is not debuggable. |

**Permissions.** List A, the complete list the app may request: `INTERNET`,
`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS` (runtime,
optional), `CAMERA` (runtime, optional) and `HIDE_OVERLAY_WINDOWS` (Android 12+,
no prompt). The merged manifest requests all six. List B (signature-level,
self-declared): `${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. No storage
permissions (SAF instead), and no USB. A permission merged in by a dependency that isn't
on either list fails the build; remove it with `tools:node="remove"`.

These checks run before every `assemble*`/`bundle*` and `check`. There is no suppression
mechanism. Changing a rule means changing `PolicyPlugin.kt` or the root
`build.gradle.kts`, which shows up in review.

**Known limits:** third-party library bytecode is not scanned (it is controlled by the
dependency allowlist), and reflection with computed class names isn't detected. At runtime
only `:network` code paths are handed a socket factory.

## Enforcement (runtime)

- `WalletService.onCreate` kills its own process if `Process.isIsolated()` is false.
- Every Binder transaction into `WalletService` is checked against the app's UID before
  any argument is unmarshalled.
- `IRpcTransport` arguments are validated (null, size ≤ 256 KiB) in the app before
  reaching the gateway, then validated again by `RpcRequest`'s constructor.
- Kill switch: `goOffline()` bumps an epoch under the same lock as the grants. Any
  request whose consent predates the bump is refused, and the transport must re-check
  the epoch immediately before opening a socket.

## Hardening flags

- `FLAG_SECURE`, and no Recents screenshot on API 33+.
- No Android backup or device-to-device transfer (`allowBackup=false` plus exclude-all
  extraction rules).
- `memtagMode="async"` (MTE on supported hardware such as Pixel 8+, which GrapheneOS
  enables) and `nativeHeapZeroInitialized`.
- Network security config: cleartext off, system CAs only (user CAs not trusted).
- R8 with obfuscation. `android.util.Log` calls are stripped from release builds
  (`app/proguard-rules.pro`). No `debuggable` release; no exported components besides
  the launcher.
- The `androidx.profileinstaller` exported receiver is removed.

## Reproducibility and release

- Gradle wrapper pinned by SHA-256. Repositories fixed to Google and Maven Central;
  modules can't add their own.
- Every Gradle artifact is SHA-256 verified (`gradle/verification-metadata.xml`).
- `dependenciesInfo` blob disabled (F-Droid requirement) and VCS info excluded.
- `scripts/verify-reproducible.sh` builds twice from fresh copies at different paths and
  compares the unsigned APKs.
- `scripts/check-monero-release.sh` and a weekly GitHub workflow compare the pinned
  Monero version (`native/MONERO_VERSION`) with upstream and open an issue when behind.
- wallet2 and its libraries are built in a container pinned by digest, from hash-checked sources and a
  submodule pinned to a signed Monero tag (see "Native build").
- CI builds the release APK on two runners, at different paths and time zones, and compares the hashes.
- `scripts/build.sh` makes the unsigned and the signed APK. [VERIFYING.md](VERIFYING.md) explains how anyone can
  compare a release with the source, [RELEASING.md](RELEASING.md) how one is made.

**Signing key custody:** the release signing key is held **only by the maintainer**.
It is never in the repository, CI secrets or build containers; `scripts/build.sh` takes
it from the person building. CI only produces and compares unsigned APKs.

## Native build

Monero v0.18.5.5, sources unchanged. `native/patches` changes build files only:

| Patch | Origin | What |
|---|---|---|
| 0001-android-ndk-r30 | Backport from master, plus Moneroid flags | NDK r30, API 29, arm64 and x86_64, `-fstack-protector-strong`, `-D_FORTIFY_SOURCE=2`, full RELRO, 16 KB pages, `-ffile-prefix-map` |
| 0002-openssl-android-configure | Backport from master (`patches/openssl/fix-android.patch`) | OpenSSL takes the compiler it is given instead of probing `$PATH` |
| 0003-toolchain-absolute-cc | Backport from master (`Makefile`) | `@CC@`/`@CXX@` are absolute paths in `toolchain.cmake` |
| 0004-boost-android-pic | Moneroid only | Boost as PIC, to link into `libmoneroidjni.so` |

- CMake target `wallet_api`, built only for its dependency libraries. The JNI layer uses `wallet2` directly.
- JNI code is C++14, as Monero v0.18.
- `scripts/check-elf.sh` checks 16 KB alignment, RELRO, BIND_NOW, no exec stack, no TEXTREL, stack protector,
  FORTIFY and stripping.
- Host unit tests link Debian's Boost and OpenSSL from `native/Containerfile.test`. Nothing from it ships.

## wallet2 and the network

wallet2 gets a `GatewayHttpClient` (`http_client_factory`), which forwards each request to the app over
`IRpcTransport`. It ignores the host and login wallet2 gives it and refuses a proxy. Other network code in Monero:

| Path | Status |
|---|---|
| OpenAlias, DNSSEC (`tools::dns_utils`, libunbound) | Never called |
| Update checks, MoneroPulse, `tools::download` | Not linked into the wallet path |
| `WalletManagerImpl` helpers (`http_simple_client`) | Not used: the JNI layer uses `wallet2` directly |

HTTP in `:network` (`HttpURLConnection`):
- SOCKS5 with unresolved host names. The proxy address must be an IP literal.
- `Connection: close` on every request. Go offline disconnects every live connection.
- Replies without Content-Length are refused; the cap is checked before reading.
- Node login is HTTP digest (MD5, qop=auth), done per request. Credentials never enter the wallet process.
- `SecurityException` (network permission revoked) maps to Offline, `IOException` to Failed.

## Module responsibilities

| Module | Owns | Must never |
|---|---|---|
| `:core` | Models, validation, the `NetworkGateway` interface | Use Android APIs |
| `:network` | Gateway impl (platform HttpURLConnection), node list, Orbot SOCKS, TLS, network log | Be referenced except via `NetworkModule.createGateway` |
| `:crypto-storage` | Keystore keys, encrypted files, everything sensitive | Touch the network |
| `:wallet-service` | AIDL, isolated service, JNI, wallet2 | Hold persistent state, open sockets, read files |
| `:app` | UI, composition root, Binder client, non-sensitive UI prefs | Contain networking code; store anything sensitive unencrypted |

## Wallet features over IPC

### Contacts

`contacts()`, `addContact`, `setContact`, `deleteContact`: wallet2's address book, as in upstream
`src/wallet/api/address_book.cpp`. Rows are addressed by index plus the address the app last listed; if the list
changed in between, the call fails (INVALID_INPUT). At most 1000 rows (`kMaxContacts`).

### Proofs, signing and wallet settings

Ports of upstream `src/wallet/api/wallet.cpp`: `txKey`/`checkTxKey`, `txProof`/`checkTxProof`,
`spendProof`/`checkSpendProof`, `reserveProof`/`checkReserveProof`, `signData`/`verifyData`, plus `keys`,
`seedChecked`, `changePassword`, `details`, `rescan`.

- Every call that returns a secret or creates a proof or signature takes the password and checks it in the wallet
  process (`get_keys_file_data`), with the same growing delays as unlock and send. Checks need no password.
- Secrets come back as `SecretResult` (bytes, zeroed by the app after use) and are never logged.
- File signing streams the file through a pipe, capped at 16 MiB (`MAX_SIGNED_DATA_BYTES`).
- wallet2 errors in proofs map to PROOF_FAILED (16) with wallet2's message, cut to 512 chars; a missing tx key or
  seed is NOT_FOUND (17). Daemon errors are NETWORK.
- `changePassword` re-keys the open wallet; the app then saves both files, or goes back to the old password if that fails.
- `rescan(setHeight, height)`: `set_refresh_from_block_height`, then `rescan_blockchain(false, false)`, which keeps
  notes and the address book.

### Offline signing

The online phone holds a view-only wallet (`restoreViewOnly`: main address and secret view key); the offline phone
holds the full wallet. The user moves files between them. All four are wallet2's own formats, readable by Monero
GUI and CLI, encrypted by wallet2 with a key from the secret view key:

| File | Phone | Call | wallet2 |
|---|---|---|---|
| Outputs | online → offline | `exportOutputs` / `importOutputs` | `export_outputs_to_str(true)` / `import_outputs_from_str` |
| Key images | offline → online | `exportKeyImages` / `importKeyImages` | port of `export_key_images(filename)` / `import_key_images(filename)` into buffers |
| Unsigned tx | online → offline | `createTx` then `exportUnsignedTx` / `loadUnsignedTx` | `dump_tx_to_str` / `parse_unsigned_tx_from_str` |
| Signed tx | offline → online | `signUnsignedTx` / `loadSignedTx`, then `commitTxWithPassword` | `sign_tx_dump_to_str` / `parse_tx_from_str`, `commit_tx` |

- Files cross Binder through pipes, both ways. Cap 16 MiB (`MAX_COLD_FILE_BYTES`).
- `importKeyImages` needs a trusted node, as upstream; otherwise NEEDS_TRUSTED (19).
- `loadUnsignedTx` returns what simplewallet's `accept_loaded_tx` prints and refuses the same things. In addition,
  change must go to an address of this wallet (`get_subaddress_index`). `sign_tx` then runs upstream's
  `sanity_check_unsigned_tx_set`.
- Creating the unsigned file and signing both ask for the password. The file is built in memory and written only
  into the document the user then picks. Signing saves the offline wallet afterwards.
- `WalletDetails.missingKeyImages` (`watch_only() && has_unknown_key_images()`) drives Home's warning.
- Codes: KEY_MISMATCH 18, NEEDS_TRUSTED 19, FILE_REJECTED 20 (wallet2's message, cut to 512 chars),
  WRONG_WALLET_TYPE 21.
- View-only QR: `monero_wallet:<address>?view_key=<hex>&height=<restore height>` (`ViewOnlyUri`).
- A signed file shows integrated addresses as standard ones; the offline phone's summary shows the payment ID.

### Multisig

Opt-in per wallet, any M-of-N (2 ≤ M ≤ N ≤ 16, `config::MULTISIG_MAX_SIGNERS`), new wallets only. Key-exchange
messages are text, QR codes or files; sync info and transaction sets are files. No MMS.

- **Gate.** wallet2's own flag (`enable_multisig`, stored in the keys file like the CLI's
  `set enable-multisig-experimental 1`). While it is off, every multisig call, and `createTx` on a multisig wallet,
  returns MULTISIG_DISABLED (22). Settings › Wallet shows upstream's warning before turning it on.
- **New wallets only.** "New multisig wallet" creates a fresh wallet with the flag on and never shows its normal seed.
  `make_multisig` needs a wallet that isn't multisig or view-only and has no transfers.
- **Key exchange.** `multisigKexMessage` (password) returns this round's message and the previous round's. Both are
  wallet attributes (`moneroid.multisig_kex_message`, `moneroid.multisig_kex_previous`) in the encrypted cache.
  `multisigRound(threshold ≥ 2)` runs `make_multisig`, `multisigRound(0)` runs
  `exchange_multisig_keys(…, force=false)`; rounds required are `multisig_setup_rounds_required(N, M)`. Messages:
  1–15, prefix `MultisigxV2`, all at most 900 KB together. The previous message is cleared once sync info from every
  other member is imported, or with `clearMultisigKexMessage`.
- **Sync info.** `exportMultisigInfo` (`export_multisig`: new nonces, so the wallet is saved afterwards) and
  `importMultisigInfo` (`import_multisig(info, false)`: no request; the next sync rescans from the oldest partial
  output). `createTx` maps `multisig_export_needed`/`multisig_import_needed` to MULTISIG_SYNC_NEEDED (23).
- **Transaction sets.** Send on a multisig wallet creates a proposal that `commitTx` refuses; Review saves it instead
  (`save_multisig_tx`). `loadMultisigTx` shows simplewallet's summary, signers and threshold, and whether this member
  signed. `signMultisigTx` returns txids once fully signed; `multisigTxToProposal` then hands the set to the usual
  Review and `commitTx`, or the app saves it for another member.
- **Multisig seed.** Show seed returns `get_multisig_seed` (hex, optional passphrase); Restore › Multisig seed calls
  `generate(path, password, multisig_keys)` and turns the flag on. An 8-of-16 seed is about 400 KB of hex.
- Setup messages up to 1500 characters are text with Copy and a QR code; longer ones go by file only.
- Integrated addresses show as standard ones in the multisig Review.

### Restore from keys

`restoreFromKeys(password, address, viewKey, spendKey, height)`. The wallet process derives both public keys and
returns KEY_MISMATCH if either differs from the address (as `WalletImpl::recoverFromKeysWithPassword`). Main addresses
only. Key buffers are wiped on every path.

### Coin control

`outputs(account, start, count)` lists the account's unspent outputs, newest first. `createTxFrom(…, inputs)` takes the
chosen public keys (at most `MAX_INPUTS`, 1000; empty: wallet2 picks). wallet2 v0.18.5.5 has no input list for
`create_transactions_2` or `create_transactions_all`, but both skip frozen outputs. The wallet process freezes every
other spendable output of the account, builds, and thaws them in a destructor, under the session lock. Nothing stores the
wallet in between. Outputs frozen with the CLI stay frozen.

- Without All, wallet2 picks among the chosen outputs; with All, all are swept except outputs worth less than the fee
  for spending them (`m_ignore_fractional_outputs`).
- Locked and frozen outputs can't be chosen.
- Choosing outputs received on different subaddresses shows a warning: spending them together links those addresses on
  chain.
- The choice is per account and cleared once a send goes out.
