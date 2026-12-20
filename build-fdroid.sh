#!/bin/bash
# Unsigned build for F-Droid / IzzyOnDroid (fdroidserver signs the result itself).
# Local signed builds still use build-apk.sh from Buddy's toolchain.
#
# Works with both SDK layouts:
#   $ANDROID_HOME/platforms/android-XX/android.jar   (standard)
#   $ANDROID_HOME/android-XX/android.jar            (Buddy on-phone toolchain)
set -euo pipefail
P=$(cd "$(dirname "$0")" && pwd)
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
OUT=$P/build

JAR=$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1 || true)
if [ -z "$JAR" ]; then
  JAR=$(ls "$SDK"/android-*/android.jar 2>/dev/null | sort -V | tail -1 || true)
fi
[ -n "$JAR" ] || { echo "android.jar not found under $SDK" >&2; exit 1; }

BT=$(ls -d "$SDK"/build-tools/*/ 2>/dev/null | sort -V | tail -1 || true)

# Pick a working aapt2/d8: some toolchains ship wrappers that need files
# which are not present. Try PATH first, then the SDK's build-tools.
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
if ! works "$D8"; then
  D8="${BT}d8"
fi
works "$D8" || { echo "no working d8 found" >&2; exit 1; }

command -v javac >/dev/null || { echo "javac missing" >&2; exit 1; }
command -v python3 >/dev/null || { echo "python3 missing" >&2; exit 1; }

prop() { [ -f "$P/app.properties" ] && sed -n "s/^$1=//p" "$P/app.properties" | head -1 || true; }
VCODE=$(prop versionCode); VCODE=${VCODE:-1}
VNAME=$(prop versionName); VNAME=${VNAME:-1.0}
MINSDK=$(prop minSdk); MINSDK=${MINSDK:-26}
TARGET=$(basename "$(dirname "$JAR")" | sed -n 's/.*android-\([0-9]*\).*/\1/p')
TARGET=${TARGET:-36}

rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "1/4 Resources"
RES=()
if [ -d "$P/res" ] && [ -n "$(ls -A "$P/res")" ]; then
  "$AAPT2" compile --dir "$P/res" -o "$OUT/res.zip"
  RES=("$OUT/res.zip")
fi
ASSETS=()
[ -d "$P/assets" ] && ASSETS=(-A "$P/assets")
"$AAPT2" link -I "$JAR" --manifest "$P/AndroidManifest.xml" \
  --min-sdk-version "$MINSDK" --target-sdk-version "$TARGET" \
  --version-code "$VCODE" --version-name "$VNAME" \
  "${ASSETS[@]}" --java "$OUT/gen" -o "$OUT/base.apk" "${RES[@]}"

echo "2/4 Java"
javac --release 8 -classpath "$JAR" -Xlint:-options -encoding UTF-8 -nowarn \
  -d "$OUT/classes" $(find "$P/java" "$OUT/gen" -name '*.java')

echo "3/4 Dex"
"$D8" --release --min-api "$MINSDK" --lib "$JAR" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

echo "4/4 Package (unsigned)"
python3 - "$OUT/base.apk" "$OUT/dex/classes.dex" "$OUT/app-unsigned.apk" <<'EOF'
import sys, zipfile
src, dex, dst = sys.argv[1:]
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w") as zout:
    entries = [(i, zin.read(i.filename)) for i in zin.infolist()]
    entries.append((zipfile.ZipInfo("classes.dex"), open(dex, "rb").read()))
    entries[-1][0].compress_type = zipfile.ZIP_DEFLATED
    for info, data in entries:
        out = zipfile.ZipInfo(info.filename, date_time=info.date_time)
        out.compress_type = info.compress_type
        out.external_attr = info.external_attr
        if out.compress_type == zipfile.ZIP_STORED:
            start = zout.fp.tell() + 30 + len(out.filename.encode())
            out.extra = b"\0" * ((-start) % 4)
        zout.writestr(out, data)
EOF

echo "Built $OUT/app-unsigned.apk (version $VNAME / $VCODE)"
