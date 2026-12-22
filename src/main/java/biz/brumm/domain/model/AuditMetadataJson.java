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
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> entry : new TreeMap<>(metadata).entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                appendString(sb, entry.getKey());
                sb.append(':');
                appendString(sb, entry.getValue());
            }
        }
        return sb.append('}').toString();
    }

    /** Liest eine flache JSON-Objekt-Darstellung; ungueltige Eingaben ergeben eine leere Map. */
    public static Map<String, String> parse(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        int start = skipWhitespace(json, 0);
        if (!isCharAt(json, start, '{')) {
            return Map.of();
        }
        int position = skipWhitespace(json, start + 1);
        Map<String, String> result = new TreeMap<>();
        if (isCharAt(json, position, '}')) {
            return Collections.unmodifiableMap(result);
        }
        int[] cursor = {position};
        while (parseEntry(json, result, cursor)) {
            int next = skipWhitespace(json, cursor[0]);
            if (isCharAt(json, next, '}')) {
                return Collections.unmodifiableMap(result);
            }
            if (!isCharAt(json, next, ',')) {
                return Map.of();
            }
            cursor[0] = skipWhitespace(json, next + 1);
        }
        return Map.of();
    }

    private static boolean parseEntry(String json, Map<String, String> target, int[] cursor) {
        int start = skipWhitespace(json, cursor[0]);
        ParsedString key = readString(json, start);
        if (key == null) {
            return false;
        }
        int colon = skipWhitespace(json, key.next());
        if (!isCharAt(json, colon, ':')) {
            return false;
        }
        ParsedString value = readString(json, skipWhitespace(json, colon + 1));
        if (value == null) {
            return false;
        }
        target.put(key.value(), value.value());
        cursor[0] = value.next();
        return true;
    }

    private static boolean isCharAt(String json, int index, char expected) {
        return index < json.length() && json.charAt(index) == expected;
    }

    private static int skipWhitespace(String json, int start) {
        int i = start;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
            i++;
        }
        return i;
    }

    private static ParsedString readString(String json, int start) {
        if (!isCharAt(json, start, '"')) {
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
                i = readEscape(json, value, i);
                if (i < 0) {
                    return null;
                }
            } else if (c < 0x20) {
                return null;
            } else {
                value.append(c);
            }
        }
        return null;
    }

    private static int readEscape(String json, StringBuilder out, int index) {
        if (index >= json.length()) {
            return -1;
        }
        char escape = json.charAt(index);
        return switch (escape) {
            case '"' -> appendAndAdvance(out, '"', index + 1);
            case '\\' -> appendAndAdvance(out, '\\', index + 1);
            case '/' -> appendAndAdvance(out, '/', index + 1);
            case 'b' -> appendAndAdvance(out, '\b', index + 1);
            case 'f' -> appendAndAdvance(out, '\f', index + 1);
            case 'n' -> appendAndAdvance(out, '\n', index + 1);
            case 'r' -> appendAndAdvance(out, '\r', index + 1);
            case 't' -> appendAndAdvance(out, '\t', index + 1);
            case 'u' -> readUnicodeEscape(json, out, index + 1);
            default -> -1;
        };
    }

    private static int appendAndAdvance(StringBuilder out, char value, int next) {
        out.append(value);
        return next;
    }

    private static int readUnicodeEscape(String json, StringBuilder out, int index) {
        if (index + 4 > json.length()) {
            return -1;
        }
        try {
            out.append((char) Integer.parseInt(json.substring(index, index + 4), 16));
        } catch (NumberFormatException _) {
            return -1;
        }
        return index + 4;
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
                default -> appendControlOrChar(sb, c);
            }
        }
        sb.append('"');
    }

    private static void appendControlOrChar(StringBuilder sb, char c) {
        if (c < 0x20) {
            sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
        } else {
            sb.append(c);
        }
    }

    private record ParsedString(String value, int next) {
    }
}
