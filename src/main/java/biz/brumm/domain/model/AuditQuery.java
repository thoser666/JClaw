package biz.brumm.domain.model;

import java.time.Instant;

/** Filter und Pagination fuer die Audit-Abfrage. */
public record AuditQuery(Instant from, Instant to, String eventType, AuditOutcome outcome,
                         String actor, int page, int size) {

    public static final int DEFAULT_PAGE = 0;
    public static final int DEFAULT_SIZE = 50;
    public static final int MAX_SIZE = 200;

    public AuditQuery {
        if (page < 0) {
            throw new IllegalArgumentException("page darf nicht negativ sein.");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("size muss zwischen 1 und " + MAX_SIZE + " liegen.");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("from darf nicht nach to liegen.");
        }
        eventType = normalize(eventType);
        actor = normalize(actor);
    }

    public static AuditQuery of(Instant from, Instant to, String eventType, AuditOutcome outcome,
                                String actor, Integer page, Integer size) {
        return new AuditQuery(from, to, eventType, outcome, actor,
                page == null ? DEFAULT_PAGE : page,
                size == null ? DEFAULT_SIZE : size);
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
