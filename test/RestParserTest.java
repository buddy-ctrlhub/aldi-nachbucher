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
        // Zwei Karten im DOM: Inland (MB) und Roaming EU (GB) - Inland zählt.
        eq("Inland MB vor Roaming GB", "0.842", RestParser.parseRest(
                "Tarif M Noch 862 MB von 50 GB Inland Noch 25,2 GB von 25,2 GB Roaming EU"));
        eq("Roaming GB vor Inland MB", "0.842", RestParser.parseRest(
                "Tarif M Noch 25,2 GB von 25,2 GB Roaming EU Noch 862 MB von 50 GB Inland"));
        eq("Inland GB vor Roaming GB", "0.4", RestParser.parseRest(
                "Noch 0,4 GB von 50 GB Inland Noch 25,2 GB von 25,2 GB Roaming EU"));
        eq("nur Roaming-Karte", null, RestParser.parseRest(
                "Tarif M Noch 25,2 GB von 25,2 GB Roaming EU"));

        // Anzeige-/Speicherformat
        eq("normalisieren JS-Zahl", "0.842", RestParser.normalizeRest("0.841796875"));
        eq("normalisieren lässt 25.2", "25.2", RestParser.normalizeRest("25.2"));
        eq("normalisieren klein", "0.00049", RestParser.normalizeRest("0.00048828125"));
        eq("normalisieren kaputt", null, RestParser.normalizeRest("abc"));

        // API-JSON
        eq("remaining in GB", "5.00", RestParser.parseJsonRest("{\"data\":{\"remainingVolume\":5}}"));
        eq("remainingMb", "1.21", RestParser.parseJsonRest("{\"data\":{\"remainingVolumeMb\":1234}}"));
        eq("rest im Array", "2.00", RestParser.parseJsonRest("{\"items\":[{\"left\":2}]}"));
        eq("kein Volumen", null, RestParser.parseJsonRest("{\"data\":{\"price\":5}}"));
        eq("kaputtes JSON", null, RestParser.parseJsonRest("nicht json"));
        // Offers-Antwort: allocated/used in Kibibyte, EU-Grant zählt nicht
        eq("offers: Inland 0,608 GB", "0.608", RestParser.parseJsonRest(
                "{\"subscribedOffers\":[{\"status\":\"active\",\"isOnDemandRefillApplicable\":true,"
                        + "\"pack\":[{\"type\":\"data\",\"balanceAttributeReference\":\"dataGrantAmountFUP\","
                        + "\"allocated\":\"16384.5\",\"used\":\"100.0\",\"unit\":\"kilobytes\"},"
                        + "{\"type\":\"data\",\"balanceAttributeReference\":\"dataGrant\","
                        + "\"allocated\":\"5242880\",\"used\":\"4605209.6\",\"unit\":\"kilobytes\"}]}]}"));
        eq("offers: Exponent, ohne unit", "1", RestParser.parseJsonRest(
                "{\"subscribedOffers\":[{\"status\":\"active\",\"isOnDemandRefillApplicable\":true,"
                        + "\"pack\":[{\"type\":\"data\",\"balanceAttributeReference\":\"dataGrant\","
                        + "\"allocated\":\"2.097152E6\",\"used\":\"1.048576E6\"}]}]}"));
        eq("offers: kein Daten-Pack", null, RestParser.parseJsonRest(
                "{\"subscribedOffers\":[{\"pack\":[{\"type\":\"voice\",\"allocated\":\"100\",\"used\":\"0\"}]}]}"));
        eq("offers: inaktives zuerst, aktives gewinnt", "1.5", RestParser.parseJsonRest(
                "{\"subscribedOffers\":[{\"status\":\"inactive\",\"isOnDemandRefillApplicable\":false,"
                        + "\"pack\":[{\"type\":\"data\",\"allocated\":\"1048576\",\"used\":\"0\",\"unit\":\"kilobytes\"}]},"
                        + "{\"status\":\"active\",\"isOnDemandRefillApplicable\":true,"
                        + "\"pack\":[{\"type\":\"data\",\"allocated\":\"2048\",\"used\":\"512\",\"unit\":\"megabytes\"}]}]}"));

        // Angebot-/Vertrag-Info: Guthaben, Angebotsname, Start, Ablaufdatum
        String infoJson = "{\"totalBalance\":\"29.95\",\"subscribedOffers\":["
            + "{\"offerId\":\"o1\",\"offerName\":\"ALDI TALK Prepaid\",\"status\":\"active\","
            + "\"isOnDemandRefillApplicable\":true,"
            + "\"startDate\":\"2026-10-27T00:00:00Z\","
            + "\"pack\":[{\"type\":\"data\",\"allocated\":\"5242880\",\"used\":\"0\",\"unit\":\"kilobytes\"},"
            + "{\"type\":\"data\",\"allocated\":\"1048576\",\"used\":\"0\",\"unit\":\"kilobytes\","
            + "\"nextExpirationDate\":\"2027-01-24T00:00:00Z\"}]},"
            + "{\"offerId\":\"o2\",\"offerName\":\"EU Grant\",\"status\":\"inactive\",\"isOnDemandRefillApplicable\":false,"
            + "\"pack\":[{\"type\":\"data\",\"balanceAttributeReference\":\"dataGrantAmountFUP\","
            + "\"nextExpirationDate\":\"2026-12-24T00:00:00Z\"}]},"
            + "{\"offerId\":\"o3\",\"offerName\":\"Kostenpflichtiges Abo\",\"status\":\"active\","
            + "\"pack\":[{\"type\":\"data\",\"nextExpirationDate\":\"2026-02-01T00:00:00Z\"}]}]}";
        RestParser.OfferInfo oi = RestParser.parseOffersInfo(infoJson);
        eq("offers info: name", "ALDI TALK Prepaid", oi.name());
        eq("offers info: Guthaben", "29.95", String.valueOf(oi.balance()));
        eq("offers info: Start", "27.10.2026", RestParser.formatApiDate(oi.start()));
        eq("offers info: Ablauf", "24.01.2027", RestParser.formatApiDate(oi.end()));
        RestParser.OfferInfo noBal = RestParser.parseOffersInfo("{\"subscribedOffers\":[]}");
        eq("offers info: kein Guthaben", "true", String.valueOf(noBal != null && noBal.balance() == null));
        RestParser.OfferInfo bad = RestParser.parseOffersInfo("{\"totalBalance\":");
        eq("offers info: kaputtes JSON", "true", String.valueOf(bad == null));
        eq("offers info: Datum ISO", "24.01.2027",
                RestParser.formatApiDate(RestParser.parseApiDate("2027-01-24T00:00:00Z")));
        eq("offers info: Datum mit Uhrzeit", "24.01.2027",
                RestParser.formatApiDate(RestParser.parseApiDate("24.01.2027 00:00:00")));
        eq("offers info: Datum ohne Zeit", "01.01.2027",
                RestParser.formatApiDate(RestParser.parseApiDate("2027-01-01")));
        eq("offers info: Datum unbekannt", "true",
                String.valueOf(RestParser.parseApiDate("morgen") == null));

        // Deutsche Zahlen: Punkt gruppiert, Komma ist dezimal
        eq("Tausender + Komma", "1234.5", RestParser.parseRest("Noch 1.234,5 GB von 50 GB"));
        eq("nur Tausenderpunkt", "1234", RestParser.parseRest("Noch 1.234 GB"));
        eq("kleine MB runden nicht auf 0", "0.00049", RestParser.parseRest("Noch 0,5 MB"));

        // Schlüssel-Heuristik matcht Wörter, keine Substrings
        eq("remainingDays ist kein Volumen", null, RestParser.parseJsonRest("{\"data\":{\"remainingDays\":5}}"));
        eq("interestRate ist kein Rest", null, RestParser.parseJsonRest("{\"data\":{\"interestRate\":3.5}}"));
        eq("restaurant ist kein Rest", null, RestParser.parseJsonRest("{\"restaurant\":5}"));

        // Kaputtes/abgeschnittenes JSON wird abgelehnt statt halb geparst
        eq("abgeschnittenes JSON", null, RestParser.parseJsonRest("{\"data\":{\"remainingVol"));
        eq("fehlender Doppelpunkt", null, RestParser.parseJsonRest("{\"remaining\" 5}"));
        eq("fehlendes Komma", null, RestParser.parseJsonRest("{\"remaining\":5 \"x\":1}"));
        eq("unvollständiges Unicode-Escape", null, RestParser.parseJsonRest("{\"remaining\":\"" + "\\" + "u12\"}"));
        eq("negativer Rest", null, RestParser.parseJsonRest("{\"remaining\":-5}"));

        // Tief verschachtelt: kein StackOverflow, sondern null
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 40; i++) deep.append("{\"a\":");
        deep.append("{\"remaining\":5}");
        for (int i = 0; i < 40; i++) deep.append('}');
        eq("zu tiefes JSON", null, RestParser.parseJsonRest(deep.toString()));

        // Surrogatpaar aus zwei Unicode-Escapes bleibt ein gültiger Key
        String bs = "\\";
        eq("Surrogatpaar im Key", "5.00", RestParser.parseJsonRest("{\"" + bs + "uD83D" + bs + "uDE00rest\":5}"));

        System.out.println(failed == 0 ? "ALLE TESTS OK" : failed + " TEST(S) FEHLGESCHLAGEN");
        if (failed > 0) System.exit(1);
    }
}
