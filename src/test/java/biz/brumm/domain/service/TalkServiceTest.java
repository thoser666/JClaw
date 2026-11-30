package biz.brumm.domain.service;

import biz.brumm.domain.model.TalkSession;
import biz.brumm.domain.port.out.TalkPort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TalkServiceTest {

    private TalkPort port() {
        return new TalkPort() {
            private final java.util.Map<String, TalkSession> m = new java.util.LinkedHashMap<>();

            @Override
            public TalkSession getSession(String sessionId) {
                return m.get(sessionId);
            }

            @Override
            public void putSession(String sessionId, TalkSession session) {
                m.put(sessionId, session);
            }

            @Override
            public void removeSession(String sessionId) {
                m.remove(sessionId);
            }

            @Override
            public List<String> sessionIds() {
                return List.copyOf(m.keySet());
            }

            @Override
            public int size() {
                return m.size();
            }
        };
    }

    @Test
    void createSessionSetsIdleAndPrompt() {
        TalkService service = new TalkService(port());
        TalkSession session = service.createSession("ctx-1");
        assertThat(session.state()).isEqualTo(TalkSession.State.IDLE);
        assertThat(session.currentTurn()).isNull();
        assertThat(session.micPermission()).isEqualTo(TalkSession.MicPermission.PROMPT);
        assertThat(session.interruptionCount()).isEqualTo(0);
        assertThat(session.contextId()).isEqualTo("ctx-1");
        assertThat(service.size()).isEqualTo(1);
    }

    @Test
    void setMicPermissionUpdatesSession() {
        TalkService service = new TalkService(port());
        TalkSession session = service.createSession("ctx-1");
        TalkSession updated = service.setMicPermission(session.id(),
                TalkSession.MicPermission.GRANTED);
        assertThat(updated.micPermission()).isEqualTo(TalkSession.MicPermission.GRANTED);
        assertThat(service.getSession(session.id()).micPermission())
                .isEqualTo(TalkSession.MicPermission.GRANTED);
    }

    @Test
    void setMicPermissionFailsOnUnknownSession() {
        TalkService service = new TalkService(port());
        assertThatThrownBy(() -> service.setMicPermission("nope",
                TalkSession.MicPermission.GRANTED))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nicht gefunden");
    }

    @Test
    void takeTurnSwitchesSpeaker() {
        TalkService service = new TalkService(port());
        TalkSession session = service.createSession("ctx-1");
        TalkSession updated = service.takeTurn(session.id(), "agent");
        assertThat(updated.currentTurn()).isEqualTo("agent");
        assertThat(updated.state()).isEqualTo(TalkSession.State.IDLE);
    }

    @Test
    void takeTurnFailsOnEndedSession() {
        TalkService service = new TalkService(port());
        TalkSession session = service.createSession("ctx-1");
        service.endSession(session.id());
        assertThatThrownBy(() -> service.takeTurn(session.id(), "user"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bereits beendet");
    }

    @Test
    void interruptAndRecover() {
        TalkService service = new TalkService(port());
        TalkSession session = service.createSession("ctx-1");
        service.takeTurn(session.id(), "agent");

        TalkSession interrupted = service.interrupt(session.id());
        assertThat(interrupted.state()).isEqualTo(TalkSession.State.INTERRUPTED);
        assertThat(interrupted.interruptionCount()).isEqualTo(1);

        TalkSession recovered = service.recover(session.id());
        assertThat(recovered.state()).isEqualTo(TalkSession.State.LISTENING);
        assertThat(recovered.currentTurn()).isEqualTo("user");
        assertThat(recovered.interruptionCount()).isEqualTo(1);
    }

    @Test
    void recoverFailsOnNotInterruptedSession() {
        TalkService service = new TalkService(port());
        TalkSession session = service.createSession("ctx-1");
        assertThatThrownBy(() -> service.recover(session.id()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("nicht unterbrochen");
    }

    @Test
    void endSessionTransitionsToEnded() {
        TalkService service = new TalkService(port());
        TalkSession session = service.createSession("ctx-1");
        TalkSession ended = service.endSession(session.id());
        assertThat(ended.state()).isEqualTo(TalkSession.State.ENDED);
        assertThat(ended.endedAt()).isNotNull();
        assertThat(service.getSession(session.id()).state()).isEqualTo(TalkSession.State.ENDED);
    }

    @Test
    void endSessionFailsOnUnknownSession() {
        TalkService service = new TalkService(port());
        assertThatThrownBy(() -> service.endSession("nope"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void listSessionsReturnsAll() {
        TalkService service = new TalkService(port());
        service.createSession("ctx-1");
        service.createSession("ctx-2");
        assertThat(service.listSessions()).hasSize(2);
    }
}