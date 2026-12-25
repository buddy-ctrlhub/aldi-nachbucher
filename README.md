# ALDI-Nachbucher

[![APK herunterladen](https://img.shields.io/badge/APK_Herunterladen-202B78?style=for-the-badge&logo=android&logoColor=white)](https://github.com/buddy-ctrlhub/aldi-nachbucher/releases/latest/download/aldi-nachbucher.apk)

Deutsch · [English](README.en.md) · [العربية](README.ar.md)

Eine kleine Android-App für ALDI-TALK-Kunden mit „Unendlich nachbuchen": Sie liest dein Restvolumen direkt aus dem Kundenportal und bucht automatisch das kostenlose +1 GB nach, sobald weniger als 1 GB übrig ist – im Hintergrund, ohne dass du die ALDI-TALK-App öffnen musst.

## Warum es das gibt

Bei „Unendlich nachbuchen" gibt dir ALDI TALK unbegrenzt oft 1 GB gratis – aber nur, wenn du unter 1 GB bist und es selbst buchst. Wer das mehrmals am Tag braucht, tippt sich die Finger wund: App auf, Knopf suchen, Bestätigungscode abtippen. Diese App erledigt das für dich.

## Funktionen

- **Restvolumen** live aus dem ALDI-TALK-Kundenportal (Text und API)
- **Automatisches Nachbuchen** des kostenlosen +1 GB unter 1 GB – Aufladen, Käufe, Optionen und Tarifwechsel sind hart gesperrt
- **Per API nachbuchen**: wiederholt auf Knopfdruck genau einen zuvor nach dem Gratis-Klick beobachteten Buchungsaufruf (nur ALDI-HTTPS, nur POST, kein Kosten-Muster, Restprüfung vorher und danach, keine automatische Wiederholung)
- **Bestätigungscode (OTP)**: liest sie bei Bedarf aus der SMS-Benachrichtigung und trägt ihn ein
- **Anmeldung über eigene Felder**: Rufnummer und Passwort werden unsichtbar in das Portal gespiegelt – das Passwort wird nie gespeichert
- **Widget und Schnell-Einstellungs-Kachel**: Restvolumen auf dem Startbildschirm und im Vorhang
- **Verlaufs-Kurve**: Restvolumen über die Zeit
- **Netz-Anzeige**: Datenverbrauch live; Download, Upload und Ping nur auf Knopfdruck („Messen“), damit die App beim Surfen kein Netz und keine Daten wegnimmt
- **Hintergrunddienst** mit Autostart nach einem Neustart
- **Hilfe bei Android-Blockaden**: Anleitung mit Direktsprung in die App-Info (Xiaomi, HyperOS, Play Protect)

## Updates

Die App prüft höchstens alle 6 Stunden (und auf Knopfdruck in den Einstellungen unter „Nach Updates suchen“) das neueste GitHub-Release. Gibt es eine neue Version, lädt sie das APK in den Cache und öffnet direkt den Android-Installer – ein Tipp auf „Aktualisieren“ genügt. Einmalig muss Android dafür „Aus dieser Quelle zulassen“ erlauben; danach läuft es automatisch weiter.

## Wie es gebaut ist

| Baustein | Aufgabe |
| --- | --- |
| `MainActivity` | Ruhiger Hauptbildschirm (Restvolumen, Netzwerte, ein Knopf); Einstellungen als eigenes Blatt für Konto, Automatik, Berechtigungen, API-Mitschnitt und Protokoll |
| `MonitorService` | Vordergrunddienst: prüft das Restvolumen leicht per API (nahe 1 GB alle 30–60 s, sonst alle 2–30 Minuten; bei Mobilfunk-Datenverkehr sofort), lädt die Portalseite nur zum Nachbuchen und entlädt sie danach wieder |

Anmeldung und Nachbuchen laufen über JavaScript in der WebView: Formularfelder werden mit echten Input-Events gefüllt, Knöpfe mit einer vollen Pointer-Event-Kette gedrückt – so, wie ein Finger es täte. Der Bestätigungscode kommt aus der SMS-Benachrichtigung.

## Berechtigungen

| Berechtigung | Wofür |
| --- | --- |
| `INTERNET` | das ALDI-Portal |
| Benachrichtigungszugriff | Bestätigungscode aus der SMS-Benachrichtigung |
| `FOREGROUND_SERVICE(_SPECIAL_USE)` | die Überwachung im Hintergrund |
| `POST_NOTIFICATIONS` | die Benachrichtigung des Dienstes |
| `RECEIVE_BOOT_COMPLETED` | Autostart nach Neustart |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Dauerbetrieb unter Samsung erlauben |

## Datenschutz

Alles bleibt auf dem Gerät: kein Konto bei uns, kein Tracking, keine Analyse. Die Update-Prüfung fragt höchstens alle 6 Stunden `api.github.com` nach dem neuesten Release; das APK kommt nur von GitHub. Rufnummer und Passwort werden nur während der Anmeldung im Speicher gehalten und nie gespeichert oder protokolliert. Die App steht in keiner Verbindung zu ALDI oder ALDI TALK – sie nutzt nur das offizielle Kundenportal, in das du dich selbst anmeldest.

## Selbst bauen

Am einfachsten mit den Skripten im Repo: `./build-fdroid.sh` erzeugt `build/app-unsigned.apk`, `./build-aab.sh` ein Play-Bundle, `./test.sh` prüft die Parser-Logik und die OTP-Erkennung. Oder von Hand: du brauchst JDK 17, die Android-Build-Tools (`aapt2`, `d8`, `apksigner`) und ein `android.jar`. Ohne Gradle:

1. Ressourcen kompilieren: `aapt2 compile --dir res -o res.zip`
2. Verknüpfen: `aapt2 link -I android.jar --manifest AndroidManifest.xml --java gen -o base.apk res.zip`
3. Java übersetzen: `javac --release 8 -classpath android.jar -d classes $(find java gen -name '*.java')`
4. Dexen: `d8 --min-api 26 --lib android.jar --output dex $(find classes -name '*.class')`
5. `classes.dex` in `base.apk` packen und mit `apksigner` signieren

`app.properties` enthält `versionCode`, `versionName` und `minSdk`. Für ein neues Update: Version in `app.properties` anheben, committen, dann `./release.sh` – testet, baut, pusht und veröffentlicht das Release mit `aldi-nachbucher.apk`.

## Lizenz

MIT, siehe [LICENSE](LICENSE).

---

Made with passion by Buddy
