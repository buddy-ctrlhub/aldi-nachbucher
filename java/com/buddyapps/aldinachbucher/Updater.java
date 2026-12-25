package com.buddyapps.aldinachbucher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ein-Klick-Update: prüft das neueste GitHub-Release, lädt das APK in den Cache
 * und öffnet direkt den Android-Installer. Nur GitHub-URLs dieses Repos werden
 * akzeptiert, die Datei wird vor dem Installieren als passende neuere Version geprüft.
 */
final class Updater {
    private static final String REPO = "buddy-ctrlhub/aldi-nachbucher";
    private static final String ASSET = "aldi-nachbucher.apk";
    private static final String PREF = "updater";
    private static final long CHECK_EVERY_MS = 6L * 3600 * 1000;
    private static boolean dialogShowing;
    private static boolean downloading;
    private static boolean checking;

    private Updater() {}

    /** Beim Start: höchstens alle 6 Stunden ein kleiner GitHub-Abruf. */
    static void check(Activity a) {
        SharedPreferences sp = a.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - sp.getLong("checkedAt", 0) < CHECK_EVERY_MS) return;
        run(a, sp, false);
    }

    /** Aus den Einstellungen: sofort nachsehen und auch "aktuell" oder Fehler melden. */
    static void checkNow(Activity a) {
        run(a, a.getSharedPreferences(PREF, Context.MODE_PRIVATE), true);
    }

    private static void run(Activity a, SharedPreferences sp, boolean manual) {
        if (checking) return;
        checking = true;
        long now = System.currentTimeMillis();
        sp.edit().putLong("checkedAt", now).apply();
        Context app = a.getApplicationContext();
        new Thread(() -> {
            String tag = null;
            String url = null;
            boolean ok = false;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(6000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "aldi-nachbucher-updater");
                if (c.getResponseCode() == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (java.io.BufferedReader r = new java.io.BufferedReader(
                            new java.io.InputStreamReader(c.getInputStream(), "UTF-8"))) {
                        String line;
                        while ((line = r.readLine()) != null) sb.append(line).append('\n');
                    }
                    String[] rel = parseRelease(sb.toString());
                    if (rel != null) {
                        tag = rel[0];
                        url = rel[1];
                        if (url.startsWith("https://github.com/" + REPO + "/releases/download/")) {
                            ok = true;
                        }
                    }
                }
            } catch (Exception ignored) {
                // Offline oder GitHub nicht erreichbar: später erneut versuchen.
            }
            // Bei Fehlern nach 30 Minuten noch einmal statt bei jedem App-Start.
            if (!ok) sp.edit().putLong("checkedAt", now - CHECK_EVERY_MS + 30L * 60 * 1000).apply();
            checking = false;
            final String rTag = tag;
            final String rUrl = url;
            final boolean success = ok;
            final String local = localVersion(app);
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (!success) {
                    if (manual) Toast.makeText(a, "Update-Prüfung gerade nicht möglich.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!isNewer(rTag, local)) {
                    if (manual) Toast.makeText(a, "Du bist auf dem neuesten Stand (" + local + ").",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                if (sp.getString("skip", "").equals(rTag)) {
                    if (manual) Toast.makeText(a, "Version " + rTag + " wurde ausgeblendet – "
                            + "in den Einstellungen erneut prüfbar.", Toast.LENGTH_SHORT).show();
                    return;
                }
                showDialog(a, sp, rTag, rUrl, local);
            });
        }, "updater-check").start();
    }

    private static void showDialog(Activity a, SharedPreferences sp, String tag,
                                   String url, String local) {
        if (dialogShowing) return;
        dialogShowing = true;
        new AlertDialog.Builder(a)
                .setTitle("Update verfügbar")
                .setMessage("Version " + tag + " ist da – du hast " + local + ".")
                .setPositiveButton("Jetzt aktualisieren", (d, w) -> {
                    dialogShowing = false;
                    startUpdate(a, tag, url);
                })
                .setNegativeButton("Später", (d, w) -> dialogShowing = false)
                .setNeutralButton("Nicht mehr zeigen", (d, w) -> {
                    dialogShowing = false;
                    sp.edit().putString("skip", tag).apply();
                })
                .setOnCancelListener(d -> dialogShowing = false)
                .show();
    }

    /** Nach Rückkehr aus den Android-Einstellungen: angefangenes Update fortsetzen. */
    static void resume(Activity a) {
        SharedPreferences sp = a.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String url = sp.getString("pendingUrl", null);
        String tag = sp.getString("pendingTag", null);
        if (url == null || tag == null || downloading) return;
        if (!canInstall(a)) return;
        sp.edit().remove("pendingUrl").remove("pendingTag").apply();
        downloadAndInstall(a, tag, url);
    }

    private static boolean canInstall(Context c) {
        if (Build.VERSION.SDK_INT < 26) return true;
        return c.getPackageManager().canRequestPackageInstalls();
    }

    private static void startUpdate(Activity a, String tag, String url) {
        if (!canInstall(a)) {
            a.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString("pendingUrl", url).putString("pendingTag", tag).apply();
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + a.getPackageName())));
                Toast.makeText(a, "Bitte „Aus dieser Quelle zulassen“ erlauben – danach geht es automatisch weiter.",
                        Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(a, "Einstellungen ließen sich nicht öffnen", Toast.LENGTH_LONG).show();
            }
            return;
        }
        downloadAndInstall(a, tag, url);
    }

    private static void downloadAndInstall(Activity a, String tag, String url) {
        if (downloading) return;
        downloading = true;
        ProgressDialog pd = new ProgressDialog(a);
        pd.setMessage("Update wird geladen …");
        pd.setCancelable(false);
        pd.show();
        Context app = a.getApplicationContext();
        new Thread(() -> {
            File dir = new File(app.getCacheDir(), "update");
            File apk = new File(dir, ASSET);
            String error = null;
            try {
                if (!dir.exists() && !dir.mkdirs()) throw new java.io.IOException("Cache");
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                c.setRequestProperty("User-Agent", "aldi-nachbucher-updater");
                if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
                File tmp = new File(dir, ASSET + ".part");
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[16384];
                    int n;
                    long total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 30L * 1024 * 1024) throw new java.io.IOException("zu groß");
                        out.write(buf, 0, n);
                    }
                }
                if (tmp.length() < 1024) throw new java.io.IOException("Datei leer");
                PackageInfo info = app.getPackageManager()
                        .getPackageArchiveInfo(tmp.getAbsolutePath(), 0);
                if (info == null || !app.getPackageName().equals(info.packageName)) {
                    throw new java.io.IOException("kein passendes APK");
                }
                long vc = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
                long cur = currentCode(app);
                if (vc <= cur) throw new java.io.IOException("nicht neuer");
                if (apk.exists() && !apk.delete()) throw new java.io.IOException("altes APK");
                if (!tmp.renameTo(apk)) throw new java.io.IOException("Speichern");
            } catch (Exception e) {
                error = e.getMessage();
            }
            final String err = error;
            new Handler(Looper.getMainLooper()).post(() -> {
                downloading = false;
                try {
                    pd.dismiss();
                } catch (Exception ignored) {
                }
                if (a.isFinishing() || a.isDestroyed()) return;
                if (err != null) {
                    Toast.makeText(a, "Update konnte nicht geladen werden (" + err + ").",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                install(a, apk);
            });
        }, "updater-download").start();
    }

    private static long currentCode(Context c) throws Exception {
        PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
        return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
    }

    private static void install(Activity a, File apk) {
        try {
            Uri uri = new Uri.Builder().scheme("content")
                    .authority(a.getPackageName() + ".updates")
                    .appendPath(apk.getName()).build();
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.setClipData(ClipData.newRawUri("update", uri));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(a, "Installer ließ sich nicht öffnen", Toast.LENGTH_LONG).show();
        }
    }

    private static String localVersion(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName == null ? "0" : pi.versionName;
        } catch (Exception e) {
            return "0";
        }
    }

    /** Liest Tag und richtige APK-Adresse aus der GitHub-Release-Antwort. */
    static String[] parseRelease(String json) {
        if (json == null) return null;
        Matcher tm = Pattern.compile("\"tag_name\"\\s*:\\s*\"v?([^\"]+)\"").matcher(json);
        Matcher am = Pattern.compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        String url = null;
        while (am.find()) {
            if (am.group(1).endsWith("/" + ASSET)) {
                url = am.group(1);
                break;
            }
        }
        if (!tm.find() || url == null) return null;
        return new String[]{tm.group(1), url};
    }

    /** Vergleicht Versionsnummern wie 1.8.22 und 1.8.21 Segment für Segment. */
    static boolean isNewer(String remote, String local) {
        if (remote == null || local == null) return false;
        String[] r = remote.split("\\.");
        String[] l = local.split("\\.");
        for (int i = 0; i < Math.max(r.length, l.length); i++) {
            int rv = i < r.length ? parseInt(r[i]) : 0;
            int lv = i < l.length ? parseInt(l[i]) : 0;
            if (rv != lv) return rv > lv;
        }
        return false;
    }

    private static int parseInt(String s) {
        StringBuilder n = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') n.append(c);
            else break;
        }
        if (n.length() == 0) return 0;
        try {
            return Integer.parseInt(n.toString());
        } catch (Exception e) {
            return 0;
        }
    }
}
