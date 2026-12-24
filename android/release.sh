#!/bin/sh
# Builds the signed release APK. Asks for the key's password and saves it nowhere.
#   android/release.sh /path/to/release.p12
set -e
[ -f "$1" ] || { echo "usage: $0 /path/to/release.p12"; exit 1; }
MIDFRAME_KEYSTORE="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
cd "$(dirname "$0")"
trap 'stty echo' EXIT
trap 'exit 1' INT TERM
printf "Password of the release key: "
stty -echo
read -r MIDFRAME_KEYSTORE_PASSWORD
stty echo
echo
export MIDFRAME_KEYSTORE MIDFRAME_KEYSTORE_PASSWORD
# No daemon: it would keep the password in memory after the build.
./gradlew --no-daemon :app:assembleRelease
unset MIDFRAME_KEYSTORE_PASSWORD
python3 check_apk.py --signed app/build/outputs/apk/release/app-release.apk
