#!/bin/sh
# Builds the signed release APKs, the app and the town game. Asks for the key's password and saves it nowhere.
#   android/release.sh /path/to/release.p12
set -e
[ -f "$1" ] || { echo "usage: $0 /path/to/release.p12"; exit 1; }
MIDFRAME_KEYSTORE="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
cd "$(dirname "$0")"
rm -f build/release/midframe-town-*
trap 'stty echo' EXIT
trap 'exit 1' INT TERM
stty -echo
printf "Password of the release key: "
read -r MIDFRAME_KEYSTORE_PASSWORD
stty echo
echo
export MIDFRAME_KEYSTORE MIDFRAME_KEYSTORE_PASSWORD
# No daemon: it would keep the password in memory after the build.
./gradlew --no-daemon :app:assembleRelease :testgame:assembleRelease
unset MIDFRAME_KEYSTORE_PASSWORD
python3 check_apk.py --signed app/build/outputs/apk/release/app-release.apk
python3 check_apk.py --signed testgame/build/outputs/apk/release/testgame-release.apk
# The town game under the name it is published with, next to its checksum.
town="midframe-town-$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' testgame/build.gradle.kts).apk"
mkdir -p build/release
cp testgame/build/outputs/apk/release/testgame-release.apk "build/release/$town"
(cd build/release && shasum -a 256 "$town" > "$town.sha256" && cat "$town.sha256")
echo "android/build/release/$town is ready"
