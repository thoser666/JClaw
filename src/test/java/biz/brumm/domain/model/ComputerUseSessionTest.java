package biz.brumm.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ComputerUseSessionTest {

    @Test
    void defaultsAndValues() {
        Instant now = Instant.now();
        ComputerUseSession session = new ComputerUseSession("s1", "ctx-1",
                ComputerUseSession.State.RUNNING, "agent",
                1920, 1080, now, null);
        assertThat(session.id()).isEqualTo("s1");
        assertThat(session.contextId()).isEqualTo("ctx-1");
        assertThat(session.state()).isEqualTo(ComputerUseSession.State.RUNNING);
        assertThat(session.currentActor()).isEqualTo("agent");
        assertThat(session.screenWidth()).isEqualTo(1920);
        assertThat(session.screenHeight()).isEqualTo(1080);
        assertThat(session.createdAt()).isEqualTo(now);
        assertThat(session.endedAt()).isNull();
    }

    @Test
    void defaults() {
        ComputerUseSession session = new ComputerUseSession("s1", null,
                null, null, null, null, null, null);
        assertThat(session.state()).isEqualTo(ComputerUseSession.State.IDLE);
        assertThat(session.createdAt()).isNotNull();
        assertThat(session.screenWidth()).isNull();
        assertThat(session.screenHeight()).isNull();
    }

    @Test
    void withActorReturnsNewSession() {
        ComputerUseSession session = new ComputerUseSession("s1", null,
                ComputerUseSession.State.IDLE, null, null, null, Instant.now(), null);
        ComputerUseSession updated = session.withActor("agent");
        assertThat(updated.currentActor()).isEqualTo("agent");
        assertThat(updated.state()).isEqualTo(ComputerUseSession.State.IDLE);
        assertThat(session.currentActor()).isNull(); // Original unverändert
    }

    @Test
    void withInterruptionSetsInterrupted() {
        ComputerUseSession session = new ComputerUseSession("s1", null,
                ComputerUseSession.State.RUNNING, "agent", null, null,
                Instant.now(), null);
        ComputerUseSession updated = session.withInterruption();
        assertThat(updated.state()).isEqualTo(ComputerUseSession.State.INTERRUPTED);
        assertThat(session.state()).isEqualTo(ComputerUseSession.State.RUNNING);
    }

    @Test
    void withCompletedSetsEndedAt() {
        ComputerUseSession session = new ComputerUseSession("s1", null,
                ComputerUseSession.State.RUNNING, "user", null, null,
                Instant.now(), null);
        ComputerUseSession updated = session.withCompleted();
        assertThat(updated.state()).isEqualTo(ComputerUseSession.State.COMPLETED);
        assertThat(updated.currentActor()).isNull();
        assertThat(updated.endedAt()).isNotNull();
    }

    @Test
    void rejectsEmptyId() {
        assertThrows(IllegalArgumentException.class,
                () -> new ComputerUseSession("", null, null, null, null, null, null, null));
    }
}
