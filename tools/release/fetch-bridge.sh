#!/usr/bin/env bash
# Gets the Glasses Bridge that is waiting to be signed and checks that it is the one asked for.
#
# The bridge holds VITURE's SDK, whose licence allows it only inside the finished app, so GitHub can't build it. It is
# built on the owner's PC and put in a draft release, which only people who can write to this repository see. It never
# goes into a workflow artifact: anyone signed in to GitHub can download those from a public repository.
# Usage: fetch-bridge.sh <version> <SHA-256 of the APK> <output folder>
set -euo pipefail

version=$1 sha=$2 out=$3
bad() { echo "bridge: $*" >&2; exit 1; }
[[ "$version" =~ ^[0-9]+(\.[0-9]+)+$ ]] || bad "'$version' is not a version"
[[ "$sha" =~ ^[0-9a-f]{64}$ ]] || bad "the SHA-256 is 64 lower-case hex digits"

mkdir -p "$out"
gh release download "bridge-unsigned-v$version" --dir "$out" --pattern bridge.apk
echo "$sha  $out/bridge.apk" | sha256sum -c - || bad "the APK in the draft is not the one asked for"

tools="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
about="$("$tools/aapt2" dump badging "$out/bridge.apk" | sed -n 1p)"
[[ "$about" == *"name='com.hayeco.pocketxr.bridge'"* ]] || bad "not the Glasses Bridge: $about"
[[ "$about" == *"versionName='$version'"* ]] || bad "not version $version: $about"
permissions="$("$tools/aapt2" dump permissions "$out/bridge.apk")"
[[ "$permissions" != *android.permission.INTERNET* ]] || bad "the bridge asks for internet access"
echo "- $about"
