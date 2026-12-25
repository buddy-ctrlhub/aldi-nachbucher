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
  "$P/java/com/buddyapps/aldinachbucher/RestParser.java" \
  "$P/java/com/buddyapps/aldinachbucher/CheckTiming.java" \
  "$P/java/com/buddyapps/aldinachbucher/SmsNotifyListener.java" \
  "$P/java/com/buddyapps/aldinachbucher/JsString.java" \
  "$P/java/com/buddyapps/aldinachbucher/ApiBooking.java" \
  "$P/java/com/buddyapps/aldinachbucher/Updater.java" \
  "$P/test/RestParserTest.java" "$P/test/CheckTimingTest.java" "$P/test/SmsNotifyTest.java" \
  "$P/test/JsStringTest.java" "$P/test/ApiBookingTest.java" "$P/test/UpdaterTest.java"
# org.json steckt in android.jar, nur die Klassen brauchen wir daraus - das Gerät nicht.
# Windows-Shells (Git Bash/MSYS) brauchen ';' als Klassenpfad-Trenner.
case "$(uname -s 2>/dev/null)" in MINGW*|MSYS*|CYGWIN*) SEP=';';; *) SEP=':';; esac
java -classpath "$OUT$SEP$JAR" RestParserTest
java -classpath "$OUT$SEP$JAR" CheckTimingTest
java -classpath "$OUT$SEP$JAR" com.buddyapps.aldinachbucher.SmsNotifyTest
java -classpath "$OUT$SEP$JAR" com.buddyapps.aldinachbucher.JsStringTest
java -classpath "$OUT$SEP$JAR" com.buddyapps.aldinachbucher.ApiBookingTest
java -classpath "$OUT$SEP$JAR" com.buddyapps.aldinachbucher.UpdaterTest

# Sicherheitsnetz (alaa): Rufnummer/Passwort dürfen nie in Prefs geschrieben werden.
if grep -RInE 'put(String|Long)\([[:space:]]*"(password|passwort|pw|loginPw|loginNum|num)"' "$P/java"; then
  echo "FAIL: Passwort/Rufnummer wird gespeichert" >&2
  exit 1
fi
echo "ok   kein Passwort/Rufnummer in Prefs"
