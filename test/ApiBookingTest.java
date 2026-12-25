package com.buddyapps.aldinachbucher;

/** Schutzgates für das Wiederholen eines beobachteten Buchungsaufrufs. */
public class ApiBookingTest {

    private static int failed = 0;

    private static void eq(String what, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + actual
                + (ok ? "" : " (erwartet: " + expected + ")"));
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        eq("Portal-HTTPS erlaubt", true,
                ApiBooking.isAldiHttps("https://www.alditalk-kundenportal.de/scs/bff/caseApi"));
        eq("alditalk.de erlaubt", true, ApiBooking.isAldiHttps("https://alditalk.de/x"));
        eq("fremder Host verboten", false, ApiBooking.isAldiHttps("https://evil.example/alditalk"));
        eq("lookalike-Host verboten", false,
                ApiBooking.isAldiHttps("https://alditalk-kundenportal.de.evil.example/x"));
        eq("http verboten", false, ApiBooking.isAldiHttps("http://www.alditalk-kundenportal.de/x"));
        eq("Rest-URL mit /scs/", true,
                ApiBooking.isRestUrl("https://www.alditalk-kundenportal.de/scs/bff/caseApi"));
        eq("Rest-URL ohne /scs/", false,
                ApiBooking.isRestUrl("https://www.alditalk-kundenportal.de/portal/x"));
        eq("POST wiederholbar", true, ApiBooking.replayableMethod("POST"));
        eq("GET nicht wiederholbar", false, ApiBooking.replayableMethod("GET"));
        eq("FORM nicht wiederholbar", false, ApiBooking.replayableMethod("FORM"));
        eq("gratis POST erlaubt", null,
                ApiBooking.replayBlockReason("POST",
                        "https://www.alditalk-kundenportal.de/scs/bff/bookFree",
                        "{\"amount\":1024}"));
        eq("Aufladen gesperrt (URL)", "Kosten-Muster",
                ApiBooking.replayBlockReason("POST",
                        "https://www.alditalk-kundenportal.de/scs/bff/topup", "{\"amount\":1024}"));
        eq("Guthaben gesperrt (Body)", "Kosten-Muster",
                ApiBooking.replayBlockReason("POST",
                        "https://www.alditalk-kundenportal.de/scs/bff/book",
                        "{\"produkt\":\"Guthaben aufladen\"}"));
        eq("fremder Host gesperrt", "kein ALDI-HTTPS-Ziel",
                ApiBooking.replayBlockReason("POST", "https://evil.example/book", "{}"));
        eq("leerer Body gesperrt", "leerer Body",
                ApiBooking.replayBlockReason("POST",
                        "https://www.alditalk-kundenportal.de/scs/bff/book", "  "));
        eq("HTTP 200 ok", true, ApiBooking.responseAcceptable(200));
        eq("HTTP 201 ok", true, ApiBooking.responseAcceptable(201));
        eq("HTTP 302 ok", true, ApiBooking.responseAcceptable(302));
        eq("HTTP 400 nicht ok", false, ApiBooking.responseAcceptable(400));
        eq("HTTP 500 nicht ok", false, ApiBooking.responseAcceptable(500));
        eq("unbekannte Antwort 0 ok", true, ApiBooking.responseAcceptable(0));
        eq("+1 GB erkannt", true, ApiBooking.restIncreased(0.788, 1.8));
        eq("+0,9 GB erkannt", true, ApiBooking.restIncreased(1.0, 1.9));
        eq("keine Erhöhung", false, ApiBooking.restIncreased(0.788, 0.79));
        eq("Rest gesunken", false, ApiBooking.restIncreased(1.8, 0.8));
        eq("Host-Header wird ersetzt", true, ApiBooking.skipHeader("Host"));
        eq("Content-Length wird neu gesetzt", true, ApiBooking.skipHeader("content-length"));
        eq("Cookie kommt aus der Sitzung", true, ApiBooking.skipHeader("Cookie"));
        eq("Content-Type bleibt", false, ApiBooking.skipHeader("Content-Type"));
        eq("Accept bleibt", false, ApiBooking.skipHeader("accept"));

        if (failed > 0) {
            System.out.println("FEHLGESCHLAGEN: " + failed);
            System.exit(1);
        }
        System.out.println("ALLE TESTS OK");
    }
}
