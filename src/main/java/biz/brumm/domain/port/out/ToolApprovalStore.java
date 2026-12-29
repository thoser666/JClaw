package biz.brumm.domain.port.out;

import biz.brumm.domain.model.ToolApprovalRequest;
import biz.brumm.domain.model.ToolApprovalStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistenter Speicher fuer Operator-Freigaben schreibender Tool-Aufrufe (Issue #61). */
public interface ToolApprovalStore {

    ToolApprovalRequest save(ToolApprovalRequest request);

    Optional<ToolApprovalRequest> findById(String id);

    List<ToolApprovalRequest> findByStatus(ToolApprovalStatus status);

    /** Neueste Anfrage mit diesem Status fuer die Bindung {@code runId/toolName/argumentHash}. */
    Optional<ToolApprovalRequest> findLatest(String runId, String toolName, String argumentHash,
                                             ToolApprovalStatus status);

    /** Atomarer Statuswechsel nur aus {@code from}; liefert false, wenn der Status nicht passt. */
    boolean transition(String id, ToolApprovalStatus from, ToolApprovalStatus to, String decidedBy,
                       Instant decidedAt);

    /** Atomarer Einmal-Verbrauch einer freigegebenen Anfrage; true nur beim ersten Mal. */
    boolean markUsed(String id, Instant usedAt);
}
