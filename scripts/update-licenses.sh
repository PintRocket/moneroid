#!/usr/bin/env bash
# Regenerates app/src/main/assets/licenses (Settings › Info › Third-party licenses) from the
# exact sources the build uses: the pinned Monero tree and the depends tarballs in
# native/.cache/sources (scripts/build-native.sh downloads and hash-checks them).
# Run after a Monero or dependency update; commit the result.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
src="$root/native/.cache/sources"
out="$root/app/src/main/assets/licenses"
m="$root/native/monero"
mkdir -p "$out"
fromtar() { # tarball member destination
    tar -xOf "$src/$1" "$2" > "$out/$3"
}
cp "$m/LICENSE" "$out/monero-LICENSE.txt"
cp "$m/external/db_drivers/liblmdb/LICENSE" "$out/lmdb-LICENSE.txt"
cp "$m/external/randomx/LICENSE" "$out/randomx-LICENSE.txt"
sed -n '1,12p' "$m/external/easylogging++/easylogging++.h" | sed 's|^// \{0,2\}||' > "$out/easylogging-NOTICE.txt"
fromtar boost_1_69_0.tar.gz boost_1_69_0/LICENSE_1_0.txt boost-LICENSE.txt
fromtar openssl-3.0.22.tar.gz openssl-3.0.22/LICENSE.txt openssl-LICENSE.txt
fromtar libsodium-1.0.18.tar.gz libsodium-1.0.18/LICENSE libsodium-LICENSE.txt
fromtar unbound-1.26.1.tar.gz unbound-1.26.1/LICENSE unbound-LICENSE.txt
fromtar expat-2.6.0.tar.bz2 expat-2.6.0/COPYING expat-LICENSE.txt
fromtar libiconv-1.15.tar.gz libiconv-1.15/COPYING.LIB libiconv-LICENSE.txt
# fontawesome-LICENSE.txt comes from scripts/update-icons.sh. monero-gui-LICENSE.txt is kept by hand: the build has no Monero GUI sources (docs/DEPENDENCIES.md).
# Java/Kotlin libraries, all Apache License 2.0 (same text as OpenSSL 3's LICENSE.txt).
cp "$out/openssl-LICENSE.txt" "$out/apache-2.0-LICENSE.txt"
cat > "$out/README.txt" <<'TXT'
Moneroid is licensed under the GNU GPL v3. It includes:

- Monero (BSD 3-Clause) with LMDB (OpenLDAP Public License), RandomX (BSD 3-Clause) and
  easylogging++ (MIT)
- Boost (Boost Software License 1.0), OpenSSL (Apache 2.0), libsodium (ISC),
  Unbound (BSD 3-Clause), Expat (MIT), GNU libiconv (LGPL 2 or later)
- AndroidX, Jetpack Compose, CameraX, Kotlin, kotlinx.coroutines, ZXing core (Apache 2.0)
- Roboto Mono font (Apache 2.0, roboto-LICENSE.txt)
- Icons from Font Awesome Free 5.15.3 by @fontawesome (https://fontawesome.com), CC BY 4.0
  (https://creativecommons.org/licenses/by/4.0/), scaled, coloured and some turned by 45 degrees
- Guide drawings redrawn from Monero GUI images (BSD 3-Clause, monero-gui-LICENSE.txt)
- The Monero symbol, by The Monero Project, CC BY-SA 4.0 (https://www.getmonero.org/legal/).
  Its use does not suggest endorsement by The Monero Project.
TXT
ls "$out"
