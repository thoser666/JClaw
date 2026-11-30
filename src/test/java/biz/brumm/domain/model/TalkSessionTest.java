package biz.brumm.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TalkSessionTest {

    @Test
    void defaultsAndValues() {
        Instant now = Instant.now();
        TalkSession session = new TalkSession("t1", "c1",
                TalkSession.State.LISTENING, "user",
                TalkSession.MicPermission.GRANTED, 2, now, null);
        assertThat(session.id()).isEqualTo("t1");
        assertThat(session.contextId()).isEqualTo("c1");
        assertThat(session.state()).isEqualTo(TalkSession.State.LISTENING);
        assertThat(session.currentTurn()).isEqualTo("user");
        assertThat(session.micPermission()).isEqualTo(TalkSession.MicPermission.GRANTED);
        assertThat(session.interruptionCount()).isEqualTo(2);
        assertThat(session.createdAt()).isEqualTo(now);
        assertThat(session.endedAt()).isNull();
    }

    @Test
    void withTurnReturnsNewSession() {
        TalkSession session = new TalkSession("t1", null, TalkSession.State.IDLE, null,
                TalkSession.MicPermission.PROMPT, 0, Instant.now(), null);
        TalkSession updated = session.withTurn("agent");
        assertThat(updated.currentTurn()).isEqualTo("agent");
        assertThat(updated.state()).isEqualTo(TalkSession.State.IDLE);
        assertThat(session.currentTurn()).isNull(); // Original unverändert
    }

    @Test
    void withInterruptionIncrementsCount() {
        TalkSession session = new TalkSession("t1", null, TalkSession.State.SPEAKING, "agent",
                TalkSession.MicPermission.GRANTED, 0, Instant.now(), null);
        TalkSession updated = session.withInterruption();
        assertThat(updated.state()).isEqualTo(TalkSession.State.INTERRUPTED);
        assertThat(updated.interruptionCount()).isEqualTo(1);
        assertThat(session.interruptionCount()).isEqualTo(0); // Original unverändert
    }

    @Test
    void withEndedSetsEndedAt() {
        TalkSession session = new TalkSession("t1", null, TalkSession.State.SPEAKING, "user",
                TalkSession.MicPermission.GRANTED, 0, Instant.now(), null);
        TalkSession updated = session.withEnded();
        assertThat(updated.state()).isEqualTo(TalkSession.State.ENDED);
        assertThat(updated.currentTurn()).isNull();
        assertThat(updated.endedAt()).isNotNull();
    }
}