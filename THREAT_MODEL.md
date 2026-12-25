# Threat model

Describes version 0.1.0. **There has been no independent security audit.**

## Assets

| Asset | Why it matters |
|---|---|
| Seed and spend key | Theft means irreversible loss of funds. |
| View key, addresses, balances, transaction history | Financial privacy. |
| Network metadata | Which nodes the user talks to, when, from which IP. |
| Node list and logins | Tampering could send traffic to another node. |
| Integrity of the build | A malicious APK defeats every other control. |

## Adversaries

| # | Adversary | Capabilities assumed |
|---|---|---|
| A1 | **Remote node**, malicious or curious | Sees requests. Returns arbitrary, malformed or huge responses. Tries to fingerprint or deanonymize the wallet. |
| A2 | **Network observer** (ISP, Wi-Fi, state) | Sees and modifies clearnet traffic. Can't break TLS or Tor. |
| A3 | **Other apps** on the device | Normal app privileges. Try IPC, overlays, clipboard, screenshots, accessibility abuse. |
| A4 | **Memory-corruption bug in wallet2** or its native dependencies, triggered by A1 | Arbitrary code execution inside the process that parses node data. |
| A5 | **Person with brief physical access** | Can open the app if unlocked, look at Recents, restore an old backup. |
| A6 | **Forensic extraction** of a locked device | Reads app storage, without the user's credential. |
| A7 | **Supply chain** | Compromised dependency, build tool, CI or release signing. |
| A8 | **Rooted or tampered OS** | Can read any process's memory. Out of scope for protection; the app warns. |

## Trust boundaries

```
 user ── UI (:app, main process) ── :network ── Tor/Orbot or TLS ── node (A1, A2)
                 │  Binder (AIDL, validated)
                 ▼
        isolated ":wallet" process: wallet2 + JNI (A4 lands here)
```

## Controls

| Threat | Control |
|---|---|
| A1/A4: compromised wallet2 sends keys over the network | The isolated process has no INTERNET permission, isn't in the `inet` group and can't open sockets. Its only exit is `IRpcTransport`, which can't choose a host. |
| A1/A4: compromised wallet2 reads or corrupts files | The isolated process never touches files. The app does all file I/O and passes wallet data through pipes it creates, never file fds. Isolated UID and SELinux deny file access; the Kotlin side is build-checked. |
| A3: other apps read wallet files | Wallets live only in app-private storage under `:crypto-storage`. No storage permissions (build-enforced): SAF documents only. |
| Malicious import file | Parsed in the isolated process, size-capped, and kept only after loading with the password. |
| Exported `.keys` on shared storage | Encrypted only by the wallet password, so a weak one can be brute-forced offline. The app warns before export. |
| A1: huge or malformed responses | 64 MiB response cap, 256 KiB request cap. Pipe bodies with a length check and `checkError`. Randomized tests of the pipe reader. |
| A1/A2: traffic without the user knowing | Offline by default. Tapping a node is the consent, for that node and one unlocked session ([docs/CONSENT.md](docs/CONSENT.md)). No automatic connections, update checks or price feeds. Kill switch. Network log. Only one module may use the network (build-enforced), and a test fails if it is reached without a recorded consent. |
| A2: IP linkage | SOCKS5 proxy, for example Orbot; host names go to it unresolved, so no DNS leaves the phone. With a proxy set, every node is reached through it, with no fallback to clearnet. The sync icon is purple through Tor and yellow or green over clearnet. No User-Agent header. |
| A2: interception | HTTPS or .onion only. Node certificates are not checked, so HTTPS stops listeners, not an active attacker; `.onion` nodes are authenticated by their address. User-installed CAs are not trusted. |
| A3: screenshots, Recents, task hijacking | `FLAG_SECURE` on all screens, no Recents thumbnail, empty task affinity. |
| A3: overlays | Other apps' overlays are hidden while Moneroid is on screen (Android 12+, `HIDE_OVERLAY_WINDOWS`). |
| A3: autofill | Text fields and their windows are excluded from autofill, so a password manager can't fill the wallet password either. |
| A1/A2: inflated fee | Review warns when the fee is more than 3 times what the priority can cost under Monero's fee formula. |
| A3: clipboard | Copies are flagged as sensitive (hidden in previews on Android 13+). The clipboard is not cleared automatically. |
| A3: keyboard learning | Seeds, keys and passwords are typed as password fields without autocorrect. A malicious keyboard sees everything typed. |
| A3: IPC | Only the launcher activity is exported (build-enforced). The wallet service is non-exported and checks the caller UID on every transaction. |
| A5/A6: data at rest | wallet2 files encrypted with the wallet password, inside AES-GCM under a hardware-backed Keystore key (StrongBox when available). Copies can't be decrypted off the device. No biometrics, no reliance on the device lock (build-enforced). No backups, no device transfer. Auto-lock on timeout and in the background. |
| A5: password guessing in the app | Attempts 1–5 free, then 30 s, doubling, capped at 1 h. The counter survives restarts, is rollback-protected and isn't fooled by clock changes. No automatic wipe. |
| A5: rollback to an older file | Each write uses a fresh Keystore key and deletes the old one, so an older file can no longer be decrypted. |
| A6: secrets in memory | `ByteArray`/`CharArray`, zeroed after use, including across JNI. `memwipe`/`sodium_memzero` on the native side. |
| Logs | No addresses, amounts, keys or responses are logged. R8 strips `android.util.Log` from release builds. |
| A7: supply chain | SHA-256 verification of every Gradle artifact. Pinned build container, native tarball hashes, submodules pinned to exact commits, signed Monero tag. Reproducible builds. Monero releases tracked weekly. Signing key held only by the maintainer. |
| A8: rooted or tampered OS | A local check (an `su` binary, a test-keys build) shows a one-time warning. Never blocks the user. |

