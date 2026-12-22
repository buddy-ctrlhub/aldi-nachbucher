package com.buddyapps.aldinachbucher;

/**
 * Tests für die OTP-Erkennung aus SMS-Benachrichtigungen - ohne Gerät:
 *   bash test.sh
 */
public class SmsNotifyTest {

    private static int failed = 0;

    private static void eq(String what, String expected, String actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + actual
                + (ok ? "" : " (erwartet: " + expected + ")"));
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        eq("Code neben Schluesselwort", "123456",
                SmsNotifyListener.findCode("ALDI TALK: Ihr Bestätigungscode lautet 123456"));
        eq("OTP-Formulierung", "4711",
                SmsNotifyListener.findCode("Ihr OTP: 4711 - 10 Minuten gueltig"));
        eq("Verifizierung", "987654",
                SmsNotifyListener.findCode("Verifizierung: 987654"));
        eq("Jahreszahl gewinnt nicht", "1234",
                SmsNotifyListener.findCode("Ihr Code: 1234 (2026)"));
        eq("kein Code", null,
                SmsNotifyListener.findCode("Willkommen bei ALDI TALK"));

        System.out.println(failed == 0 ? "ALLE TESTS OK" : failed + " TEST(S) FEHLGESCHLAGEN");
        if (failed > 0) System.exit(1);
    }
}
