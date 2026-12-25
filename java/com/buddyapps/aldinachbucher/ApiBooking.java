package com.buddyapps.aldinachbucher;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Reine Prüfregeln für das Wiederholen eines beobachteten Gratis-Buchungsaufrufs.
 * Kein Android, damit die Schutzgates testbar sind.
 */
final class ApiBooking {

    private ApiBooking() {
    }

    /** Aufrufe mit Kosten-Merkmalen werden nie erfasst oder wiederholt. */
    static final Pattern COST_HINT = Pattern.compile(
            "preis|price|€|euro|kauf|purchase|aufladen|topup|top-up|guthaben"
                    + "|bezahl|zahlung|payment|checkout|rechnung|invoice",
            Pattern.CASE_INSENSITIVE);

    /** Nur das ALDI-Portal über HTTPS - nie ein fremder Host. */
    static boolean isAldiHttps(String u) {
        try {
            if (u == null || !u.startsWith("https://")) return false;
            String h = URI.create(u).getHost();
            if (h == null) return false;
            h = h.toLowerCase(Locale.ROOT);
            return h.equals("alditalk-kundenportal.de")
                    || h.endsWith(".alditalk-kundenportal.de")
                    || h.equals("alditalk.de")
                    || h.endsWith(".alditalk.de");
        } catch (Exception e) {
            return false;
        }
    }

    /** Volumen-Endpunkt der Portals-API. */
    static boolean isRestUrl(String u) {
        return isAldiHttps(u) && u.contains("/scs/");
    }

    static boolean replayableMethod(String m) {
        return "POST".equals(m) || "PUT".equals(m) || "PATCH".equals(m);
    }

    /**
     * null = Aufruf darf wiederholt werden, sonst kurzer Sperrgrund.
     * Es wird nur wiederholt, was zuvor wirklich als Gratis-Buchung beobachtet wurde.
     */
    static String replayBlockReason(String m, String u, String body) {
        if (!replayableMethod(m)) return "Methode " + m;
        if (!isAldiHttps(u)) return "kein ALDI-HTTPS-Ziel";
        if (body == null || body.trim().isEmpty()) return "leerer Body";
        if (COST_HINT.matcher(u + " " + body).find()) return "Kosten-Muster";
        return null;
    }

    /** 0 = Antwort nicht mitgeschnitten; 2xx/3xx ok; 4xx/5xx nie wiederholen. */
    static boolean responseAcceptable(int status) {
        return status == 0 || (status >= 200 && status < 400);
    }

    /** Nach +1 GB muss der Rest um rund 1 GB steigen (0,5 als Toleranz). */
    static boolean restIncreased(double before, double after) {
        return after >= before + 0.5;
    }

    /** Header, die beim Wiederholen nicht aus dem Mitschnitt gesetzt werden. */
    static boolean skipHeader(String name) {
        if (name == null) return true;
        String n = name.toLowerCase(Locale.ROOT);
        return n.equals("host") || n.equals("content-length") || n.equals("connection")
                || n.equals("accept-encoding") || n.equals("transfer-encoding")
                || n.equals("cookie");
    }
}
