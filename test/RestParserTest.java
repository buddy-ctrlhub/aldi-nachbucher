import com.buddyapps.aldinachbucher.RestParser;

/**
 * Einfache Tests für RestParser - ohne Test-Framework, läuft auf dem JVM:
 *   bash test.sh
 */
public class RestParserTest {

    private static int failed = 0;

    private static void eq(String what, String expected, String actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + actual
                + (ok ? "" : " (erwartet: " + expected + ")"));
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        // Portal-Text
        eq("Noch-Zeile GB", "1.2", RestParser.parseRest("Tarif M Noch 1,2 GB von 50 GB"));
        eq("Noch-Zeile MB", "0.488", RestParser.parseRest("Noch 500 MB von 50 GB"));
        eq("nur andere Zähler", null, RestParser.parseRest("25,2 GB von 25,2 GB"));
        eq("leer", null, RestParser.parseRest(""));

        // API-JSON
        eq("remaining in GB", "5.00", RestParser.parseJsonRest("{\"data\":{\"remainingVolume\":5}}"));
        eq("remainingMb", "1.21", RestParser.parseJsonRest("{\"data\":{\"remainingVolumeMb\":1234}}"));
        eq("rest im Array", "2.00", RestParser.parseJsonRest("{\"items\":[{\"left\":2}]}"));
        eq("kein Volumen", null, RestParser.parseJsonRest("{\"data\":{\"price\":5}}"));
        eq("kaputtes JSON", null, RestParser.parseJsonRest("nicht json"));

        System.out.println(failed == 0 ? "ALLE TESTS OK" : failed + " TEST(S) FEHLGESCHLAGEN");
        if (failed > 0) System.exit(1);
    }
}
