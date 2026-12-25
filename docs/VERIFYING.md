# Verifying a release

Moneroid's release APK is reproducible: the same source builds the same unsigned APK, byte for
byte. A signed release differs from it only by the signature, so anyone can check that a release
was built from the published source.

## 1. Build from source

```sh
git clone --recurse-submodules --shallow-submodules https://github.com/PintRocket/moneroid && cd moneroid
git checkout <release tag>
scripts/build-native.sh aarch64-linux-android all   # pinned container; checks the Monero tag signature
MONEROID_COMMIT=$(git rev-parse HEAD) scripts/build.sh   # dist/moneroid-<version>-unsigned.apk
```

The commit is shown in Settings › Info, so it is part of the APK: without `MONEROID_COMMIT` the result differs.

Requirements: podman, JDK 21, the Android SDK packages listed in `.github/workflows/ci.yml`
(`SDK_PACKAGES`). The build may take an hour or more the first time (the native dependencies).

## 2. Compare with the signed release

Copy the release's signature onto your unsigned build, then compare the bytes. With
[apksigcopier](https://github.com/obfusk/apksigcopier) (the tool F-Droid uses):

```sh
apksigcopier compare moneroid-<version>.apk --unsigned dist/moneroid-<version>-unsigned.apk && echo identical
```

Without it: `apksigner verify --print-certs moneroid-<version>.apk` shows the signing certificate;
unzip both APKs and compare every entry except `META-INF/` and the APK signing block.

If they differ, `diffoscope moneroid-<version>.apk dist/moneroid-<version>-unsigned.apk` shows
where. Please report a difference as an issue.

## 3. Signing certificate

The maintainer alone holds the release key (docs/ARCHITECTURE.md "Signing key custody"). Its
SHA-256 certificate fingerprint is:

```
43:2D:44:EF:12:B8:7E:4C:38:81:2B:23:5F:0D:74:B6:59:3E:39:23:E3:B1:27:A8:C9:D9:6D:C5:E8:06:31:06
```

`apksigner verify --print-certs moneroid-<version>.apk` prints the same value in small letters without colons:

```
432d44ef12b87e4c38812b235f0d74b6593e3923e3b127a8c9d96dc5e8063106
```

If it shows anything else, the APK is not from the maintainer: don't install it.
