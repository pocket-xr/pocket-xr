#!/usr/bin/env bash
# Checks signed release files: the right keys, the NPU parts, 16 KB pages for Google Play, and the AI 3D model in both.
# Usage: check.sh <folder>        RELEASE_CERT and UPLOAD_CERT replace the real keys' SHA-256 when trying stand-in keys.
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"
tools="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
# README.md and docs/PLAY.md.
release_cert=${RELEASE_CERT:-33ead4cdfac9571696abcb2aea4465891c30ed1d82571278a4a54b870ba293ad}
upload_cert=${UPLOAD_CERT:-79d9cb0099991ac7d67aaccfdbbd5ba96270fba3817dd6967cd31048d93e2083}
model=4ac66ef67f48098cac87592ce8bb9accc89f7d3b45925e97bf5442a8932e8032
bad() { echo "check: $*" >&2; exit 1; }

cd "$1"
shopt -s nullglob
apks=(*.apk)
[ ${#apks[@]} = 1 ] || bad "expected one APK, found ${#apks[@]}"
apk=${apks[0]}
certs="$("$tools/apksigner" verify --print-certs "$apk")"
[ "$(grep -c 'certificate SHA-256 digest' <<< "$certs")" = 1 ] || bad "$apk does not have exactly one signer"
grep -q "certificate SHA-256 digest: $release_cert" <<< "$certs" || bad "$apk is not signed with the release key"
"$tools/zipalign" -c -P 16 4 "$apk" || bad "$apk is not aligned"

if [[ "$apk" != pocketxr-addon-* && "$apk" != pocketxr-glasses-bridge-* ]]; then
  bash "$here/check-npu.sh" "$apk"
  [ "$(unzip -p "$apk" assets/ai3d/dav2s_224x126_fp16.tflite | sha256sum | cut -d' ' -f1)" = "$model" ] || bad "AI 3D model in $apk"
fi
for aab in *.aab; do
  jarsigner -verify "$aab" | grep -q '^jar verified' || bad "$aab does not verify"
  [ -z "$(jarsigner -verify "$aab" | grep -i 'unsigned entries' || true)" ] || bad "$aab has unsigned entries"
  got="$(keytool -printcert -jarfile "$aab" | sed -n 's/.*SHA256: //p' | tr -d ': ' | tr 'A-F' 'a-f')"
  [ "$got" = "$upload_cert" ] || bad "$aab is not signed with the upload key"
  bash "$here/check-16kb.sh" "$aab"
  [ "$(unzip -p "$aab" base/assets/ai3d/dav2s_224x126_fp16.tflite | sha256sum | cut -d' ' -f1)" = "$model" ] || bad "AI 3D model in $aab"
done
sha256sum -c SHA256SUMS
echo "check: OK"
