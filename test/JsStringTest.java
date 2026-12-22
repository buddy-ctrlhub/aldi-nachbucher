package com.buddyapps.aldinachbucher;

/**
 * Tests für das Maskieren von Werten in JavaScript-Strings - ohne Gerät:
 *   bash test.sh
 */
public class JsStringTest {

    private static int failed = 0;

    private static void eq(String what, String expected, String actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + actual
                + (ok ? "" : " (erwartet: " + expected + ")"));
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        eq("plain", "abc", JsString.quote("abc"));
        eq("einfaches Quote", "a\\'b", JsString.quote("a'b"));
        eq("backslash", "a\\\\b", JsString.quote("a\\b"));
        eq("zeilenumbruch", "a\\nb", JsString.quote("a\nb"));
        // U+2028/2029 über char-Codes, damit im Quelltext kein Unicode-Escape steht.
        String ls = String.valueOf((char) 0x2028);
        String ps = String.valueOf((char) 0x2029);
        eq("line separator", "\\" + "u2028", JsString.quote(ls));
        eq("paragraph separator", "\\" + "u2029", JsString.quote(ps));

        System.out.println(failed == 0 ? "ALLE TESTS OK" : failed + " TEST(S) FEHLGESCHLAGEN");
        if (failed > 0) System.exit(1);
    }
}
