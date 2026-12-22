package com.buddyapps.aldinachbucher;

/**
 * Maskiert Werte für die Einbettung in JavaScript-Strings (Portal-Automation).
 * Eigene Klasse, damit sie ohne Android auf der JVM testbar ist.
 */
final class JsString {

    private JsString() {
    }

    static String quote(String s) {
        return s.replace("\\", "\\\\").replace("'", "\\'")
                .replace("\n", "\\n").replace("\r", "\\r")
                .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
    }
}
