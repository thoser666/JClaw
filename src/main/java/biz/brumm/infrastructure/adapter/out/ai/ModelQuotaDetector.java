package biz.brumm.infrastructure.adapter.out.ai;

import java.util.List;
import java.util.Locale;

/**
 * Erkennt erschoepfte Quota bei Modell-Antworten und Modell-Fehlern (P4-32).
 * <p>
 * Ein reiner 429-Rate-Limit ohne Quota-Hinweis bleibt ein voruebergehender Fehler und wird
 * weiterhin wiederholt. HTTP 402 und Fehler mit Quota-, Billing- oder Credit-Hinweis wechseln
 * dagegen das Modell, statt denselben Aufruf zu wiederholen.
 */
final class ModelQuotaDetector {

    private static final List<String> QUOTA_MARKERS = List.of(
            "insufficient_quota", "quota", "billing", "credit balance", "payment required");
    private static final int MAX_CAUSE_DEPTH = 10;

    private ModelQuotaDetector() {
    }

    static boolean isQuotaResponse(int status, String body) {
        if (status == 402) {
            return true;
        }
        if (status != 429 && status != 403) {
            return false;
        }
        return containsQuotaMarker(body);
    }

    static boolean isQuotaFailure(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof ModelQuotaExceededException) {
                return true;
            }
            if (containsQuotaMarker(current.getMessage())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean containsQuotaMarker(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return QUOTA_MARKERS.stream().anyMatch(lower::contains);
    }
}
