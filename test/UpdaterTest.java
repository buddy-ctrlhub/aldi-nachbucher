package com.buddyapps.aldinachbucher;

/** Versionsvergleich und Release-Antwort für das Ein-Klick-Update. */
public class UpdaterTest {
    private static int failed = 0;

    private static void eq(String what, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + actual
                + (ok ? "" : " (erwartet: " + expected + ")"));
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        eq("1.8.22 > 1.8.21", true, Updater.isNewer("1.8.22", "1.8.21"));
        eq("1.8.21 = 1.8.21", false, Updater.isNewer("1.8.21", "1.8.21"));
        eq("1.9 > 1.8.21", true, Updater.isNewer("1.9", "1.8.21"));
        eq("2.0 > 1.9.9", true, Updater.isNewer("2.0", "1.9.9"));
        eq("1.8.21 < 1.8.22", false, Updater.isNewer("1.8.21", "1.8.22"));
        eq("1.8.10 > 1.8.9", true, Updater.isNewer("1.8.10", "1.8.9"));
        eq("leer nie neuer", false, Updater.isNewer("", "1.8.21"));
        String json = "{\"tag_name\":\"v1.8.22\",\"assets\":[{\"name\":\"notes.txt\",\"browser_download_url\":\"https://github.com/buddy-ctrlhub/aldi-nachbucher/releases/download/v1.8.22/notes.txt\"},{\"name\":\"aldi-nachbucher.apk\",\"browser_download_url\":\"https://github.com/buddy-ctrlhub/aldi-nachbucher/releases/download/v1.8.22/aldi-nachbucher.apk\"}]}";
        String[] rel = Updater.parseRelease(json);
        eq("Release-Tag gelesen", "1.8.22", rel == null ? null : rel[0]);
        eq("APK-Link gewählt", true, rel != null && rel[1].endsWith("/aldi-nachbucher.apk"));
        eq("ohne APK unbrauchbar", null, Updater.parseRelease("{\"tag_name\":\"v9\"}"));
        if (failed > 0) throw new AssertionError(failed + " Tests fehlgeschlagen");
        System.out.println("ALLE TESTS OK");
    }
}
