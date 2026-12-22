#!/bin/bash
# Tests für die reine Parser-Logik (läuft auf dem normalen JVM, ohne Android-Gerät).
# Needs org.json on the classpath - the Android SDK's android.jar is enough.
set -euo pipefail
P=$(cd "$(dirname "$0")" && pwd)
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
JAR=$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1 || true)
[ -z "$JAR" ] && JAR=$(ls "$SDK"/android-*/android.jar 2>/dev/null | sort -V | tail -1 || true)
[ -n "$JAR" ] || { echo "android.jar not found under $SDK" >&2; exit 1; }

OUT=$P/build/test
rm -rf "$OUT" && mkdir -p "$OUT"
javac -classpath "$JAR" -d "$OUT" \
  "$P/java/com/buddyapps/aldinachbucher/RestParser.java" "$P/test/RestParserTest.java"
# org.json steckt in android.jar, nur die Klassen brauchen wir daraus - das Gerät nicht.
java -classpath "$OUT:$JAR" RestParserTest
