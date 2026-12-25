package com.buddyapps.aldinachbucher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reine Parser-Logik (ohne Android), damit sie testbar ist:
 * Restvolumen aus Portal-Text und aus API-JSON lesen.
 * JSON wird selbst gelesen (Map/List/Number/String) - so hängt die Logik
 * weder an Android noch an einer org.json-Implementierung.
 *
 * Fehler werden abgelehnt statt halb geparst: kaputtes/abgeschnittenes JSON
 * liefert null, nie eine halb gefüllte Map.
 */
public final class RestParser {

    // Einmal kompiliert statt bei jedem Aufruf.
    private static final Pattern REST =
            Pattern.compile("Noch\\s*([\\d.,]+)\\s*(GB|MB)", Pattern.CASE_INSENSITIVE);
    private static final Pattern INLAND =
            Pattern.compile("\\bInland\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROAMING =
            Pattern.compile("\\b(?:Roaming|EU|Ausland)\\b", Pattern.CASE_INSENSITIVE);

    // Angebot-/Vertrag-Info aus der offers-API-Antwort: totalBalance
    // (EUR-Kredit), Angebotsname, Startdatum (startDate/startDateTime)
    // und Ablaufdatum des Pakets (pack[].nextExpirationDate).
    // Wird für Anzeige im Hauptbildschirm und für die Ablauf-Erinnerung genutzt.
    public static OfferInfo parseOffersInfo(String json) {
        if (json == null) return null;
        try {
            Object root = new Json(json).root();
            if (!(root instanceof Map)) return null;
            Map<?, ?> m = (Map<?, ?>) root;
            Double balance = null;
            Object tb = m.get("totalBalance");
            if (tb instanceof Number || tb instanceof String) {
                balance = parseGerman(String.valueOf(tb).trim());
            }
            String name = null;
            Long start = null;
            Long end = null;
            Object so = m.get("subscribedOffers");
            if (so instanceof List) {
                for (Object o : (List<?>) so) {
                    if (!(o instanceof Map)) continue;
                    Map<?, ?> offer = (Map<?, ?>) o;
                    if (name == null) {
                        Object nm = offer.get("offerName");
                        if (nm instanceof String && !((String) nm).isEmpty()) name = (String) nm;
                    }
                    if (start == null || end == null) {
                        // Der aktuelle Vertrag: erstes Angebot mit einem
                        // nationalen (nicht EU-Grant) Daten-Pack.
                        for (Map<?, ?> pack : domesticDataPacks(offer)) {
                            Long d = parseApiDate(pack.get("nextExpirationDate"));
                            if (d != null) {
                                end = d;
                                break;
                            }
                        }
                        if (start == null) {
                            start = parseApiDate(offer.get("startDate"));
                        }
                        if (start == null) {
                            start = parseApiDate(offer.get("startDateTime"));
                        }
                    }
                    if (start != null && end != null) break;
                }
            }
            return new OfferInfo(name, start, end, balance);
        } catch (Exception e) {
            return null;
        }
    }

    // Daten-Packs des Angebots, die nicht der EU-Grant (dataGrantAmountFUP)
    // sind - die zählen zum Inland-Vertrag.
    private static List<Map<?, ?>> domesticDataPacks(Map<?, ?> offer) {
        List<Map<?, ?>> out = new ArrayList<>();
        Object packs = offer.get("pack");
        if (!(packs instanceof List)) return out;
        for (Object p : (List<?>) packs) {
            if (!(p instanceof Map)) continue;
            Map<?, ?> m = (Map<?, ?>) p;
            if (!"data".equals(m.get("type"))) continue;
            if ("dataGrantAmountFUP".equals(m.get("balanceAttributeReference"))) continue;
            out.add(m);
        }
        return out;
    }

    /** Liefert ein Datum aus den API-Weiten. ISO oder DD.MM.YYYY, optional mit Uhrzeit. */
    public static Long parseApiDate(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        try {
            if (s.matches("\\d{4}-\\d{2}-\\d{2}")) {
                return java.time.LocalDate.parse(s)
                        .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli();
            }
            if (s.matches("\\d{4}-\\d{2}-\\d{2}[T ].*")) {
                String t = s.replace(' ', 'T');
                if (!t.endsWith("Z") && !t.matches(".*(Z|[+-]\\d{2}:?\\d{2})$")) t = t + "Z";
                return java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli();
            }
        } catch (Exception ignored) {
            return null;
        }
        if (!s.matches("\\d{2}\\.\\d{2}\\.\\d{4}(\\s\\d{2}:\\d{2}(:\\d{2})?)?") && !s.matches("\\d{4}-\\d{2}-\\d{2}")) return null;
        String[] pats = {"dd.MM.yyyy", "dd.MM.yyyy HH:mm", "dd.MM.yyyy HH:mm:ss"};
        for (String p : pats) {
            try {
                java.text.SimpleDateFormat df = new java.text.SimpleDateFormat(p, Locale.GERMANY);
                df.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                return df.parse(s).getTime();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /** Formatiert einen API-Datum als DD.MM.YYYY (null bleibt null). */
    public static String formatApiDate(Long ms) {
        if (ms == null) return null;
        return new java.text.SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY)
                .format(new java.util.Date(ms));
    }

    /** Ergebnis der Angebots-/Vertrag-Abfrage. */
    public static final class OfferInfo {
        private final String name;
        private final Long start;
        private final Long end;
        private final Double balance;

        OfferInfo(String name, Long start, Long end, Double balance) {
            this.name = name;
            this.start = start;
            this.end = end;
            this.balance = balance;
        }

        public String name() { return name; }
        public Long start() { return start; }
        public Long end() { return end; }
        public Double balance() { return balance; }
    }

    // Tief verschachteltes JSON darf keinen StackOverflow auslösen.
    private static final int MAX_DEPTH = 32;

    private RestParser() {
    }

    /**
     * Liest das Inland-Restvolumen aus dem Seitentext.
     * Auf der Portal-Seite stehen oft zwei Karten: "Noch 862 MB ... Inland" und
     * "Noch 25,2 GB ... Roaming EU". Genommen wird die Zahl, die näher an
     * "Inland" als an "Roaming/EU/Ausland" steht - nicht einfach die erste oder
     * die in GB. Ohne klare Zuordnung lieber null als die falsche Zahl.
     */
    public static String parseRest(String txt) {
        if (txt == null) return null;
        String inland = null;
        Map<String, String> candidates = new LinkedHashMap<>();
        Matcher m = REST.matcher(txt);
        while (m.find()) {
            String formatted;
            if ("GB".equalsIgnoreCase(m.group(2))) {
                formatted = germanNumber(m.group(1));
            } else {
                Double mb = parseGerman(m.group(1));
                if (mb == null) continue;
                double gb = mb / 1024;
                // 0,5 MB darf nicht zu "0.000 GB" gerundet werden.
                formatted = String.format(Locale.US, gb < 0.01 ? "%.5f" : "%.3f", gb);
            }
            if (formatted == null) continue;
            // Die Karten stehen als "Noch <Zahl> ... <Label>" hintereinander:
            // Das erste Label NACH der Zahl ordnet sie Inland oder Roaming zu.
            int ii = firstLabelAfter(INLAND, txt, m.end());
            int ir = firstLabelAfter(ROAMING, txt, m.end());
            boolean isIn = ii >= 0 && (ir < 0 || ii < ir);
            boolean isRo = ir >= 0 && (ii < 0 || ir < ii);
            if (isIn && inland == null) inland = formatted;
            if (!isRo) candidates.put(formatted, formatted);
        }
        if (inland != null) return inland;
        return candidates.size() == 1 ? candidates.values().iterator().next() : null;
    }

    private static int firstLabelAfter(Pattern p, String txt, int from) {
        Matcher m = p.matcher(txt);
        return m.find(from) ? m.start() : -1;
    }

    /**
     * Deutsche Zahl aus dem Portaltext: Punkt gruppiert Tausender, Komma ist
     * das Dezimalzeichen ("1.234,5" -> 1234.5). Ein Punkt ohne Komma zählt nur
     * als Tausender, wenn er sauber in 3er-Gruppen steht ("1.234" -> 1234,
     * "0.5" -> 0.5).
     */
    static String germanNumber(String n) {
        Double d = parseGerman(n);
        if (d == null) return null;
        String s = String.valueOf(d);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    static Double parseGerman(String n) {
        if (n == null) return null;
        String s = n.trim();
        if (s.isEmpty()) return null;
        boolean comma = s.indexOf(',') >= 0;
        boolean dot = s.indexOf('.') >= 0;
        if (comma && dot) {
            s = s.replace(".", "").replace(',', '.');
        } else if (comma) {
            s = s.replace(',', '.');
        } else if (dot && s.matches("\\d{1,3}(\\.\\d{3})+")) {
            s = s.replace(".", "");
        }
        try {
            return Double.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Aufgeräumte Speicher-/Anzeigeform eines Restwerts: höchstens 3
     * Nachkommastellen (bei sehr kleinen Werten 5), ohne überflüssige Nullen.
     * Der Wert bleibt in GB mit Punkt als Dezimalzeichen gespeichert.
     */
    public static String normalizeRest(String rest) {
        if (rest == null) return null;
        try {
            double v = Double.parseDouble(rest.trim().replace(',', '.'));
            if (v < 0 || Double.isNaN(v) || Double.isInfinite(v)) return null;
            String s = String.format(Locale.US, v > 0 && v < 0.01 ? "%.5f" : "%.3f", v);
            if (s.contains(".")) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    /** Sucht in der API-Antwort ein Restvolumen; MB/KB/Bytes werden in GB umgerechnet. */
    public static String parseJsonRest(String json) {
        if (json == null) return null;
        try {
            Object root = new Json(json).root();
            String offers = offersRest(root, 0);
            if (offers != null) return offers;
            return walkJson(root, "", 0);
        } catch (Exception e) {
            return null;
        }
    }

    // ALDI-Offers-Antwort: pack[] mit allocated/used in Kilobyte; der
    // EU-Grant (dataGrantAmountFUP) zählt nicht zum Inland-Volumen.
    private static String offersRest(Object node, int depth) {
        if (depth > MAX_DEPTH) return null;
        if (node instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) node;
            Object so = m.get("subscribedOffers");
            if (so instanceof List) {
                String hit = fromOffers((List<?>) so);
                if (hit != null) return hit;
            }
            for (Object v : m.values()) {
                String hit = offersRest(v, depth + 1);
                if (hit != null) return hit;
            }
        } else if (node instanceof List) {
            for (Object v : (List<?>) node) {
                String hit = offersRest(v, depth + 1);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private static String fromOffers(List<?> offers) {
        String first = null;
        for (Object o : offers) {
            if (!(o instanceof Map)) continue;
            Map<?, ?> offer = (Map<?, ?>) o;
            String gb = packRest(offer);
            if (gb == null) continue;
            if ("active".equals(String.valueOf(offer.get("status")))
                    && Boolean.TRUE.equals(offer.get("isOnDemandRefillApplicable"))) {
                return gb;
            }
            if (first == null) first = gb;
        }
        return first;
    }

    private static String packRest(Map<?, ?> offer) {
        Object packs = offer.get("pack");
        if (!(packs instanceof List)) return null;
        for (Object p : (List<?>) packs) {
            if (!(p instanceof Map)) continue;
            Map<?, ?> pack = (Map<?, ?>) p;
            if (!"data".equals(pack.get("type"))) continue;
            if ("dataGrantAmountFUP".equals(pack.get("balanceAttributeReference"))) continue;
            Double alloc = number(pack.get("allocated"));
            Double used = number(pack.get("used"));
            if (alloc == null || used == null) continue;
            Object unit = pack.get("unit");
            double div = unitDivisor(unit == null ? "kilobytes" : String.valueOf(unit));
            double gb = (alloc - used) / div;
            if (gb < 0 || Double.isNaN(gb) || Double.isInfinite(gb)) continue;
            String out = normalizeRest(String.format(Locale.US, "%.5f", gb));
            if (out != null) return out;
        }
        return null;
    }

    private static Double number(Object v) {
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof String) {
            try {
                return Double.valueOf(((String) v).trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private static double unitDivisor(String unit) {
        String u = unit.trim().toLowerCase(Locale.ROOT);
        if (u.equals("gigabytes") || u.equals("gigabyte") || u.equals("gb") || u.equals("gib")) return 1;
        if (u.equals("megabytes") || u.equals("megabyte") || u.equals("mb") || u.equals("mib")) return 1024;
        if (u.equals("bytes") || u.equals("byte") || u.equals("b")) return 1024d * 1024d * 1024d;
        return 1024d * 1024d;
    }

    // Zerlegt camelCase/snake_case in Wörter: "remainingVolumeMb" -> [remaining, volume, mb].
    private static String[] words(String key) {
        String spaced = key.replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
        String[] raw = spaced.split("[^a-z0-9]+");
        // split() behält leere Treffer am Anfang (z. B. vor einem Emoji) – die zählen nicht.
        int n = 0;
        for (String r : raw) if (!r.isEmpty()) n++;
        String[] out = new String[n];
        int k = 0;
        for (String r : raw) if (!r.isEmpty()) out[k++] = r;
        return out;
    }

    private static boolean isRestWord(String w) {
        return w.equals("remaining") || w.equals("rest") || w.equals("left");
    }

    private static boolean isVolumeWord(String w) {
        return w.equals("volume") || w.equals("data") || w.equals("traffic") || w.equals("quota")
                || w.equals("gb") || w.equals("mb") || w.equals("kb")
                || w.equals("byte") || w.equals("bytes");
    }

    // Diese Wörter disqualifizieren einen Treffer: "remainingDays"/"remainingSms"
    // ist kein Volumen, sondern eine Anzahl.
    private static boolean isCountWord(String w) {
        return w.equals("days") || w.equals("day") || w.equals("sms") || w.equals("minutes")
                || w.equals("minute") || w.equals("hours") || w.equals("hour") || w.equals("seconds")
                || w.equals("second") || w.equals("count") || w.equals("percent") || w.equals("pct")
                || w.equals("price") || w.equals("rate") || w.equals("money") || w.equals("euro")
                || w.equals("cents") || w.equals("items") || w.equals("users") || w.equals("messages")
                || w.equals("date") || w.equals("time");
    }

    private static String walkJson(Object node, String path, int depth) {
        if (depth > MAX_DEPTH) return null;
        if (node instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) node).entrySet()) {
                String hit = walkJson(e.getValue(), path + "/" + e.getKey(), depth + 1);
                if (hit != null) return hit;
            }
        } else if (node instanceof List) {
            List<?> l = (List<?>) node;
            for (int i = 0; i < l.size(); i++) {
                String hit = walkJson(l.get(i), path + "[" + i + "]", depth + 1);
                if (hit != null) return hit;
            }
        } else if (node instanceof Number || (node instanceof String
                && ((String) node).matches("[0-9]+(?:[.,][0-9]+)?"))) {
            String leafKey = path.substring(path.lastIndexOf('/') + 1);
            String[] leaf = words(leafKey);
            boolean rest = false;
            for (String w : words(path)) {
                if (isRestWord(w)) rest = true;
            }
            boolean volume = false;
            boolean count = false;
            for (String w : leaf) {
                if (isVolumeWord(w)) volume = true;
                if (isCountWord(w)) count = true;
            }
            // "left" allein reicht; zusammengesetzte Keys brauchen ein Volumen-Wort.
            if (rest && !count && (volume || leaf.length == 1)) {
                try {
                    double d = Double.parseDouble(node.toString().replace(',', '.'));
                    for (String w : leaf) {
                        if (w.equals("mb")) d = d / 1024;
                        else if (w.equals("kb")) d = d / (1024 * 1024);
                        else if (w.equals("byte") || w.equals("bytes")) d = d / (1024 * 1024 * 1024);
                    }
                    if (d >= 0 && d < 1000) {
                        return String.format(Locale.US, "%.2f", d);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return null;
    }

    /** Minimaler JSON-Leser: Map, List, Number, String, Boolean, null - strikt, nicht tolerant. */
    private static final class Json {
        private final String s;
        private int i;

        Json(String s) {
            // Ein BOM am Anfang ist kein Inhalt.
            this.s = s.startsWith("\uFEFF") ? s.substring(1) : s;
        }

        Object root() {
            skip();
            Object v = value();
            skip();
            if (i != s.length()) throw new IllegalStateException("Inhalt nach dem JSON bei " + i);
            return v;
        }

        private void skip() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        private Object value() {
            skip();
            if (i >= s.length()) throw new IllegalStateException("JSON endet bei " + i);
            char c = s.charAt(i);
            if (c == '{') return obj();
            if (c == '[') return arr();
            if (c == '"') return str();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            return num();
        }

        private Map<String, Object> obj() {
            Map<String, Object> m = new LinkedHashMap<>();
            i++; // {
            skip();
            if (i < s.length() && s.charAt(i) == '}') { i++; return m; }
            while (true) {
                skip();
                String k = str();
                skip();
                if (i >= s.length() || s.charAt(i) != ':') {
                    throw new IllegalStateException("':' erwartet bei " + i);
                }
                i++;
                m.put(k, value());
                skip();
                if (i >= s.length()) throw new IllegalStateException("Objekt nicht geschlossen");
                char c = s.charAt(i++);
                if (c == '}') return m;
                if (c != ',') throw new IllegalStateException("',' oder '}' erwartet bei " + (i - 1));
            }
        }

        private List<Object> arr() {
            List<Object> l = new ArrayList<>();
            i++; // [
            skip();
            if (i < s.length() && s.charAt(i) == ']') { i++; return l; }
            while (true) {
                l.add(value());
                skip();
                if (i >= s.length()) throw new IllegalStateException("Array nicht geschlossen");
                char c = s.charAt(i++);
                if (c == ']') return l;
                if (c != ',') throw new IllegalStateException("',' oder ']' erwartet bei " + (i - 1));
            }
        }

        private String str() {
            if (i >= s.length() || s.charAt(i) != '"') {
                throw new IllegalStateException("String erwartet bei " + i);
            }
            i++;
            StringBuilder b = new StringBuilder();
            boolean closed = false;
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') { closed = true; break; }
                if (c == '\\') {
                    if (i >= s.length()) throw new IllegalStateException("Escape am Ende");
                    char e = s.charAt(i++);
                    switch (e) {
                        case 'n': b.append('\n'); break;
                        case 't': b.append('\t'); break;
                        case 'r': b.append('\r'); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'u':
                            if (i + 4 > s.length()) throw new IllegalStateException("unvollständiges \\u");
                            b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                            break;
                        default: b.append(e);
                    }
                } else {
                    b.append(c);
                }
            }
            if (!closed) throw new IllegalStateException("String nicht geschlossen");
            return b.toString();
        }

        private Number num() {
            int st = i;
            while (i < s.length() && "-+.eE0123456789".indexOf(s.charAt(i)) >= 0) i++;
            if (st == i) throw new IllegalStateException("Zahl erwartet bei " + i);
            String n = s.substring(st, i);
            try {
                return Double.valueOf(n);
            } catch (NumberFormatException e) {
                throw new IllegalStateException("kaputte Zahl: " + n);
            }
        }
    }
}
