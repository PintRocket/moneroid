# Releasing

For the maintainer. The release key stays with the maintainer: no script, CI job or other person ever needs it.

## Once, before the first release

- [x] `info_source_url` in `app/src/main/res/values/strings.xml` is the repository's address. Without it Settings › Info hides
      "Source code" and "Report a bug", and `scripts/build.sh --sign` stops.
- [x] `info_donate_address` is the address Settings › Info shows under "Donations".
- [x] Release key created, with two offline backups. A lost key means nobody can update the app any more.
- [x] Certificate fingerprint in [VERIFYING.md](VERIFYING.md).
- [ ] GitHub: private vulnerability reporting on (Settings › Security), description, topics and
      `art/social-preview.png` set.

## Every release

1. `scripts/check-monero-release.sh`: is the pinned Monero version still the newest?
2. Raise `versionCode` and `versionName` in `app/build.gradle.kts`. Fill in `CHANGELOG.md` and
   `fastlane/metadata/android/*/changelogs/<versionCode>.txt`. Commit.
3. Run the tests (CONTRIBUTING.md), then `scripts/verify-reproducible.sh`. Run `./gradlew --stop` in between.
   Push, and wait until the CI run is green: it builds with an empty Gradle cache.
4. `MONEROID_COMMIT=$(git rev-parse HEAD) scripts/build.sh`, then sign `dist/moneroid-<version>-unsigned.apk` on the computer
   that holds the key, with `apksigner` from the Android SDK build tools (it asks for the password):
   `apksigner sign --ks moneroid-release.p12 --ks-key-alias moneroid --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --alignment-preserved true --out moneroid-<version>.apk moneroid-<version>-unsigned.apk`.
   Without `--alignment-preserved true` apksigner moves the files inside the APK, and the comparison in
   [VERIFYING.md](VERIFYING.md) fails. Run that comparison on the signed APK.
   Check the fingerprint against [VERIFYING.md](VERIFYING.md) and write the signed APK's SHA-256 into `SHA256SUMS`.
   If the key is on the build machine, `scripts/build.sh --sign <keystore>` does all of this.
5. Test the **signed APK** on a phone. It is minified and uses mainnet, unlike dev builds:
   - create a wallet, close the app, open the wallet again
   - restore a second wallet from its seed; the address is the same
   - connect to a node, directly and through Tor, and sync
   - receive a small amount, then send it back; compare with a block explorer or Monero GUI
   - export the wallet files and open them in Monero GUI
   - scan a QR code; let the auto-lock run out
6. Tag and publish: `git tag -s v<version> && git push origin v<version>`. Attach the signed APK and `SHA256SUMS`
   to the GitHub release, with the changelog and the commit in the text.
