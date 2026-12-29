package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.RunBudgetKind;
import biz.brumm.domain.service.AgentLoopLimitExceededException;
import biz.brumm.domain.service.RunBudgetExceededException;
import biz.brumm.domain.service.ToolApprovalException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void handlesIllegalArgumentAsBadRequest() {
        ResponseEntity<Map<String, String>> response =
                handler.handleIllegalArgument(new IllegalArgumentException("Ungültige Eingabe"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(Map.of("error", "Ungültige Eingabe"));
    }

    @Test
    void handlesRunBudgetExceededAsTooManyRequestsWithStructuredDetails() {
        RunBudgetExceededException exception = new RunBudgetExceededException(RunBudgetKind.TOKENS, 100, 120);

        ResponseEntity<Map<String, String>> response = handler.handleRunBudgetExceeded(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getBody()).containsEntry("budgetType", "TOKENS")
                .containsEntry("limit", "100")
                .containsEntry("used", "120")
                .containsEntry("error", exception.getMessage());
    }

    @Test
    void handlesToolApprovalErrorsAsNotFoundOrConflict() {
        ResponseEntity<Map<String, String>> missing =
                handler.handleToolApproval(new ToolApprovalException("nicht gefunden", true));
        ResponseEntity<Map<String, String>> conflict =
                handler.handleToolApproval(new ToolApprovalException("abgelaufen", false));

        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getBody()).containsEntry("error", "abgelaufen");
    }

    @Test
    void handlesAgentLoopLimitAsServerError() {
        ResponseEntity<Map<String, String>> response =
                handler.handleAgentLoopLimit(new AgentLoopLimitExceededException(5));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isEqualTo(Map.of("error",
                "Der Agent hat die maximale Anzahl von 5 Iteration(en) überschritten."));
    }
}
