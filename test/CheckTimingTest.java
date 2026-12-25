import com.buddyapps.aldinachbucher.CheckTiming;

/**
 * Tests für die Zeitplan-Logik: nah an 1 GB häufiger prüfen, bei Datenverkehr
 * sofort, und der Schnellschalter darf die Schwelle nicht ausbremsen.
 */
public class CheckTimingTest {

    private static int failed = 0;

    private static void eq(String what, Object expected, Object actual) {
        boolean ok = expected.equals(actual);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + actual
                + (ok ? "" : " (erwartet: " + expected + ")"));
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        eq("nah dran, an", 30_000L, CheckTiming.apiDelayMs(1.01, true, false));
        eq("nah dran, aus", 60_000L, CheckTiming.apiDelayMs(0.9, false, false));
        eq("nah dran trotz Schnellschalter", 30_000L, CheckTiming.apiDelayMs(1.15, true, true));
        eq("mittel, an", 120_000L, CheckTiming.apiDelayMs(1.6, true, false));
        eq("mittel, aus", 300_000L, CheckTiming.apiDelayMs(1.6, false, false));
        eq("weit weg, an", 900_000L, CheckTiming.apiDelayMs(5.0, true, false));
        eq("weit weg, aus", 1_800_000L, CheckTiming.apiDelayMs(5.0, false, false));
        eq("Schnellschalter weit weg", 300_000L, CheckTiming.apiDelayMs(5.0, true, true));

        eq("kaum Daten", false, CheckTiming.trafficFlowed(1000, 1000 + 100 * 1024));
        eq("genug Daten", true, CheckTiming.trafficFlowed(1000, 1000 + CheckTiming.TRAFFIC_BYTES));
        eq("kein Vorwert", false, CheckTiming.trafficFlowed(-1, 5000));
        eq("Zähler zurückgesetzt", false, CheckTiming.trafficFlowed(5000, 1000));

        System.out.println(failed == 0 ? "ALLE TESTS OK" : failed + " TEST(S) FEHLGESCHLAGEN");
        if (failed > 0) System.exit(1);
    }
}
