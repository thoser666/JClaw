package biz.brumm.domain.model;

/** Status einer Operator-Freigabe fuer einen schreibenden Tool-Aufruf (Issue #61). */
public enum ToolApprovalStatus {
    PENDING,
    APPROVED,
    REJECTED,
    EXPIRED,
    USED
}
