#!/bin/sh
# Builds the signed release APKs: the app, the town game and the game window. Asks for the key's password and saves it nowhere.
#   android/release.sh /path/to/release.p12
set -e
[ -f "$1" ] || { echo "usage: $0 /path/to/release.p12"; exit 1; }
MIDFRAME_KEYSTORE="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
cd "$(dirname "$0")"
trap 'stty echo' EXIT
trap 'exit 1' INT TERM
stty -echo
printf "Password of the release key: "
read -r MIDFRAME_KEYSTORE_PASSWORD
stty echo
echo
export MIDFRAME_KEYSTORE MIDFRAME_KEYSTORE_PASSWORD
# No daemon: it would keep the password in memory after the build.
./gradlew --no-daemon :app:assembleRelease :testgame:assembleRelease :app:assembleGamewindow
unset MIDFRAME_KEYSTORE_PASSWORD
app=app/build/outputs/apk/release/app-release.apk
town=testgame/build/outputs/apk/release/testgame-release.apk
window=app/build/outputs/apk/gamewindow/app-gamewindow.apk
python3 check_apk.py --signed $app
python3 check_apk.py --signed $town
python3 check_apk.py --gamewindow --signed $window
# publish <apk> <name>: under the name it is published with and its version, next to its checksum. A file of that version stays as it is,
# it may be published already. To make it again, delete it first.
publish() {
    version=$(sed -n 's/.*"versionName": "\(.*\)".*/\1/p' "$(dirname "$1")/output-metadata.json")
    file="$2-$version.apk"
    mkdir -p build/release
    [ ! -e "build/release/$file" ] || { echo "android/build/release/$file was there before and stays as it is"; return; }
    cp "$1" "build/release/$file"
    (cd build/release && shasum -a 256 "$file" > "$file.sha256" && cat "$file.sha256")
    echo "android/build/release/$file is ready"
}
publish $town midframe-town
publish $window midframe-game-window
