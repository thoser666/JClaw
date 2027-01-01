package biz.brumm.domain.service;

import biz.brumm.domain.model.ComputerUseCommand;
import biz.brumm.domain.model.ComputerUseSession;
import biz.brumm.domain.model.Screenshot;
import biz.brumm.domain.port.out.ComputerUsePort;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ComputerUseServiceTest {

    private ComputerUsePort port() {
        ComputerUsePort port = mock(ComputerUsePort.class);
        when(port.screenshot(anyString())).thenAnswer(inv -> {
            String sid = inv.getArgument(0);
            return new Screenshot("sh1", sid,
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
                    1920, 1080, "png", Instant.now());
        });
        return port;
    }

    @Test
    void createSessionSetsIdle() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("ctx-1");
        assertThat(session.state()).isEqualTo(ComputerUseSession.State.IDLE);
        assertThat(session.contextId()).isEqualTo("ctx-1");
        assertThat(session.currentActor()).isNull();
        assertThat(service.size()).isEqualTo(1);
    }

    @Test
    void takeScreenshotDelegatesToPort() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        Screenshot screenshot = service.takeScreenshot(session.id());
        assertThat(screenshot.sessionId()).isEqualTo(session.id());
        assertThat(screenshot.width()).isEqualTo(1920);
        assertThat(service.getLatestScreenshot(session.id())).isEqualTo(screenshot);
    }

    @Test
    void clickCreatesPendingCommand() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        ComputerUseCommand cmd = service.click(session.id(), 500, 300);
        assertThat(cmd.action()).isEqualTo("click");
        assertThat(cmd.x()).isEqualTo(500);
        assertThat(cmd.y()).isEqualTo(300);
        assertThat(cmd.status()).isEqualTo(ComputerUseCommand.Status.PENDING);
        assertThat(service.pendingCommands(session.id())).hasSize(1);
    }

    @Test
    void typeCreatesCommand() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        ComputerUseCommand cmd = service.type(session.id(), "Hallo Welt");
        assertThat(cmd.action()).isEqualTo("type");
        assertThat(cmd.text()).isEqualTo("Hallo Welt");
    }

    @Test
    void typeRejectsEmptyText() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        assertThatThrownBy(() -> service.type(session.id(), ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Text darf nicht leer sein");
        assertThatThrownBy(() -> service.type(session.id(), "   "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hotkeyCreatesCommand() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        ComputerUseCommand cmd = service.hotkey(session.id(), "ctrl+c");
        assertThat(cmd.action()).isEqualTo("hotkey");
        assertThat(cmd.text()).isEqualTo("ctrl+c");
    }

    @Test
    void hotkeyRejectsEmptyKeys() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        assertThatThrownBy(() -> service.hotkey(session.id(), ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void scrollCreatesCommand() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        ComputerUseCommand cmd = service.scroll(session.id(), 100, 200, 0, -3);
        assertThat(cmd.action()).isEqualTo("scroll");
        assertThat(cmd.x()).isEqualTo(100);
        assertThat(cmd.y()).isEqualTo(200);
        assertThat(cmd.scrollX()).isEqualTo(0);
        assertThat(cmd.scrollY()).isEqualTo(-3);
    }

    @Test
    void popCommandReturnsNextPending() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        service.click(session.id(), 1, 2);
        service.type(session.id(), "text");
        ComputerUseCommand popped = service.popCommand(session.id());
        assertThat(popped.status()).isEqualTo(ComputerUseCommand.Status.SENT);
        assertThat(service.pendingCommands(session.id())).hasSize(1);
    }

    @Test
    void popCommandReturnsNullWhenEmpty() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        assertThat(service.popCommand(session.id())).isNull();
    }

    @Test
    void receiveResultUpdatesCommand() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        ComputerUseCommand cmd = service.click(session.id(), 1, 2);
        ComputerUseCommand result = service.receiveResult(cmd.id(),
                ComputerUseCommand.Status.COMPLETED, "clicked");
        assertThat(result.status()).isEqualTo(ComputerUseCommand.Status.COMPLETED);
        assertThat(result.result()).isEqualTo("clicked");
    }

    @Test
    void receiveResultAfterPopCompletesCommand() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        service.click(session.id(), 1, 2);
        ComputerUseCommand popped = service.popCommand(session.id());
        assertThat(popped.status()).isEqualTo(ComputerUseCommand.Status.SENT);
        assertThat(service.pendingCommands(session.id())).isEmpty();

        // Ergebnis muss auch nach dem Abholen (Befehl nicht mehr in der Queue) zuordenbar sein.
        ComputerUseCommand completed = service.receiveResult(popped.id(),
                ComputerUseCommand.Status.COMPLETED, "clicked");

        assertThat(completed.status()).isEqualTo(ComputerUseCommand.Status.COMPLETED);
        assertThat(completed.result()).isEqualTo("clicked");
    }

    @Test
    void receiveResultFailsOnUnknownCommand() {
        ComputerUseService service = new ComputerUseService(port());
        assertThatThrownBy(() -> service.receiveResult("nope",
                ComputerUseCommand.Status.COMPLETED, "ok"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nicht gefunden");
    }

    @Test
    void clickFailsOnUnknownSession() {
        ComputerUseService service = new ComputerUseService(port());
        assertThatThrownBy(() -> service.click("nope", 1, 2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nicht gefunden");
    }

    @Test
    void interruptAndRecover() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        service.withActor(session.id(), "agent");

        ComputerUseSession interrupted = service.interrupt(session.id());
        assertThat(interrupted.state()).isEqualTo(ComputerUseSession.State.INTERRUPTED);

        ComputerUseSession recovered = service.recover(session.id());
        assertThat(recovered.state()).isEqualTo(ComputerUseSession.State.IDLE);
        assertThat(recovered.currentActor()).isEqualTo("user");
    }

    @Test
    void recoverFailsOnNotInterruptedSession() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        assertThatThrownBy(() -> service.recover(session.id()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("nicht unterbrochen");
    }

    @Test
    void completeAndFail() {
        ComputerUseService service = new ComputerUseService(port());
        ComputerUseSession session = service.createSession("s1");
        ComputerUseSession completed = service.complete(session.id());
        assertThat(completed.state()).isEqualTo(ComputerUseSession.State.COMPLETED);
        assertThat(completed.endedAt()).isNotNull();

        ComputerUseSession session2 = service.createSession("s2");
        ComputerUseSession failed = service.fail(session2.id());
        assertThat(failed.state()).isEqualTo(ComputerUseSession.State.FAILED);
    }

    @Test
    void expiredLeaseRequeuesCommandInOrder() {
        Instant start = Instant.parse("2027-01-01T10:00:00Z");
        MutableClock clock = new MutableClock(start);
        ComputerUseService service = new ComputerUseService(
                port(), null, clock, Duration.ofSeconds(30));
        ComputerUseSession session = service.createSession("ctx-lease");
        ComputerUseCommand first = service.click(session.id(), 1, 2);
        ComputerUseCommand second = service.type(session.id(), "Hallo");

        ComputerUseCommand popped = service.popCommand(session.id());
        assertThat(popped.id()).isEqualTo(first.id());
        assertThat(popped.leaseExpiresAt()).isEqualTo(start.plusSeconds(30));

        clock.advance(Duration.ofSeconds(30));
        ComputerUseCommand retried = service.popCommand(session.id());

        assertThat(retried.id()).isEqualTo(first.id());
        assertThat(retried.status()).isEqualTo(ComputerUseCommand.Status.SENT);
        assertThat(retried.leaseExpiresAt()).isEqualTo(start.plusSeconds(60));
        assertThat(service.pendingCommands(session.id()))
                .extracting(ComputerUseCommand::id)
                .containsExactly(second.id());
    }

    @Test
    void listSessionsReturnsAll() {
        ComputerUseService service = new ComputerUseService(port());
        service.createSession("ctx-1");
        service.createSession("ctx-2");
        assertThat(service.listSessions()).hasSize(2);
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
