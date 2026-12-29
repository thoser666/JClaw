package biz.brumm.support;

import biz.brumm.domain.model.ToolApprovalRequest;
import biz.brumm.domain.model.ToolApprovalStatus;
import biz.brumm.domain.port.out.ToolApprovalStore;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Einfacher In-Memory-Speicher fuer Tests der Freigabe-Logik (Issue #61). */
public class InMemoryToolApprovalStore implements ToolApprovalStore {

    private static final Comparator<ToolApprovalRequest> RECENCY = Comparator
            .comparing(ToolApprovalRequest::createdAt)
            .thenComparing(ToolApprovalRequest::id);

    private final Map<String, ToolApprovalRequest> requests = new LinkedHashMap<>();

    @Override
    public synchronized ToolApprovalRequest save(ToolApprovalRequest request) {
        requests.put(request.id(), request);
        return request;
    }

    @Override
    public synchronized Optional<ToolApprovalRequest> findById(String id) {
        return Optional.ofNullable(requests.get(id));
    }

    @Override
    public synchronized List<ToolApprovalRequest> findByStatus(ToolApprovalStatus status) {
        return requests.values().stream()
                .filter(request -> request.status() == status)
                .sorted(RECENCY.reversed())
                .toList();
    }

    @Override
    public synchronized Optional<ToolApprovalRequest> findLatest(String runId, String toolName, String argumentHash,
                                                                 ToolApprovalStatus status) {
        return requests.values().stream()
                .filter(request -> request.status() == status
                        && request.runId().equals(runId)
                        && request.toolName().equals(toolName)
                        && request.argumentHash().equals(argumentHash))
                .max(RECENCY);
    }

    @Override
    public synchronized boolean transition(String id, ToolApprovalStatus from, ToolApprovalStatus to,
                                           String decidedBy, Instant decidedAt) {
        ToolApprovalRequest current = requests.get(id);
        if (current == null || current.status() != from) {
            return false;
        }
        requests.put(id, copy(current, to, decidedAt, decidedBy, current.usedAt()));
        return true;
    }

    @Override
    public synchronized boolean markUsed(String id, Instant usedAt) {
        ToolApprovalRequest current = requests.get(id);
        if (current == null || current.status() != ToolApprovalStatus.APPROVED) {
            return false;
        }
        requests.put(id, copy(current, ToolApprovalStatus.USED, current.decidedAt(), current.decidedBy(), usedAt));
        return true;
    }

    private static ToolApprovalRequest copy(ToolApprovalRequest request, ToolApprovalStatus status,
                                            Instant decidedAt, String decidedBy, Instant usedAt) {
        return new ToolApprovalRequest(request.id(), request.runId(), request.toolName(), request.argumentHash(),
                request.argumentSummary(), request.taintSources(), status, request.createdAt(), request.expiresAt(),
                decidedAt, decidedBy, usedAt);
    }
}
