package biz.brumm.domain.model;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Kanonische JSON-Darstellung flacher Audit-Metadaten ({@code Map<String, String>}).
 * Schluessel werden sortiert geschrieben, damit derselbe Inhalt immer denselben Hash ergibt.
 */
public final class AuditMetadataJson {

    private AuditMetadataJson() {
    }

    /** Serialisiert die Metadaten deterministisch (sortierte Schluessel). */
    public static String write(Map<String, String> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return "{}";
        }
        TreeMap<String, String> sorted = new TreeMap<>(metadata);
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            if (!first) {
                sb.append(',');
            }
            first = false;
            appendString(sb, entry.getKey());
            sb.append(':');
            appendString(sb, entry.getValue());
        }
        return sb.append('}').toString();
    }

    /** Liest eine flache JSON-Objekt-Darstellung; ungueltige Eingaben ergeben eine leere Map. */
    public static Map<String, String> parse(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        int i = skipWhitespace(json, 0);
        if (i >= json.length() || json.charAt(i) != '{') {
            return Map.of();
        }
        Map<String, String> result = new TreeMap<>();
        i = skipWhitespace(json, i + 1);
        if (i < json.length() && json.charAt(i) == '}') {
            return Collections.unmodifiableMap(result);
        }
        while (i < json.length()) {
            i = skipWhitespace(json, i);
            ParsedString key = readString(json, i);
            if (key == null) {
                return Map.of();
            }
            i = skipWhitespace(json, key.next());
            if (i >= json.length() || json.charAt(i) != ':') {
                return Map.of();
            }
            i = skipWhitespace(json, i + 1);
            ParsedString value = readString(json, i);
            if (value == null) {
                return Map.of();
            }
            result.put(key.value(), value.value());
            i = skipWhitespace(json, value.next());
            if (i < json.length() && json.charAt(i) == ',') {
                i++;
                continue;
            }
            if (i < json.length() && json.charAt(i) == '}') {
                break;
            }
            return Map.of();
        }
        return Collections.unmodifiableMap(result);
    }

    private static int skipWhitespace(String json, int start) {
        int i = start;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
            i++;
        }
        return i;
    }

    private static ParsedString readString(String json, int start) {
        if (start >= json.length() || json.charAt(start) != '"') {
            return null;
        }
        StringBuilder value = new StringBuilder();
        int i = start + 1;
        while (i < json.length()) {
            char c = json.charAt(i++);
            if (c == '"') {
                return new ParsedString(value.toString(), i);
            }
            if (c == '\\') {
                if (i >= json.length()) {
                    return null;
                }
                char escape = json.charAt(i++);
                switch (escape) {
                    case '"' -> value.append('"');
                    case '\\' -> value.append('\\');
                    case '/' -> value.append('/');
                    case 'b' -> value.append('\b');
                    case 'f' -> value.append('\f');
                    case 'n' -> value.append('\n');
                    case 'r' -> value.append('\r');
                    case 't' -> value.append('\t');
                    case 'u' -> {
                        if (i + 4 > json.length()) {
                            return null;
                        }
                        try {
                            value.append((char) Integer.parseInt(json.substring(i, i + 4), 16));
                        } catch (NumberFormatException e) {
                            return null;
                        }
                        i += 4;
                    }
                    default -> {
                        return null;
                    }
                }
            } else if (c < 0x20) {
                return null;
            } else {
                value.append(c);
            }
        }
        return null;
    }

    private static void appendString(StringBuilder sb, String value) {
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    private record ParsedString(String value, int next) {
    }
}
