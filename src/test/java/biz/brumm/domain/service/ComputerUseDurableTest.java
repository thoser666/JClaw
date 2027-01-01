package biz.brumm.domain.service;

import biz.brumm.domain.model.ComputerUseCommand;
import biz.brumm.domain.model.ComputerUseSession;
import biz.brumm.domain.port.out.ComputerUsePort;
import biz.brumm.infrastructure.adapter.out.persistence.H2ComputerUseJournal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Prüft dauerhafte Computer-Use-Sessions, Befehle und Ergebnisse ueber einen
 * Neustart hinweg (P4-44).
 */
@SpringBootTest
@Transactional
class ComputerUseDurableTest {

    @Autowired
    private H2ComputerUseJournal journal;

    @Test
    void sessionCommandsAndResultsSurviveRestart() {
        ComputerUsePort port = mock(ComputerUsePort.class);
        ComputerUseService beforeRestart = new ComputerUseService(port, journal);
        ComputerUseSession session = beforeRestart.createSession("ctx-durable");
        ComputerUseCommand first = beforeRestart.click(session.id(), 100, 200);
        ComputerUseCommand second = beforeRestart.type(session.id(), "Hallo");
        ComputerUseCommand poppedFirst = beforeRestart.popCommand(session.id());
        assertThat(poppedFirst.id()).isEqualTo(first.id());
        beforeRestart.withActor(session.id(), "agent");

        ComputerUseService afterRestart = new ComputerUseService(port, journal);
        assertThat(afterRestart.getSession(session.id())).isNotNull();
        assertThat(afterRestart.getSession(session.id()).currentActor()).isEqualTo("agent");
        assertThat(afterRestart.pendingCommands(session.id()))
                .extracting(ComputerUseCommand::id)
                .containsExactly(second.id());

        // Ergebnis fuer den vor dem Neustart abgeholten Befehl wird akzeptiert.
        ComputerUseCommand completedFirst = afterRestart.receiveResult(
                first.id(), ComputerUseCommand.Status.COMPLETED, "clicked");
        assertThat(completedFirst.status()).isEqualTo(ComputerUseCommand.Status.COMPLETED);

        ComputerUseCommand poppedSecond = afterRestart.popCommand(session.id());
        assertThat(poppedSecond.id()).isEqualTo(second.id());
        assertThat(poppedSecond.text()).isEqualTo("Hallo");
        afterRestart.receiveResult(second.id(), ComputerUseCommand.Status.COMPLETED, "typed");
        afterRestart.complete(session.id());

        ComputerUseService afterSecondRestart = new ComputerUseService(port, journal);
        assertThat(afterSecondRestart.getSession(session.id()).state())
                .isEqualTo(ComputerUseSession.State.COMPLETED);
        assertThat(afterSecondRestart.getCommand(first.id()).result()).isEqualTo("clicked");
        assertThat(afterSecondRestart.getCommand(second.id()).result()).isEqualTo("typed");
        assertThat(afterSecondRestart.pendingCommands(session.id())).isEmpty();
    }

    @Test
    void expiredLeaseIsRequeuedAfterRestart() {
        ComputerUsePort port = mock(ComputerUsePort.class);
        Instant start = Instant.parse("2027-01-01T10:00:00Z");
        ComputerUseService beforeRestart = new ComputerUseService(port, journal,
                Clock.fixed(start, ZoneOffset.UTC), Duration.ofSeconds(30));
        ComputerUseSession session = beforeRestart.createSession("ctx-lease");
        ComputerUseCommand first = beforeRestart.click(session.id(), 10, 20);
        beforeRestart.popCommand(session.id());

        ComputerUseService afterRestart = new ComputerUseService(port, journal,
                Clock.fixed(start.plusSeconds(31), ZoneOffset.UTC), Duration.ofSeconds(30));
        assertThat(afterRestart.pendingCommands(session.id()))
                .extracting(ComputerUseCommand::id)
                .containsExactly(first.id());
        ComputerUseCommand retried = afterRestart.popCommand(session.id());
        assertThat(retried.id()).isEqualTo(first.id());
        assertThat(retried.leaseExpiresAt()).isEqualTo(start.plusSeconds(61));
    }
}
