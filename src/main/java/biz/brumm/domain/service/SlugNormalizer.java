package biz.brumm.domain.service;

import java.util.Locale;

/**
 * Normalisiert beliebige Texte linear zu einem Slug aus {@code a-z}, {@code 0-9} und {@code -}.
 * Bewusst ohne Regex, damit keine polynomielle Laufzeit (ReDoS) entstehen kann.
 */
public final class SlugNormalizer {

    private SlugNormalizer() {
    }

    public static String normalize(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        StringBuilder slug = new StringBuilder(lower.length());
        boolean separator = false;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                if (separator && !slug.isEmpty()) {
                    slug.append('-');
                }
                slug.append(c);
                separator = false;
            } else {
                separator = true;
            }
        }
        return slug.isEmpty() ? fallback : slug.toString();
    }
}
