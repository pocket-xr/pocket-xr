#!/usr/bin/env bash
# Signs what the release workflow built: APKs with the release key, the Google Play bundle with the upload key. The build
# gave them throwaway signatures, which are replaced. The keys come from the environment and are deleted at the end.
# Usage: sign.sh <folder with app.apk, app.aab, mapping.txt, addon.apk or bridge.apk> <output folder>
set -euo pipefail

in=$1 out=$2
tools="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
umask 077
keys="$(mktemp -d)"
trap 'rm -rf "$keys"' EXIT
mkdir -p "$out"

: "${RELEASE_KEY_BASE64:?missing}" "${RELEASE_KEY_ALIAS:?missing}" "${RELEASE_KEY_PASSWORD:?missing}"
base64 -d <<< "$RELEASE_KEY_BASE64" > "$keys/release"

# "versionName versionCode" of an APK.
version() {
  "$tools/aapt2" dump badging "$1" | sed -nE "1s/.* versionCode='([0-9]+)' versionName='([0-9A-Za-z.-]+)'.*/\2 \1/p"
}

sign_apk() {
  "$tools/apksigner" sign --ks "$keys/release" --ks-key-alias "$RELEASE_KEY_ALIAS" \
    --ks-pass env:RELEASE_KEY_PASSWORD --key-pass env:RELEASE_KEY_PASSWORD --v4-signing-enabled false --out "$2" "$1"
}

if [ -f "$in/addon.apk" ]; then
  read -r name code <<< "$(version "$in/addon.apk")"
  sign_apk "$in/addon.apk" "$out/pocketxr-addon-$name.apk"
elif [ -f "$in/bridge.apk" ]; then
  read -r name code <<< "$(version "$in/bridge.apk")"
  sign_apk "$in/bridge.apk" "$out/pocketxr-glasses-bridge-$name.apk"
else
  read -r name code <<< "$(version "$in/app.apk")"
  # As the releases so far: 1.9.3 is pocketxr-1.9.3-362.apk, a test build pocketxr-1.9.0.1-xbx3dtest1.apk.
  base="pocketxr-$name"
  if [ -f "$in/app.aab" ]; then base="$base-$code"; fi
  sign_apk "$in/app.apk" "$out/$base.apk"
  if [ -f "$in/app.aab" ]; then
    : "${UPLOAD_KEY_BASE64:?missing}" "${UPLOAD_KEY_ALIAS:?missing}" "${UPLOAD_KEY_PASSWORD:?missing}"
    base64 -d <<< "$UPLOAD_KEY_BASE64" > "$keys/upload"
    cp "$in/app.aab" "$out/$base.aab"
    zip -q -d "$out/$base.aab" 'META-INF/MANIFEST.MF' 'META-INF/*.SF' 'META-INF/*.RSA'
    jarsigner -keystore "$keys/upload" -storepass:env UPLOAD_KEY_PASSWORD -keypass:env UPLOAD_KEY_PASSWORD \
      -sigalg SHA256withRSA -digestalg SHA-256 "$out/$base.aab" "$UPLOAD_KEY_ALIAS" > /dev/null
    cp "$in/mapping.txt" "$out/$base-mapping.txt"
  fi
fi
(cd "$out" && sha256sum pocketxr-* > SHA256SUMS && cat SHA256SUMS)
