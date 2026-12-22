package biz.brumm.domain.model;

import java.util.List;

/** Eine Seite von Audit-Ereignissen (neueste zuerst). */
public record AuditPage(List<AuditEvent> events, int page, int size, long totalElements) {

    public AuditPage {
        events = events == null ? List.of() : List.copyOf(events);
    }

    public int totalPages() {
        if (size <= 0) {
            return 0;
        }
        return (int) ((totalElements + size - 1) / size);
    }
}
