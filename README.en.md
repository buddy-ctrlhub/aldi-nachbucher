# ALDI-Nachbucher

[![Download APK](https://img.shields.io/badge/Download_APK-202B78?style=for-the-badge&logo=android&logoColor=white)](https://github.com/buddy-ctrlhub/aldi-nachbucher/releases/latest/download/aldi-nachbucher.apk)

[Deutsch](README.md) · English · [العربية](README.ar.md)

A small Android app for ALDI TALK customers on "Unendlich nachbuchen" (endless re-booking): it reads your remaining volume straight from the customer portal and automatically books the free +1 GB as soon as less than 1 GB is left – in the background, without opening the ALDI TALK app.

## Why it exists

With "Unendlich nachbuchen", ALDI TALK gives you unlimited free 1 GB top-ups – but only when you're below 1 GB and book them yourself. If you need that several times a day, your fingers fall off: open app, find button, type the confirmation code. This app does it for you.

## Features

- **Remaining volume** live from the ALDI TALK customer portal
- **Automatic booking** of the free +1 GB below 1 GB – top-ups, purchases, options and tariff changes are hard-blocked
- **Confirmation code (OTP)**: reads it from the SMS notification when needed and fills it in
- **Login in its own fields**: phone number and password are mirrored invisibly into the portal – the password is never stored
- **Network display**: download, upload, ping and data usage
- **Background service** with autostart after a reboot

## How it's built

| Part | Job |
| --- | --- |
| `MainActivity` | UI: remaining volume, network values, login fields, switch |
| `MonitorService` | foreground service: hidden WebView on the customer portal, checks the remaining volume via the light API (every 30–60 s near 1 GB, otherwise every 2–30 minutes; immediately on mobile data traffic), loads the portal page only to book and unloads it afterwards |

Login and booking run through JavaScript in the WebView: form fields are filled with real input events, buttons are pressed with a full pointer event chain – the way a finger would. The confirmation code comes from the SMS notification.

## Permissions

| Permission | Why |
| --- | --- |
| `INTERNET` | the ALDI portal |
| Notification access | the confirmation code from the SMS notification |
| `FOREGROUND_SERVICE(_DATA_SYNC)` | watching in the background |
| `POST_NOTIFICATIONS` | the service notification |
| `RECEIVE_BOOT_COMPLETED` | autostart after reboot |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | keep running on Samsung |

## Privacy

Everything stays on the device: no account with us, no tracking, no analytics. Phone number and password live in memory during login only and are never stored or logged. The app is not affiliated with ALDI or ALDI TALK – it just drives the official customer portal you sign into yourself.

## Building it yourself

The easiest way is the scripts in the repo: `./build-fdroid.sh` produces `build/app-unsigned.apk`, `./build-aab.sh` a Play bundle. Or by hand: you need JDK 17, the Android build tools (`aapt2`, `d8`, `apksigner`) and an `android.jar`. No Gradle:

1. Compile resources: `aapt2 compile --dir res -o res.zip`
2. Link: `aapt2 link -I android.jar --manifest AndroidManifest.xml --java gen -o base.apk res.zip`
3. Compile Java: `javac --release 8 -classpath android.jar -d classes $(find java gen -name '*.java')`
4. Dex: `d8 --min-api 26 --lib android.jar --output dex $(find classes -name '*.class')`
5. Pack `classes.dex` into `base.apk` and sign with `apksigner`

`app.properties` holds `versionCode`, `versionName` and `minSdk`.

## License

MIT, see [LICENSE](LICENSE).

---

Made with passion by Buddy
