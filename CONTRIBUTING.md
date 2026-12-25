# Contributing

Bug reports, translations, documentation and code are all welcome.

- **Bugs:** use the issue form. Leave out seeds, keys, passwords, addresses and transaction IDs.
- **Vulnerabilities:** not in a public issue, see [SECURITY.md](SECURITY.md).
- **Translations:** see [docs/TRANSLATING.md](docs/TRANSLATING.md).
- **Larger changes:** open an issue first, so nobody writes code that can't be merged.

## Rules

The build enforces most of them.

1. No new dependency, permission or network request without the maintainer's agreement in an issue.
2. Only `:network` touches the network, and only after the user taps a node.
3. The wallet process stays isolated: no permissions, no files, no sockets.
4. No analytics, crash reporting, Google services or other third-party services.
5. Secrets live in arrays that are cleared after use, and are never logged.
6. Upstream Monero code stays as it is. Build fixes go into `native/patches`.
7. Icons come from Font Awesome Free (`scripts/update-icons.sh`), as in Monero GUI.

## Set up

You need Linux, podman, JDK 21, and the Android SDK with the packages listed as `SDK_PACKAGES` in
[`.github/workflows/ci.yml`](.github/workflows/ci.yml).

```sh
git submodule update --init --recursive --depth 1    # Monero's source, at the pinned release
scripts/build-native.sh aarch64-linux-android all    # wallet2 and its libraries; an hour or more, once
./gradlew :app:assembleDebug                         # the dev build
```

Dev builds use **stagenet** (free test coins) and install beside a release as `com.moneroid.wallet.dev`.
Release builds use **mainnet**. An arm64 phone is needed: there is no emulator build.

## Before a pull request

```sh
./gradlew :core:test :crypto-storage:testDebugUnitTest :network:testDebugUnitTest :wallet-service:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug
```

- Add tests with the code. Say in the pull request what you tried on a phone.
- Add new texts to both `values/strings.xml` and `values-de/strings.xml`.
- Keep files small and in the module they belong to ([docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)). Follow the
  naming and patterns of the code around yours, and reuse what is there before adding files or dependencies.
- Contributions are licensed under GPL-3.0-only, like the rest.
