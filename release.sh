#!/bin/bash
# Ein Befehl für ein neues Update:
#   ./release.sh
# Testet, baut das signierte APK, pusht Commits + Tag und veröffentlicht das GitHub-Release.
set -euo pipefail
P=$(cd "$(dirname "$0")" && pwd)
cd "$P"
REPO=buddy-ctrlhub/aldi-nachbucher
ASSET=aldi-nachbucher.apk
VCODE=$(sed -n 's/^versionCode=//p' app.properties | head -1)
VNAME=$(sed -n 's/^versionName=//p' app.properties | head -1)
[ -n "$VCODE" ] && [ -n "$VNAME" ] || { echo "app.properties unvollständig" >&2; exit 1; }
if [ -n "$(git status --porcelain)" ]; then
  echo "Bitte zuerst alle Änderungen committen (git status)." >&2
  exit 1
fi
bash ./test.sh
bash "$HOME/.buddy/work/.claude/skills/android-app/build-apk.sh" "$P"
mkdir -p build/release
cp build/app.apk "build/release/$ASSET"
git fetch origin main --quiet
if [ "$(git rev-parse HEAD)" != "$(git rev-parse origin/main)" ]; then
  git push origin main
fi
TAG="v$VNAME"
if ! git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
  git tag -a "$TAG" -m "Version $VNAME (Build $VCODE)"
  git push origin "$TAG"
fi
if gh release view "$TAG" -R "$REPO" >/dev/null 2>&1; then
  gh release upload "$TAG" "build/release/$ASSET" -R "$REPO" --clobber
else
  gh release create "$TAG" "build/release/$ASSET" -R "$REPO" \
    --title "$TAG" --notes "Version $VNAME (Build $VCODE)"
fi
echo "Release $TAG veröffentlicht: https://github.com/$REPO/releases/latest/download/$ASSET"
