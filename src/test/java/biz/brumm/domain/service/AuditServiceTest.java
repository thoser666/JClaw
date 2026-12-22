package biz.brumm.domain.service;

import biz.brumm.config.AuditProperties;
import biz.brumm.config.GuardrailProperties;
import biz.brumm.domain.model.AuditAnchor;
import biz.brumm.domain.model.AuditDraft;
import biz.brumm.domain.model.AuditEvent;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.AuditPage;
import biz.brumm.domain.model.AuditQuery;
import biz.brumm.domain.model.AuditVerification;
import biz.brumm.domain.port.out.AuditLedger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AuditServiceTest {

    private AuditLedger ledger;

    @BeforeEach
    void setUp() {
        ledger = mock(AuditLedger.class);
    }

    private AuditService service(boolean enabled, int retentionDays) {
        CredentialLeakGuard leakGuard = new CredentialLeakGuard(
                new GuardrailProperties(true, List.of("TOPSECRET"), List.of()), null);
        return new AuditService(ledger, new AuditProperties(enabled, retentionDays), leakGuard);
    }

    private static AuditEvent event(long sequence, String hash) {
        return new AuditEvent(sequence, Instant.parse("2026-12-01T10:00:00Z"), "system", null,
                "tool.call", "t", AuditOutcome.ALLOWED, Map.of(), AuditAnchor.genesis().lastHash(), hash);
    }

    @Test
    void disabledAuditDoesNotWrite() {
        AuditService service = service(false, 0);

        service.record(AuditEventTypes.TOOL_CALL, AuditOutcome.ALLOWED, "system", null, "t", Map.of());
        service.recordBestEffort(AuditEventTypes.TOOL_CALL, AuditOutcome.BLOCKED, "t", Map.of());

        verifyNoInteractions(ledger);
        assertThat(service.isEnabled()).isFalse();
        assertThat(service.pruneExpired()).isZero();
    }

    @Test
    void recordRedactsSecretsAndDropsForbiddenMetadata() {
        AuditService service = service(true, 0);
        when(ledger.append(any())).thenAnswer(invocation -> event(1, "a".repeat(64)));

        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("note", "Wert mit TOPSECRET Ende");
        metadata.put("prompt", "vollstaendiger Prompt");
        metadata.put("token", "roher-token");
        metadata.put("content", "Nachricht");
        metadata.put("bad key!", "ignoriert");
        metadata.put("nullValue", null);
        service.record("custom.event", AuditOutcome.BLOCKED, "user TOPSECRET", "session TOPSECRET",
                "ziel TOPSECRET", metadata);

        ArgumentCaptor<AuditDraft> captor = ArgumentCaptor.forClass(AuditDraft.class);
        verify(ledger).append(captor.capture());
        AuditDraft draft = captor.getValue();
        assertThat(draft.eventType()).isEqualTo("custom.event");
        assertThat(draft.outcome()).isEqualTo(AuditOutcome.BLOCKED);
        assertThat(draft.actor()).isEqualTo("user [REDACTED]");
        assertThat(draft.sessionId()).isEqualTo("session [REDACTED]");
        assertThat(draft.target()).isEqualTo("ziel [REDACTED]");
        assertThat(draft.metadata()).containsOnlyKeys("note");
        assertThat(draft.metadata().get("note")).isEqualTo("Wert mit [REDACTED] Ende");
        assertThat(draft.toString()).doesNotContain("TOPSECRET");
        assertThat(draft.timestamp().getNano() % 1000).isZero();
    }

    @Test
    void recordTruncatesLongFields() {
        AuditService service = service(true, 0);
        when(ledger.append(any())).thenAnswer(invocation -> event(1, "a".repeat(64)));

        service.record("e".repeat(150), null, "a".repeat(400), "s".repeat(400), "t".repeat(700),
                Map.of("note", "x".repeat(300)));

        ArgumentCaptor<AuditDraft> captor = ArgumentCaptor.forClass(AuditDraft.class);
        verify(ledger).append(captor.capture());
        AuditDraft draft = captor.getValue();
        assertThat(draft.eventType()).hasSize(AuditService.MAX_EVENT_TYPE_LENGTH);
        assertThat(draft.actor()).hasSize(AuditService.MAX_ACTOR_LENGTH);
        assertThat(draft.sessionId()).hasSize(AuditService.MAX_SESSION_LENGTH);
        assertThat(draft.target()).hasSize(AuditService.MAX_TARGET_LENGTH);
        assertThat(draft.metadata().get("note")).hasSize(AuditService.MAX_METADATA_VALUE_LENGTH);
        assertThat(draft.outcome()).isEqualTo(AuditOutcome.FAILED);
    }

    @Test
    void recordUsesSystemActorWhenActorIsBlankAndNormalizesTimestamp() {
        AuditService service = service(true, 0);
        when(ledger.append(any())).thenAnswer(invocation -> event(1, "a".repeat(64)));

        service.record(AuditEventTypes.TOOL_CALL, AuditOutcome.ALLOWED, "  ", null, "t", null);

        ArgumentCaptor<AuditDraft> captor = ArgumentCaptor.forClass(AuditDraft.class);
        verify(ledger).append(captor.capture());
        assertThat(captor.getValue().actor()).isEqualTo(AuditService.SYSTEM_ACTOR);
        assertThat(captor.getValue().metadata()).isEmpty();
        assertThat(captor.getValue().timestamp().getNano() % 1000).isZero();
        assertThat(captor.getValue().timestamp().truncatedTo(ChronoUnit.MICROS))
                .isEqualTo(captor.getValue().timestamp());
    }

    @Test
    void blankEventTypeIsRejectedAsWriteFailure() {
        AuditService service = service(true, 0);

        assertThatThrownBy(() -> service.record(" ", AuditOutcome.ALLOWED, "t", Map.of()))
                .isInstanceOf(AuditWriteException.class);
        verifyNoInteractions(ledger);
    }

    @Test
    void ledgerFailureThrowsAuditWriteException() {
        AuditService service = service(true, 0);
        when(ledger.append(any())).thenThrow(new IllegalStateException("db kaputt"));

        assertThatThrownBy(() -> service.record(AuditEventTypes.TOOL_CALL, AuditOutcome.ALLOWED,
                "system", null, "t", Map.of()))
                .isInstanceOf(AuditWriteException.class)
                .hasMessageContaining("db kaputt");
    }

    @Test
    void bestEffortSwallowsWriteFailure() {
        AuditService service = service(true, 0);
        when(ledger.append(any())).thenThrow(new IllegalStateException("db kaputt"));

        service.recordBestEffort(AuditEventTypes.TOOL_CALL, AuditOutcome.ALLOWED, "t", Map.of());
        service.recordBestEffort(AuditEventTypes.TOOL_CALL, AuditOutcome.ALLOWED, "system", null, "t", Map.of());

        verify(ledger, org.mockito.Mockito.times(2)).append(any());
    }

    @Test
    void pruneExpiredRemovesPrefixAndLogsRetentionEvent() {
        AuditService service = service(true, 30);
        AuditEvent first = event(1, "1".repeat(64));
        AuditEvent second = event(2, "2".repeat(64));
        when(ledger.findExpired(any(), eq(500))).thenReturn(List.of(first, second), List.of());
        when(ledger.append(any())).thenAnswer(invocation -> event(3, "3".repeat(64)));

        int removed = service.pruneExpired();

        assertThat(removed).isEqualTo(2);
        verify(ledger).pruneThrough(2, "2".repeat(64));
        ArgumentCaptor<AuditDraft> captor = ArgumentCaptor.forClass(AuditDraft.class);
        verify(ledger).append(captor.capture());
        assertThat(captor.getValue().eventType()).isEqualTo(AuditEventTypes.AUDIT_RETENTION);
        assertThat(captor.getValue().outcome()).isEqualTo(AuditOutcome.ALLOWED);
        assertThat(captor.getValue().metadata())
                .containsEntry("removed", "2")
                .containsEntry("retentionDays", "30");
    }

    @Test
    void pruneExpiredWithoutExpiredEventsDoesNothing() {
        AuditService service = service(true, 30);
        when(ledger.findExpired(any(), anyInt())).thenReturn(List.of());

        assertThat(service.pruneExpired()).isZero();
        verify(ledger, never()).pruneThrough(org.mockito.ArgumentMatchers.anyLong(), any());
        verify(ledger, never()).append(any());
    }

    @Test
    void retentionEventFailureDoesNotUndoPruning() {
        AuditService service = service(true, 30);
        when(ledger.findExpired(any(), eq(500))).thenReturn(List.of(event(1, "1".repeat(64))), List.of());
        when(ledger.append(any())).thenThrow(new IllegalStateException("db kaputt"));

        assertThat(service.pruneExpired()).isEqualTo(1);
        verify(ledger).pruneThrough(1, "1".repeat(64));
    }

    @Test
    void recordTriggersThrottledRetentionPrune() {
        AuditService service = service(true, 30);
        when(ledger.append(any())).thenAnswer(invocation -> event(1, "1".repeat(64)));
        when(ledger.findExpired(any(), anyInt())).thenReturn(List.of());

        service.record(AuditEventTypes.TOOL_CALL, AuditOutcome.ALLOWED, "t", Map.of());
        service.record(AuditEventTypes.TOOL_CALL, AuditOutcome.ALLOWED, "t", Map.of());

        verify(ledger, org.mockito.Mockito.times(1)).findExpired(any(), anyInt());
    }

    @Test
    void queryAndVerifyDelegateToLedger() {
        AuditService service = service(true, 0);
        AuditQuery query = AuditQuery.of(null, null, "tool.call", AuditOutcome.ALLOWED, "system", 0, 10);
        AuditPage page = new AuditPage(List.of(event(1, "1".repeat(64))), 0, 10, 1);
        when(ledger.query(query)).thenReturn(page);
        when(ledger.anchor()).thenReturn(AuditAnchor.genesis());
        when(ledger.findAllOrdered()).thenReturn(List.of());

        assertThat(service.query(query)).isSameAs(page);
        AuditVerification verification = service.verify();
        assertThat(verification.valid()).isTrue();
        assertThat(service.properties().enabled()).isTrue();
    }
}
