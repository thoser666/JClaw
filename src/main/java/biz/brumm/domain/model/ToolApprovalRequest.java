package biz.brumm.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Persistente Freigabeanfrage fuer einen schreibenden Tool-Aufruf in einem tainted Lauf
 * (Issue #61). Gebunden an {@code runId}, Toolname und Argument-Hash; enthaelt nie die rohen
 * Argumente, sondern nur eine redigierte, gekuerzte Zusammenfassung.
 */
public record ToolApprovalRequest(String id, String runId, String toolName, String argumentHash,
                                  String argumentSummary, List<TaintSource> taintSources,
                                  ToolApprovalStatus status, Instant createdAt, Instant expiresAt,
                                  Instant decidedAt, String decidedBy, Instant usedAt) {

    public ToolApprovalRequest {
        Objects.requireNonNull(id, "Freigabe-ID darf nicht null sein.");
        Objects.requireNonNull(status, "Freigabe-Status darf nicht null sein.");
        runId = runId == null ? "" : runId;
        toolName = toolName == null ? "" : toolName;
        argumentHash = argumentHash == null ? "" : argumentHash;
        argumentSummary = argumentSummary == null ? "" : argumentSummary;
        taintSources = taintSources == null ? List.of() : List.copyOf(taintSources);
    }

    public static ToolApprovalRequest pending(String id, String runId, String toolName, String argumentHash,
                                              String argumentSummary, List<TaintSource> taintSources,
                                              Instant createdAt, Instant expiresAt) {
        return new ToolApprovalRequest(id, runId, toolName, argumentHash, argumentSummary, taintSources,
                ToolApprovalStatus.PENDING, createdAt, expiresAt, null, null, null);
    }
}
