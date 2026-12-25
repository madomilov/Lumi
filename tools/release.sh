#!/usr/bin/env bash
# Builds the Lumi that goes to phones, signed with Lumi's own key: build/Lumi-<version>.apk
# Raise lumiVersion in app/build.gradle.kts first. Extra words go to Gradle, such as -PlumiVersion=0.3.0
#
# The key is in a folder outside the repo (LUMI_KEY), with three files:
#   lumi.jks      the key. Keep a copy somewhere safe: without it, nobody can update Lumi any more.
#   password.txt  its password
#   lineage       the first key, the one of this PC, vouching for this one. Phones with an older
#                 Lumi take the new key as a normal update because of it.
set -euo pipefail
cd "$(dirname "$0")/.."
key="${LUMI_KEY:-$HOME/Lumi key}"
if command -v cygpath >/dev/null; then key="$(cygpath -m "$key")"; fi
[ -f "$key/lumi.jks" ] || { echo "There's no key in $key"; exit 1; }
sdk="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
java="${JAVA_HOME:-C:/Program Files/Android/Android Studio/jbr}/bin/java"
signer="$(ls "$sdk"/build-tools/*/lib/apksigner.jar | sort -V | tail -1)"

tools/gradle.sh :app:assembleRelease -q "$@"
built=app/build/outputs/apk/release/app-release.apk
version=$(sed -nE 's/.*"versionName": "([^"]+)".*/\1/p' app/build/outputs/apk/release/output-metadata.json)
out="build/Lumi-$version.apk"
mkdir -p build
# Android 9 and up read version 3 signatures, and only those can change keys. Lumi needs Android 10.
"$java" -jar "$signer" sign --v1-signing-enabled false --v2-signing-enabled false \
  --lineage "$key/lineage" --rotation-min-sdk-version 28 \
  --ks "$key/lumi.jks" --ks-pass "file:$key/password.txt" --out "$out" "$built"
"$java" -jar "$signer" verify --min-sdk-version 29 "$out"
rm -f "$out.idsig"
echo "$out"
