# Release-tag signing keys

`luigi1111.asc` signs Monero's release tags. Fingerprint:

    8777 AB8F 778E E894 87A2  F8E7 F4AC A018 3641 E010

The key was copied from upstream `utils/gpg_keys/`. That is the same repository it
verifies, so **check the fingerprint independently** (e.g. getmonero.org, keyservers,
other maintainers' signatures) before relying on it. `scripts/verify-monero-tag.sh`
verifies the submodule's tag against this file only, never against keys fetched at
build time.
