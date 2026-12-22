package biz.brumm.domain.service;

import biz.brumm.config.AuditProperties;
import biz.brumm.domain.model.AuditChain;
import biz.brumm.domain.model.AuditDraft;
import biz.brumm.domain.model.AuditEvent;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.AuditPage;
import biz.brumm.domain.model.AuditQuery;
import biz.brumm.domain.model.AuditVerification;
import biz.brumm.domain.port.out.AuditLedger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Fachlicher Einstiegspunkt des Audit-Ledgers: redigiert alle Felder (nie Secrets, rohe
 * Tokens oder vollstaendige Prompt-/Nachrichteninhalte), haengt Ereignisse an die Hash-Kette
 * an, fuehrt die kettenkonforme Retention aus und verifiziert die Integritaet.
 *
 * <p>Schreibfehler werden geloggt und als {@link AuditWriteException} gemeldet; ein Ereignis
 * gilt nie als erfolgreich auditiert, wenn das Speichern fehlschlaegt. Sicherheitskritische
 * Aufrufer (z. B. Remote-Control) brechen dann fail-closed ab; beobachtende Aufrufer nutzen
 * {@link #recordBestEffort} und setzen den Ablauf ohne Erfolgs-Audit fort.</p>
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    public static final String SYSTEM_ACTOR = "system";
    public static final String ANONYMOUS_ACTOR = "anonymous";

    static final int MAX_EVENT_TYPE_LENGTH = 100;
    static final int MAX_ACTOR_LENGTH = 255;
    static final int MAX_SESSION_LENGTH = 255;
    static final int MAX_TARGET_LENGTH = 500;
    static final int MAX_METADATA_VALUE_LENGTH = 200;

    private static final int RETENTION_BATCH_SIZE = 500;
    private static final long PRUNE_INTERVAL_MILLIS = 60L * 60L * 1000L;
    private static final Pattern METADATA_KEY = Pattern.compile("[A-Za-z0-9_.-]{1,64}");

    /** Schluessel, deren Werte nie im Audit-Ledger landen duerfen (auch nicht redigiert). */
    private static final Set<String> FORBIDDEN_METADATA_KEYS = Set.of(
            "prompt", "content", "message", "messages", "arguments", "args", "result",
            "response", "body", "token", "rawtoken", "raw_token", "secret", "secrets",
            "password", "passwort", "authorization", "apikey", "api_key");

    private final AuditLedger ledger;
    private final AuditProperties properties;
    private final CredentialLeakGuard credentialLeakGuard;
    private final AtomicLong lastPruneMillis = new AtomicLong();

    public AuditService(AuditLedger ledger, AuditProperties properties,
                        CredentialLeakGuard credentialLeakGuard) {
        this.ledger = ledger;
        this.properties = properties;
        this.credentialLeakGuard = credentialLeakGuard;
    }

    public boolean isEnabled() {
        return properties.enabled();
    }

    public AuditProperties properties() {
        return properties;
    }

    /**
     * Schreibt ein Audit-Ereignis. Bei deaktiviertem Ledger ein No-op. Schlaegt das Speichern
     * fehl, wird der Fehler geloggt und {@link AuditWriteException} geworfen.
     */
    public void write(String eventType, AuditOutcome outcome, String actor, String sessionId,
                      String target, Map<String, String> metadata) {
        if (!properties.enabled()) {
            return;
        }
        try {
            appendSanitized(eventType, outcome, actor, sessionId, target, metadata);
        } catch (RuntimeException e) {
            log.error("Audit-Ereignis '{}' konnte nicht gespeichert werden: {}", eventType, e.getMessage());
            throw new AuditWriteException("Audit-Ereignis konnte nicht gespeichert werden: " + e.getMessage(), e);
        }
        maybePrune();
    }

    /** Kurzform mit Akteur {@code system} und ohne Session-Bezug. */
    public void write(String eventType, AuditOutcome outcome, String target, Map<String, String> metadata) {
        write(eventType, outcome, SYSTEM_ACTOR, null, target, metadata);
    }

    /** Kurzform ohne Metadaten. */
    public void write(String eventType, AuditOutcome outcome, String actor, String sessionId, String target) {
        write(eventType, outcome, actor, sessionId, target, Map.of());
    }

    /**
     * Wie {@link #record}, aber ein Schreibfehler wird nur geloggt und bricht den beobachteten
     * Ablauf nicht ab. Das Ereignis gilt dann als nicht auditiert.
     */
    public void recordBestEffort(String eventType, AuditOutcome outcome, String actor, String sessionId,
                                 String target, Map<String, String> metadata) {
        if (!properties.enabled()) {
            return;
        }
        try {
            write(eventType, outcome, actor, sessionId, target, metadata);
        } catch (AuditWriteException _) {
            log.debug("Audit-Ereignis '{}' nicht gespeichert; Ablauf laeuft ohne Audit weiter.", eventType);
        }
    }

    /** Kurzform von {@link #recordBestEffort} mit Akteur {@code system}. */
    public void recordBestEffort(String eventType, AuditOutcome outcome, String target,
                                 Map<String, String> metadata) {
        recordBestEffort(eventType, outcome, SYSTEM_ACTOR, null, target, metadata);
    }

    /** Gefilterte, paginierte Abfrage (neueste zuerst). */
    public AuditPage query(AuditQuery query) {
        return ledger.query(query);
    }

    /** Prueft Sequenz, Hash-Kette und Anchor gegen die gespeicherten Ereignisse. */
    public AuditVerification verify() {
        return AuditChain.verify(ledger.anchor(), ledger.findAllOrdered());
    }

    /**
     * Entfernt Ereignisse aelter als {@code retentionDays} als Praefix aus dem Ledger. Der
     * Anchor bewahrt die Retention-Grenze, damit die verbleibende Kette weiter pruefbar ist.
     * Die Bereinigung selbst wird als {@code audit.retention} protokolliert.
     *
     * @return Anzahl entfernter Ereignisse (0 bei deaktivierter Retention oder ohne Treffer)
     */
    public int pruneExpired() {
        if (!properties.enabled() || properties.retentionDays() <= 0) {
            return 0;
        }
        Instant cutoff = Instant.now().minus(properties.retentionDays(), ChronoUnit.DAYS);
        int total = 0;
        int removedInBatch;
        do {
            List<AuditEvent> expired = ledger.findExpired(cutoff, RETENTION_BATCH_SIZE);
            removedInBatch = expired.size();
            if (removedInBatch > 0) {
                AuditEvent last = expired.get(removedInBatch - 1);
                ledger.pruneThrough(last.sequence(), last.entryHash());
                total += removedInBatch;
            }
        } while (removedInBatch == RETENTION_BATCH_SIZE);

        if (total > 0) {
            try {
                appendSanitized(AuditEventTypes.AUDIT_RETENTION, AuditOutcome.ALLOWED, SYSTEM_ACTOR, null,
                        "retention-days=" + properties.retentionDays(),
                        Map.of("removed", String.valueOf(total),
                                "retentionDays", String.valueOf(properties.retentionDays())));
            } catch (RuntimeException e) {
                log.error("Audit-Retention: Entfernen von {} Ereignis(se) nicht protokollierbar: {}",
                        total, e.getMessage());
            }
        }
        return total;
    }

    private AuditEvent appendSanitized(String eventType, AuditOutcome outcome, String actor, String sessionId,
                                       String target, Map<String, String> metadata) {
        String safeEventType = truncate(redact(eventType), MAX_EVENT_TYPE_LENGTH);
        if (safeEventType == null || safeEventType.isBlank()) {
            throw new IllegalArgumentException("Audit-Ereignistyp darf nicht leer sein.");
        }
        String safeActor = truncate(redact(actor), MAX_ACTOR_LENGTH);
        if (safeActor == null || safeActor.isBlank()) {
            safeActor = SYSTEM_ACTOR;
        }
        String safeSession = truncate(redact(sessionId), MAX_SESSION_LENGTH);
        String safeTarget = truncate(redact(target), MAX_TARGET_LENGTH);
        AuditDraft draft = new AuditDraft(
                Instant.now().truncatedTo(ChronoUnit.MICROS),
                safeActor, safeSession, safeEventType, safeTarget,
                outcome == null ? AuditOutcome.FAILED : outcome,
                sanitizeMetadata(metadata));
        return ledger.append(draft);
    }

    private Map<String, String> sanitizeMetadata(Map<String, String> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return Map.of();
        }
        Map<String, String> clean = new TreeMap<>();
        for (Map.Entry<String, String> entry : metadata.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                putSanitizedMetadata(clean, entry.getKey(), entry.getValue());
            }
        }
        return clean;
    }

    private void putSanitizedMetadata(Map<String, String> target, String key, String value) {
        String trimmedKey = key.trim();
        if (METADATA_KEY.matcher(trimmedKey).matches()
                && !FORBIDDEN_METADATA_KEYS.contains(trimmedKey.toLowerCase(Locale.ROOT))) {
            target.put(trimmedKey, truncate(redact(value), MAX_METADATA_VALUE_LENGTH));
        }
    }

    private String redact(String value) {
        if (value == null || credentialLeakGuard == null) {
            return value;
        }
        return credentialLeakGuard.redact(value);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private void maybePrune() {
        if (properties.retentionDays() <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        long last = lastPruneMillis.get();
        if (now - last < PRUNE_INTERVAL_MILLIS || !lastPruneMillis.compareAndSet(last, now)) {
            return;
        }
        try {
            pruneExpired();
        } catch (RuntimeException e) {
            log.warn("Audit-Retention fehlgeschlagen: {}", e.getMessage());
        }
    }
}
