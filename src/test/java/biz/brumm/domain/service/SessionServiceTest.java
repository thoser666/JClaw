package biz.brumm.domain.service;

import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.SessionProperties;
import biz.brumm.domain.model.Session;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.port.out.ConversationStore;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import biz.brumm.domain.port.out.SessionStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SessionServiceTest {

    @Mock
    private SessionStore sessionStore;

    @Mock
    private ConversationStore conversationStore;

    @Mock
    private GoalService goalService;

    private SessionService service;

    private final PluginHookDispatcher pluginHooks = PluginHookDispatcher.noop();

    @BeforeEach
    void setUp() {
        service = new SessionService(sessionStore, conversationStore,
                new SessionProperties("none", 4, 60), guardDisabled(), pluginHooks, goalService);
    }

    @Test
    void recordUsageAddsTheTurnToTheSessionTotals() {
        Instant now = Instant.parse("2026-12-13T10:00:00Z");
        Session session = new Session("s1", "Test", now, now, now, 100, 40);
        when(sessionStore.findById("s1")).thenReturn(Optional.of(session));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.recordUsage("s1", new TokenUsage(25, 10));

        ArgumentCaptor<Session> saved = ArgumentCaptor.forClass(Session.class);
        verify(sessionStore).save(saved.capture());
        assertThat(saved.getValue().promptTokens()).isEqualTo(125);
        assertThat(saved.getValue().completionTokens()).isEqualTo(50);
        assertThat(saved.getValue().usage()).isEqualTo(new TokenUsage(125, 50));
    }

    @Test
    void recordUsageIgnoresAnUnknownSession() {
        when(sessionStore.findById("weg")).thenReturn(Optional.empty());

        service.recordUsage("weg", new TokenUsage(25, 10));

        verify(sessionStore, never()).save(any());
    }

    @Test
    void recordUsageIgnoresAnEmptyMeasurement() {
        service.recordUsage("s1", TokenUsage.NONE);
        service.recordUsage(null, new TokenUsage(1, 1));

        verify(sessionStore, never()).findById(any());
        verify(sessionStore, never()).save(any());
    }

    @Test
    void touchSessionKeepsTheTokenTotals() {
        Instant now = Instant.parse("2026-12-13T10:00:00Z");
        Session session = new Session("s1", "Test", now, now, now, 300, 120);
        when(sessionStore.findById("s1")).thenReturn(Optional.of(session));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Session touched = service.touchSession("s1", "Neue Frage");

        assertThat(touched.promptTokens()).isEqualTo(300);
        assertThat(touched.completionTokens()).isEqualTo(120);
    }

    @Test
    void updateSessionGroupKeepsTheTokenTotals() {
        Instant now = Instant.parse("2026-12-13T10:00:00Z");
        Session session = new Session("s1", "Test", now, now, now, 7, 3);
        when(sessionStore.findById("s1")).thenReturn(Optional.of(session));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Session updated = service.updateSessionGroup("s1", "work");

        assertThat(updated.group()).isEqualTo("work");
        assertThat(updated.promptTokens()).isEqualTo(7);
        assertThat(updated.completionTokens()).isEqualTo(3);
    }

    private static CredentialLeakGuard guardDisabled() {
        return new CredentialLeakGuard(new GuardrailProperties(false, List.of(), List.of()), null);
    }

    private static CredentialLeakGuard guardWithSecrets(List<String> secrets) {
        return new CredentialLeakGuard(new GuardrailProperties(true, secrets, List.of()), null);
    }

    @Test
    void findSessionReturnsEmptyForNull() {
        assertThat(service.findSession(null)).isEmpty();
    }

    @Test
    void findSessionReturnsEmptyForBlank() {
        assertThat(service.findSession("  ")).isEmpty();
    }

    @Test
    void findSessionDelegatesToStore() {
        Session session = new Session("s1", null, Instant.now(), Instant.now(), Instant.now());
        when(sessionStore.findById("s1")).thenReturn(Optional.of(session));

        assertThat(service.findSession("s1")).contains(session);
    }

    @Test
    void createSessionSavesNewSession() {
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Session created = service.createSession("new-id");

        assertThat(created.sessionId()).isEqualTo("new-id");
        assertThat(created.displayName()).isNull();
        verify(sessionStore).save(any());
    }

    @Test
    void touchSessionSetsDisplayNameFromPrompt() {
        Session existing = new Session("s1", null, Instant.now(), Instant.now(), Instant.now());
        when(sessionStore.findById("s1")).thenReturn(Optional.of(existing));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Session touched = service.touchSession("s1", "Hallo Welt");

        assertThat(touched.displayName()).isEqualTo("Hallo Welt");
    }

    @Test
    void touchSessionTruncatesLongDisplayName() {
        Session existing = new Session("s1", null, Instant.now(), Instant.now(), Instant.now());
        when(sessionStore.findById("s1")).thenReturn(Optional.of(existing));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        String longPrompt = "A".repeat(100);
        Session touched = service.touchSession("s1", longPrompt);

        assertThat(touched.displayName()).hasSize(60);
    }

    @Test
    void touchSessionDoesNotOverwriteExistingDisplayName() {
        Session existing = new Session("s1", "Existing Title", Instant.now(), Instant.now(), Instant.now());
        when(sessionStore.findById("s1")).thenReturn(Optional.of(existing));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Session touched = service.touchSession("s1", "New Title");

        assertThat(touched.displayName()).isEqualTo("Existing Title");
    }

    @Test
    void touchSessionCreatesSessionIfNotFound() {
        when(sessionStore.findById("missing")).thenReturn(Optional.empty());
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Session touched = service.touchSession("missing", "prompt");

        assertThat(touched.sessionId()).isEqualTo("missing");
    }

    @Test
    void shouldResetReturnsFalseForNoneMode() {
        Session session = new Session("s1", null, Instant.now(), Instant.now(), Instant.now());
        assertThat(service.shouldReset(session)).isFalse();
    }

    @Test
    void shouldResetReturnsFalseForDailyWhenSameDay() {
        SessionService dailyService = new SessionService(sessionStore, conversationStore,
                new SessionProperties("daily", 4, 60), guardDisabled(), pluginHooks, goalService);
        Session session = new Session("s1", null, Instant.now(), Instant.now(), Instant.now());

        assertThat(dailyService.shouldReset(session)).isFalse();
    }

    @Test
    void shouldResetReturnsTrueForDailyWhenOlderThanBoundary() {
        SessionService dailyService = new SessionService(sessionStore, conversationStore,
                new SessionProperties("daily", 0, 60), guardDisabled(), pluginHooks, goalService);
        Instant twoDaysAgo = Instant.now().minus(2, ChronoUnit.DAYS);
        Session session = new Session("s1", null, twoDaysAgo, twoDaysAgo, twoDaysAgo);

        assertThat(dailyService.shouldReset(session)).isTrue();
    }

    @Test
    void shouldResetReturnsTrueForIdleWhenExpired() {
        SessionService idleService = new SessionService(sessionStore, conversationStore,
                new SessionProperties("idle", 4, 1), guardDisabled(), pluginHooks, goalService);
        Instant twoMinutesAgo = Instant.now().minus(2, ChronoUnit.MINUTES);
        Session session = new Session("s1", null, Instant.now(), twoMinutesAgo, twoMinutesAgo);

        assertThat(idleService.shouldReset(session)).isTrue();
    }

    @Test
    void shouldResetReturnsFalseForIdleWhenNotExpired() {
        SessionService idleService = new SessionService(sessionStore, conversationStore,
                new SessionProperties("idle", 4, 60), guardDisabled(), pluginHooks, goalService);
        Session session = new Session("s1", null, Instant.now(), Instant.now(), Instant.now());

        assertThat(idleService.shouldReset(session)).isFalse();
    }

    @Test
    void listSessionsDelegatesToStore() {
        when(sessionStore.findAll()).thenReturn(List.of());
        assertThat(service.listSessions()).isEmpty();
    }

    @Test
    void deleteSessionDeletesBothMetadataAndMessages() {
        service.deleteSession("s1");

        verify(sessionStore).deleteById("s1");
        verify(conversationStore).deleteByContextId("s1");
    }

    @Test
    void createSessionClearsStaleGoal() {
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.createSession("new-id");

        verify(goalService).clearGoal("new-id");
    }

    @Test
    void deleteSessionClearsGoal() {
        service.deleteSession("s1");

        verify(goalService).clearGoal("s1");
    }

    @Test
    void clearSessionGoalDeletesGoal() {
        service.clearSessionGoal("s1");

        verify(goalService).clearGoal("s1");
    }

    @Test
    void clearSessionGoalIgnoresBlankSessionId() {
        service.clearSessionGoal("  ");

        verify(goalService, never()).clearGoal(any());
    }

    @Test
    void touchSessionRedactsKnownSecretFromDisplayName() {
        SessionService guarded = new SessionService(sessionStore, conversationStore,
                new SessionProperties("none", 4, 60), guardWithSecrets(List.of("TOPSECRET")), pluginHooks, goalService);
        Session existing = new Session("s1", null, Instant.now(), Instant.now(), Instant.now());
        when(sessionStore.findById("s1")).thenReturn(Optional.of(existing));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Session touched = guarded.touchSession("s1", "Projekt TOPSECRET Status");

        assertThat(touched.displayName()).isEqualTo("Projekt [REDACTED] Status");
    }

    @Test
    void listSessionsRedactsKnownSecretFromExistingDisplayName() {
        SessionService guarded = new SessionService(sessionStore, conversationStore,
                new SessionProperties("none", 4, 60), guardWithSecrets(List.of("TOPSECRET")), pluginHooks, goalService);
        Session existing = new Session("s1", "TOPSECRET ist geheim", Instant.now(), Instant.now(), Instant.now());
        when(sessionStore.findAll()).thenReturn(List.of(existing));

        List<Session> sessions = guarded.listSessions();

        assertThat(sessions.get(0).displayName()).isEqualTo("[REDACTED] ist geheim");
    }
}
