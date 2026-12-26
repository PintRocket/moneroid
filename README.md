<p align="center">
  <img src="art/social-preview.png" alt="Moneroid, a hardened Monero wallet for Android" width="880">
</p>

<h1 align="center">Moneroid</h1>

<p align="center">
  <b>A hardened, open-source Monero (XMR) wallet for Android.</b><br>
  Offline until you tap a node. Keys in an isolated process. Builds you can verify.
</p>

<p align="center">
  <a href="https://github.com/PintRocket/moneroid/actions/workflows/ci.yml"><img alt="Checks" src="https://github.com/PintRocket/moneroid/actions/workflows/ci.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License: GPL-3.0" src="https://img.shields.io/badge/license-GPL--3.0-f26822"></a>
  <img alt="Android 10 or newer" src="https://img.shields.io/badge/Android-10%2B-f26822">
  <a href="https://github.com/monero-project/monero/releases/tag/v0.18.5.5"><img alt="Monero v0.18.5.5" src="https://img.shields.io/badge/Monero-v0.18.5.5-f26822"></a>
  <a href="docs/VERIFYING.md"><img alt="Reproducible builds" src="https://img.shields.io/badge/builds-reproducible-f26822"></a>
</p>

<p align="center">
  <a href="#why-moneroid">Why</a> ·
  <a href="#features">Features</a> ·
  <a href="#install">Install</a> ·
  <a href="#how-it-protects-you">Security</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="CONTRIBUTING.md">Contribute</a>
</p>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_home.png" width="24%" alt="Home: balance and transactions">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_transaction.png" width="24%" alt="Transaction details, unfolded in the list">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_send.png" width="24%" alt="Review before sending, with a swipe to confirm">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_receive.png" width="24%" alt="Receive: QR code and address">
</p>

## Why Moneroid

Most phone wallets connect somewhere the moment you open them. Moneroid does nothing until you say so.

- **You choose the node, every time.** No built-in server, no price feed, no update check. A log shows every request.
- **The wallet engine is locked in.** Monero's own `wallet2` runs in a process with no permissions, no files and no
  internet access. A bug there can't phone home.
- **You can check the app you run.** The release can be rebuilt from this source, byte for byte.
- **No Google services, no analytics, no crash reports, no account.** It suits GrapheneOS and other systems without Google.

> **Before you use it with real money:** Moneroid is new and has had no independent security audit. Write down your seed, start
> with a small amount, and read the [threat model](THREAT_MODEL.md).

## Features

| | |
|---|---|
| **Wallets** | Create, restore from seed, keys or view-only, open and export Monero GUI and CLI wallet files, several wallets, accounts and subaddresses |
| **Pay** | Several recipients, coin control, fee priority, QR scanner, contacts, swipe to send |
| **Get paid** | Subaddresses, payment requests with QR code, merchant view for a shop counter |
| **History** | Search, filters, notes, and transaction details as in Monero GUI |
| **Network** | Your own or a public node, HTTPS or .onion, Tor through Orbot or any SOCKS5 proxy |
| **Advanced** | Air-gapped signing, multisig (experimental), payment, spend and reserve proofs, message and file signing |
| **Look** | Light and dark theme, English and German |

Not included: exchanges, mining, hardware wallets and a node on the phone.

## Install

Signed APKs are published under [Releases](https://github.com/PintRocket/moneroid/releases).
[Check the APK](docs/VERIFYING.md) before you install it, or [build it from source](#build-from-source).

Needs Android 10 or newer on a 64-bit ARM phone (arm64-v8a), which nearly every recent phone is.

## How it protects you

```mermaid
flowchart LR
    you([You]) --> ui["App<br>screens, encrypted files"]
    ui <--> wallet["Isolated process<br>wallet2, keys<br><b>no internet, no files, no permissions</b>"]
    ui --> net["Network module<br>only the node you tapped"]
    net --> node[("Monero node<br>Tor or HTTPS")]
```

- **Wallet files** are encrypted with your password and wrapped again with a key from the phone's security hardware, so a
  copied file is useless elsewhere.
- **Your password** is asked before every payment, and before a seed or key is shown. The wallet locks itself.
- **The connection to a node:** HTTPS stops eavesdroppers, not someone who can intercept the connection. Use .onion for
  that ([why](docs/CONSENT.md#certificates)).
- **Screenshots** and the preview in the app switcher are blocked.
- **The build fails** if code outside the network module touches the network, or if a permission is added.

The permissions: internet, a sync service and its notification, the camera for QR codes, and hiding other apps' overlays.
The notification and the camera are optional.

Details: [threat model](THREAT_MODEL.md) · [architecture](docs/ARCHITECTURE.md) · [network consent](docs/CONSENT.md) ·
[report a vulnerability](SECURITY.md)

## Build from source

You need Linux, podman, JDK 21 and the Android SDK (packages: `SDK_PACKAGES` in [ci.yml](.github/workflows/ci.yml)).

```sh
git clone --recurse-submodules --shallow-submodules https://github.com/PintRocket/moneroid
cd moneroid
scripts/build-native.sh aarch64-linux-android all    # wallet2 in a pinned container, an hour or more
scripts/build.sh                                     # dist/moneroid-<version>-unsigned.apk
```

To check a published release against the source, see [docs/VERIFYING.md](docs/VERIFYING.md). Dev builds
(`./gradlew :app:assembleDebug`) use stagenet, Monero's free test coins, and install beside the release.

## Questions

<details><summary><b>Can I open my Monero GUI wallet?</b></summary><br>
Yes. Copy the <code>.keys</code> file to the phone and choose <i>Open wallet</i>, or restore from your seed. Exported files open in
Monero GUI and the CLI too.
</details>

<details><summary><b>Which node should I use?</b></summary><br>
Best is your own. A public node can't take your money or see your balance, but it sees your IP address unless you use Tor, and when you
sync and send. Moneroid lists none, so it doesn't push you to one.
</details>

<details><summary><b>How do I use Tor?</b></summary><br>
Install Orbot, start it, and enter its proxy address in Settings › Node. From then on every node is reached through it.
</details>

<details><summary><b>I forgot my password. Can you help?</b></summary><br>
No, nobody can. Restore the wallet from its seed and set a new password.
</details>

## Documentation

[Changelog](CHANGELOG.md) · [Architecture](docs/ARCHITECTURE.md) · [Threat model](THREAT_MODEL.md) · [Network consent](docs/CONSENT.md) ·
[Dependencies](docs/DEPENDENCIES.md) · [Screens](docs/UI.md) · [Verifying](docs/VERIFYING.md) · [Releasing](docs/RELEASING.md) ·
[Translating](docs/TRANSLATING.md)

## License and credits

[GPL-3.0-only](LICENSE). Built on [Monero](https://github.com/monero-project/monero) (BSD 3-Clause), with drawings from
[Monero GUI](https://github.com/monero-project/monero-gui) (BSD 3-Clause) and icons from
[Font Awesome Free](https://fontawesome.com). All notices are in the app under Settings › Info.

Moneroid is an independent project. It isn't affiliated with or endorsed by the Monero Project or GrapheneOS.
