package com.buddyapps.aldinachbucher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reine Parser-Logik (ohne Android), damit sie testbar ist:
 * Restvolumen aus Portal-Text und aus API-JSON lesen.
 * JSON wird selbst gelesen (Map/List/Number/String) - so hängt die Logik
 * weder an Android noch an einer org.json-Implementierung.
 */
public final class RestParser {

    private RestParser() {
    }

    /**
     * Liest "Noch X GB" bzw. "Noch X MB" aus dem Seitentext.
     * Bewusst KEIN generischer GB/MB-Fallback - sonst gewinnt eine fremde
     * Zahl von einem anderen Zähler (z. B. "25,2 GB von 25,2 GB").
     */
    public static String parseRest(String txt) {
        if (txt == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("Noch\\s*([\\d.,]+)\\s*GB", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(txt);
        if (m.find()) return normalize(m.group(1));
        m = java.util.regex.Pattern
                .compile("Noch\\s*([\\d.,]+)\\s*MB", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(txt);
        if (m.find()) {
            String mb = normalize(m.group(1));
            try {
                return String.format(java.util.Locale.US, "%.3f", Double.parseDouble(mb) / 1024);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    // "1,2" -> "1.2"
    static String normalize(String n) {
        return n == null ? null : n.replace(',', '.');
    }

    /**
     * Sucht in der API-Antwort ein Restvolumen: Schlüssel mit
     * remaining/rest/left gewinnen, MB wird in GB umgerechnet.
     */
    public static String parseJsonRest(String json) {
        if (json == null) return null;
        try {
            return walkJson(new Json(json).root(), "");
        } catch (Exception e) {
            return null;
        }
    }

    private static String walkJson(Object node, String path) {
        if (node instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) node).entrySet()) {
                String hit = walkJson(e.getValue(), path + "/" + e.getKey());
                if (hit != null) return hit;
            }
        } else if (node instanceof List) {
            List<?> l = (List<?>) node;
            for (int i = 0; i < l.size(); i++) {
                String hit = walkJson(l.get(i), path + "[" + i + "]");
                if (hit != null) return hit;
            }
        } else if (node instanceof Number || (node instanceof String
                && ((String) node).matches("[0-9]+(?:[.,][0-9]+)?"))) {
            String p = path.toLowerCase(java.util.Locale.ROOT);
            if (p.contains("remaining") || p.contains("rest") || p.contains("left")) {
                try {
                    double d = Double.parseDouble(node.toString().replace(',', '.'));
                    if (p.contains("mb")) d = d / 1024;
                    if (d >= 0 && d < 1000) {
                        return String.format(java.util.Locale.US, "%.2f", d);
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    /** Minimaler, toleranter JSON-Leser: Map, List, Number, String, Boolean, null. */
    private static final class Json {
        private final String s;
        private int i;

        Json(String s) {
            this.s = s;
        }

        Object root() {
            skip();
            return value();
        }

        private void skip() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        private Object value() {
            skip();
            if (i >= s.length()) throw new IllegalStateException("ende");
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
            while (i < s.length()) {
                skip();
                String k = str();
                skip();
                i++; // :
                m.put(k, value());
                skip();
                char c = s.charAt(i++);
                if (c == '}') return m;
            }
            return m;
        }

        private List<Object> arr() {
            List<Object> l = new ArrayList<>();
            i++; // [
            skip();
            if (i < s.length() && s.charAt(i) == ']') { i++; return l; }
            while (i < s.length()) {
                l.add(value());
                skip();
                char c = s.charAt(i++);
                if (c == ']') return l;
            }
            return l;
        }

        private String str() {
            StringBuilder b = new StringBuilder();
            if (i >= s.length() || s.charAt(i) != '"') return "";
            i++;
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') break;
                if (c == '\\' && i < s.length()) {
                    char e = s.charAt(i++);
                    switch (e) {
                        case 'n': b.append('\n'); break;
                        case 't': b.append('\t'); break;
                        case 'r': b.append('\r'); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'u':
                            b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                            break;
                        default: b.append(e);
                    }
                } else {
                    b.append(c);
                }
            }
            return b.toString();
        }

        private Number num() {
            int st = i;
            while (i < s.length() && "-+.eE0123456789".indexOf(s.charAt(i)) >= 0) i++;
            return Double.valueOf(s.substring(st, i));
        }
    }
}
