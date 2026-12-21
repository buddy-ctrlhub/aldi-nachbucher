#!/bin/bash
# Build a signed Android App Bundle (.aab) for Google Play, without Gradle.
# Needs: android.jar, aapt2 (with --proto-format), javac, d8, jarsigner, java, curl, python3.
# bundletool is downloaded (pinned) into $HOME/.cache if it is not there.
set -euo pipefail
P=$(cd "$(dirname "$0")" && pwd)
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
OUT=$P/build
BT=$(ls -d "$SDK"/build-tools/*/ 2>/dev/null | sort -V | tail -1 || true)
BUNDLETOOL=${BUNDLETOOL:-$HOME/.cache/bundletool.jar}
BUNDLETOOL_URL=https://github.com/google/bundletool/releases/download/1.18.3/bundletool-all-1.18.3.jar

JAR=$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1 || true)
[ -z "$JAR" ] && JAR=$(ls "$SDK"/android-*/android.jar 2>/dev/null | sort -V | tail -1 || true)
[ -n "$JAR" ] || { echo "android.jar not found under $SDK" >&2; exit 1; }

works() {
  [ -n "$1" ] && [ -x "$1" ] || return 1
  "$1" version >/dev/null 2>&1 || "$1" --version >/dev/null 2>&1
}
AAPT2=$(command -v aapt2 || true)
if ! works "$AAPT2"; then
  AAPT2=/usr/bin/aapt2
  works "$AAPT2" || AAPT2="${BT}aapt2"
fi
works "$AAPT2" || { echo "no working aapt2 found" >&2; exit 1; }
D8=$(command -v d8 || true)
if ! works "$D8"; then D8="${BT}d8"; fi
works "$D8" || { echo "no working d8 found" >&2; exit 1; }

if [ ! -f "$BUNDLETOOL" ]; then
  mkdir -p "$(dirname "$BUNDLETOOL")"
  curl -fsSL -o "$BUNDLETOOL" "$BUNDLETOOL_URL"
fi

prop() { [ -f "$P/app.properties" ] && sed -n "s/^$1=//p" "$P/app.properties" | head -1 || true; }
VCODE=$(prop versionCode); VCODE=${VCODE:-1}
VNAME=$(prop versionName); VNAME=${VNAME:-1.0}
MINSDK=$(prop minSdk); MINSDK=${MINSDK:-26}
TARGET=$(basename "$(dirname "$JAR")" | sed -n 's/.*android-\([0-9]*\).*/\1/p')
TARGET=${TARGET:-36}

rm -rf "$OUT/aab"; mkdir -p "$OUT/aab/gen" "$OUT/aab/classes" "$OUT/aab/dex" "$OUT/aab/module/base"

echo "1/5 Resources (proto)"
RES=()
if [ -d "$P/res" ] && [ -n "$(ls -A "$P/res")" ]; then
  "$AAPT2" compile --dir "$P/res" -o "$OUT/aab/res.zip"
  RES=("$OUT/aab/res.zip")
fi
ASSETS=()
[ -d "$P/assets" ] && ASSETS=(-A "$P/assets")
"$AAPT2" link --proto-format -I "$JAR" --manifest "$P/AndroidManifest.xml" \
  --min-sdk-version "$MINSDK" --target-sdk-version "$TARGET" \
  --version-code "$VCODE" --version-name "$VNAME" \
  "${ASSETS[@]}" --java "$OUT/aab/gen" -o "$OUT/aab/base-proto.apk" "${RES[@]}"

echo "2/5 Java"
javac --release 8 -classpath "$JAR" -Xlint:-options -encoding UTF-8 -nowarn \
  -d "$OUT/aab/classes" $(find "$P/java" "$OUT/aab/gen" -name '*.java')

echo "3/5 Dex"
"$D8" --release --min-api "$MINSDK" --lib "$JAR" --output "$OUT/aab/dex" \
  $(find "$OUT/aab/classes" -name '*.class')

echo "4/5 Module"
python3 - "$OUT/aab/base-proto.apk" "$OUT/aab/module/base" "$OUT/aab/dex/classes.dex" <<'EOF'
import shutil, sys, zipfile
src, moddir, dex = sys.argv[1:]
with zipfile.ZipFile(src) as z:
    for name in z.namelist():
        if name == "AndroidManifest.xml":
            target = f"{moddir}/manifest/AndroidManifest.xml"
        elif name == "resources.pb":
            target = f"{moddir}/resources.pb"
        elif name.startswith("res/"):
            target = f"{moddir}/{name}"
        else:
            continue
        import os
        os.makedirs(os.path.dirname(target), exist_ok=True)
        with z.open(name) as fi, open(target, "wb") as fo:
            shutil.copyfileobj(fi, fo)
import os
os.makedirs(f"{moddir}/dex", exist_ok=True)
shutil.copyfile(dex, f"{moddir}/dex/classes.dex")
EOF
(cd "$OUT/aab/module" && python3 -c "
import zipfile, os
with zipfile.ZipFile('../base.zip', 'w', zipfile.ZIP_DEFLATED) as z:
    for root, _, files in os.walk('base'):
        for f in files:
            p = os.path.join(root, f)
            z.write(p, os.path.relpath(p, 'base'))
")

echo "5/5 Bundle"
java -jar "$BUNDLETOOL" build-bundle --modules="$OUT/aab/base.zip" --output="$OUT/app.aab"

# Sign with the upload key if there is one (Play requires a signed bundle).
KEYDIR=$HOME/.buddy/keys
if [ -f "$KEYDIR/apps.jks" ] && command -v jarsigner >/dev/null; then
  jarsigner -keystore "$KEYDIR/apps.jks" \
    -storepass "$(cat "$KEYDIR/password")" -keypass "$(cat "$KEYDIR/password")" \
    "$OUT/app.aab" apps >/dev/null
fi
echo "Built $OUT/app.aab ($VNAME / $VCODE)"