## Out of scope

- A fully compromised OS or kernel while the wallet is unlocked.
- Hardware attacks on the secure element.
- Malicious Orbot or a compromised Tor network.
- Coercion of the user.
- Monero protocol-level privacy limits (decoy selection, timing analysis by a node).

## Residual risks

- **Overlays on Android 10 and 11.** Another app with the overlay permission can draw over Moneroid.
- **Fee of a file to sign.** Advanced › Offline and Multisig show the fee before signing, without the warning.
- **Lost reply when sending.** A node can pass a payment on and not confirm it. The app then says that it may have been
  sent, and asks to check the history before sending again.
- **Brute force on the device.** Keys don't depend on the device lock, so the Keystore key is usable whenever the
  OS runs. An attacker with code execution (root, exploit, forensic tooling) skips the app's delays, unwraps the
  wallet2 files and guesses the password at wallet2's KDF cost, one slow-hash round. A PIN or short password falls
  in minutes. The app shows a strength meter and warns about weak passwords, but doesn't block them.
- **Rollback window.** The old key exists for a short time after the new file is written.
- **Reflection with computed names.** The build-time API scan can't see it.
- **Third-party bytecode isn't scanned.** It is controlled by the dependency allowlist and checksums.
- **Hidden root is not detected.** A clean Device security result proves nothing.
- **Background sync.** The wallet stays open while a sync runs in the background. It locks when the sync ends, the
  node stops delivering blocks, or Android's time limit for background sync is reached.
- **File picker.** The background lock waits up to 2 minutes, once, while the system file picker is open. Turning
  the screen off ends the wait.
- **Offline signing.** A full wallet used for signing is only as offline as its phone. Advanced › Offline warns when
  it is connected to a node. Importing key images tells the trusted node which outputs are the user's. Whoever gets
  the files or the view-only QR code sees incoming payments but can't spend.
- **Multisig is experimental.** Off by default per wallet; turning it on shows upstream's warning (funds may become
  unspendable, or be stolen by a malicious member). Key-exchange messages and the multisig seed hold key material.
  The current and previous message are kept in the encrypted wallet cache, the previous one until sync info from
  every member is imported or the user forgets it. Long messages and seeds can be saved as unencrypted files.
  Members must check out of band that they set up the same group.
