package com.buddyapps.aldinachbucher;

/**
 * Reine Zeitplan-Logik für den Hintergrunddienst (ohne Android, testbar):
 * nahe der 1-GB-Schwelle häufiger nachsehen und bei fließendem
 * Mobilfunk-Datenverkehr sofort prüfen, statt bis zu 15 Minuten zu warten.
 */
public final class CheckTiming {

    private CheckTiming() {
    }

    /** Takt des leichten Datenverkehr-Wächters. */
    public static final long WATCH_MS = 10_000L;

    /** So viele mobile Bytes lösen eine zusätzliche Prüfung aus. */
    public static final long TRAFFIC_BYTES = 512 * 1024;

    /** Abstand bis zur nächsten leichten API-Prüfung. */
    public static long apiDelayMs(double rest, boolean interactive, boolean fastCheck) {
        if (rest < 1.2) return interactive ? 30_000L : 60_000L;
        if (fastCheck) return 5 * 60 * 1000L;
        if (rest < 2.0) return interactive ? 2 * 60 * 1000L : 5 * 60 * 1000L;
        return interactive ? 15 * 60 * 1000L : 30 * 60 * 1000L;
    }

    /** Wurde seit dem letzten Stand genug über Mobilfunk geladen? */
    public static boolean trafficFlowed(long previous, long current) {
        return previous >= 0 && current >= previous
                && current - previous >= TRAFFIC_BYTES;
    }
}
