package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.service.AgentLoopLimitExceededException;
import biz.brumm.domain.service.AuditWriteException;
import biz.brumm.domain.service.DuplicateRunException;
import biz.brumm.domain.service.GoalOperationException;
import biz.brumm.domain.service.RunBudgetExceededException;
import biz.brumm.domain.service.SkillWorkshopException;
import biz.brumm.domain.service.ToolApprovalException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler(AuditWriteException.class)
    public ResponseEntity<Map<String, String>> handleAuditWrite(AuditWriteException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", "Audit-Ledger nicht beschreibbar: " + ex.getMessage()));
    }

    @ExceptionHandler(AgentLoopLimitExceededException.class)
    public ResponseEntity<Map<String, String>> handleAgentLoopLimit(AgentLoopLimitExceededException ex) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler(RunBudgetExceededException.class)
    public ResponseEntity<Map<String, String>> handleRunBudgetExceeded(RunBudgetExceededException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of(
                "error", ex.getMessage(),
                "budgetType", ex.kind().name(),
                "limit", String.valueOf(ex.limit()),
                "used", String.valueOf(ex.used())));
    }

    @ExceptionHandler(DuplicateRunException.class)
    public ResponseEntity<Map<String, String>> handleDuplicateRun(DuplicateRunException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "error", ex.getMessage(),
                "runId", ex.runId(),
                "status", ex.status().name()));
    }

    @ExceptionHandler(GoalOperationException.class)
    public ResponseEntity<Map<String, String>> handleGoalOperation(GoalOperationException ex) {
        HttpStatus status = ex.isNotFound() ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT;
        return ResponseEntity.status(status).body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler(ToolApprovalException.class)
    public ResponseEntity<Map<String, String>> handleToolApproval(ToolApprovalException ex) {
        HttpStatus status = ex.isNotFound() ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT;
        return ResponseEntity.status(status).body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler(SkillWorkshopException.class)
    public ResponseEntity<Map<String, String>> handleSkillWorkshop(SkillWorkshopException ex) {
        HttpStatus status = switch (ex.kind()) {
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case APPROVAL_REQUIRED -> HttpStatus.FORBIDDEN;
            case CONFLICT -> HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).body(Map.of("error", ex.getMessage()));
    }
}
