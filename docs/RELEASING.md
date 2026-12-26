# Releasing

For the maintainer. The release key stays with the maintainer: no script, CI job or other person ever needs it.

## Once, before the first release

- [x] `info_source_url` in `app/src/main/res/values/strings.xml` is the repository's address. Without it Settings › Info hides
      "Source code" and "Report a bug", and `scripts/build.sh --sign` stops.
- [x] `info_donate_address` is the address Settings › Info shows under "Donations".
- [x] Release key created, with two offline backups. A lost key means nobody can update the app any more.
- [x] Certificate fingerprint in [VERIFYING.md](VERIFYING.md).
- [x] GitHub: private vulnerability reporting on (Settings › Security), description, topics and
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
6. Tag the commit the APK was built from, and push the tag before creating the release:
   `git tag -s v<version> <commit> && git tag -v v<version> && git push origin v<version>`.
   In GitHub's release form pick that existing tag: a tag created in the form is not signed. Never move a published tag.
   Attach the signed APK and `SHA256SUMS`, with the changelog and the commit in the text.

## F-Droid

F-Droid builds each new tag itself, with the recipe `metadata/com.moneroid.wallet.yml` in
[fdroiddata](https://gitlab.com/fdroid/fdroiddata). It publishes the APK from the GitHub release if its own build is
identical. For that:

- `versionCode` and `versionName` in `app/build.gradle.kts` stay plain values.
- The tag is `v<version>`, on the commit the APK was built from, and the attached APK is `moneroid-<version>.apk`.
- New packages in `native/Containerfile`, and new NDK or CMake versions, go into the recipe too.
