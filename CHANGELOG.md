# Changelog

Newest first. Versions follow [semantic versioning](https://semver.org).

## 0.1.0

First public release, for mainnet, arm64-v8a, Android 10 and newer.

- **Wallets:** create, restore (seed, keys, view-only, multisig seed), open and export Monero GUI and CLI wallet files,
  several wallets, accounts and subaddresses.
- **Nodes:** your own or public ones, HTTPS or .onion, through Tor or another SOCKS proxy if you enter one. Nothing connects
  until you tap a node.
- **Payments:** several recipients, coin control, payment requests and QR codes, contacts, searchable history with
  transaction details as in Monero GUI, merchant view.
- **Advanced:** payment, spend and reserve proofs, message and file signing, air-gapped signing, multisig (experimental).
- **Security:** Monero's wallet2 in an isolated process, wallet files wrapped with a hardware-backed key, auto-lock,
  hidden balances, device security checks, network log, no overlays or autofill, a warning about high fees.
- English and German, light and dark theme.
- Built from Monero v0.18.5.5.
