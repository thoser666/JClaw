package biz.brumm.domain.service;

import biz.brumm.config.ObservabilityProperties;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redaktion fuer alle exportierten Telemetriedaten (Logs, Span- und Metrik-Attribute).
 * <p>
 * Maskiert bekannte Secrets aus dem {@link CredentialLeakGuard} (auch wenn der Guardrail
 * selbst deaktiviert ist), eingebaute Secret-Muster und die konfigurierten Muster unter
 * {@code jclaw.observability.redaction.patterns}. Der Platzhalter ist
 * {@link CredentialLeakGuard#REDACTED}; Secrets bleiben auch bei aktivierter
 * Content-Erfassung maskiert.
 */
public final class TelemetryRedactor {

    private static final String REDACTED = CredentialLeakGuard.REDACTED;

    private static final List<Pattern> BUILT_IN_PATTERNS = List.of(
            Pattern.compile("\\bsk-[A-Za-z0-9_-]{8,}\\b"),
            Pattern.compile("\\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\\b"),
            Pattern.compile("\\bxox[baprs]-[A-Za-z0-9-]{10,}\\b"),
            Pattern.compile("\\bAKIA[0-9A-Z]{16}\\b"),
            Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{8,}"),
            Pattern.compile("(?i)\\b(?:api[_-]?key|access[_-]?token|token|secret|password|passwd)"
                    + "\\s*[:=]\\s*\\S+"));

    private final CredentialLeakGuard credentialLeakGuard;
    private final List<Pattern> customPatterns;

    public TelemetryRedactor(ObservabilityProperties properties, CredentialLeakGuard credentialLeakGuard) {
        this.credentialLeakGuard = credentialLeakGuard;
        List<Pattern> compiled = new ArrayList<>();
        if (properties != null && properties.redaction() != null) {
            for (String pattern : properties.redaction().patterns()) {
                compiled.add(Pattern.compile(pattern));
            }
        }
        this.customPatterns = List.copyOf(compiled);
    }

    /** Ersetzt bekannte Secrets und Muster im Text durch {@link CredentialLeakGuard#REDACTED}. */
    public String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = text;
        if (credentialLeakGuard != null) {
            for (String secret : credentialLeakGuard.knownSecrets()) {
                if (secret != null && !secret.isEmpty()) {
                    result = result.replace(secret, REDACTED);
                }
            }
        }
        for (Pattern pattern : BUILT_IN_PATTERNS) {
            result = replace(result, pattern);
        }
        for (Pattern pattern : customPatterns) {
            result = replace(result, pattern);
        }
        return result;
    }

    private static String replace(String text, Pattern pattern) {
        Matcher matcher = pattern.matcher(text);
        return matcher.replaceAll(Matcher.quoteReplacement(REDACTED));
    }
}
