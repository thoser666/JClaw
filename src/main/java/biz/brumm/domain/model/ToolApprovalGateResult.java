package biz.brumm.domain.model;

/**
 * Ergebnis der Taint-Freigabepruefung vor einem Tool-Aufruf (Issue #61).
 *
 * @param allowed      true, wenn das Tool ausgefuehrt werden darf
 * @param approvalId   ID der verbrauchten Freigabe oder der neuen Anfrage (bei Blockade)
 * @param runId        Lauf, an den die Freigabe gebunden ist
 * @param toolName     aufgerufenes Tool
 * @param argumentHash SHA-256-Hash der Argumente
 * @param message      Meldung fuer das Modell, wenn der Aufruf blockiert ist
 */
public record ToolApprovalGateResult(boolean allowed, String approvalId, String runId, String toolName,
                                     String argumentHash, String message) {

    public static ToolApprovalGateResult notRequired() {
        return new ToolApprovalGateResult(true, null, null, null, null, null);
    }

    public static ToolApprovalGateResult allowedByApproval(String approvalId, String runId, String toolName,
                                                           String argumentHash) {
        return new ToolApprovalGateResult(true, approvalId, runId, toolName, argumentHash, null);
    }

    public static ToolApprovalGateResult blocked(String approvalId, String runId, String toolName,
                                                 String argumentHash, String message) {
        return new ToolApprovalGateResult(false, approvalId, runId, toolName, argumentHash, message);
    }

    /** true, wenn eine vorhandene Operator-Freigabe genau diesen Aufruf freigeschaltet hat. */
    public boolean usedApproval() {
        return allowed && approvalId != null;
    }
}
