#!/usr/bin/env bash
# Puts the signed APK in a draft GitHub release. Nobody sees a draft until someone publishes it.
# Usage: draft.sh <signed folder> <app | test build | add-on | glasses bridge> <commit>
set -euo pipefail

dir=$1 what=$2 commit=$3
apk="$(basename "$dir"/*.apk .apk)"
flags=(--latest=false)
case "$what" in
  app) version=${apk#pocketxr-} version=${version%-*} tag="v$version" title="Pocket XR $version" flags=() ;;
  "test build") version=${apk#pocketxr-} tag="v$version" title="Pocket XR $version" flags+=(--prerelease) ;;
  add-on) version=${apk#pocketxr-addon-} tag="addon-v$version" title="Pocket XR add-on $version" ;;
  "glasses bridge")
    version=${apk#pocketxr-glasses-bridge-} tag="bridge-v$version" title="Pocket XR Glasses Bridge $version"
    flags+=(--prerelease) ;;
  *) echo "draft: what is '$what'?" >&2; exit 2 ;;
esac

state="$(gh release view "$tag" --json isDraft --jq .isDraft 2>/dev/null || true)"
if [ "$state" = false ]; then
  echo "draft: $tag is already published" >&2
  exit 1
fi
notes="$(mktemp)"
if [ "$what" = app ]; then
  # GitHub shows every line break in release notes, so the changelog's wrapped lines are joined again.
  awk -v v="## $version:" '
    index($0, "## ") == 1 { on = index($0, v) == 1; next }
    !on { next }
    /^ *$/ || /^ *- / || /^#/ { if (line != "") print line; line = $0; if (/^ *$/) print ""; next }
    { sub(/^ +/, ""); line = line == "" ? $0 : line " " $0 }
    END { if (line != "") print line }' CHANGELOG.md > "$notes"
  [ -s "$notes" ] || { echo "draft: CHANGELOG.md has no entry for $version" >&2; exit 1; }
else
  echo "$title, from $commit. Notes to be written before it is published." > "$notes"
fi
grep "$apk.apk\$" "$dir/SHA256SUMS" > SHA256SUMS
if [ "$state" = true ]; then gh release delete "$tag" --yes; fi
gh release create "$tag" "$dir/$apk.apk" SHA256SUMS --draft --target "$commit" --title "$title" --notes-file "$notes" "${flags[@]}"
echo "The draft of $tag is ready to look at and publish." >> "$GITHUB_STEP_SUMMARY"
