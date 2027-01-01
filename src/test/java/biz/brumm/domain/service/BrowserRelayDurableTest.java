package biz.brumm.domain.service;

import biz.brumm.domain.model.BrowserCommand;
import biz.brumm.domain.model.BrowserRelay;
import biz.brumm.infrastructure.adapter.out.persistence.BrowserRelayStore;
import biz.brumm.infrastructure.adapter.out.persistence.H2BrowserCommandJournal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prüft dauerhafte Browser-Befehle und -Ergebnisse ueber Neustart und Reconnect (P4-44).
 */
@SpringBootTest
@Transactional
class BrowserRelayDurableTest {

    @Autowired
    private H2BrowserCommandJournal journal;

    @Test
    void commandsAndResultsSurviveRestartAndReconnect() {
        BrowserRelayStore port = new BrowserRelayStore();
        BrowserRelayService beforeRestart = new BrowserRelayService(port, journal);
        beforeRestart.registerRelay("browser-durable-1", "ext-1");
        BrowserCommand first = beforeRestart.enqueueCommand("browser-durable-1", "openUrl", "{\"url\":\"https://a\"}");
        BrowserCommand second = beforeRestart.enqueueCommand("browser-durable-1", "readPage", "{}");
        beforeRestart.disconnect("browser-durable-1");

        BrowserRelayService afterRestart = new BrowserRelayService(port, journal);
        assertThat(afterRestart.getRelay("browser-durable-1")).isNotNull();
        assertThat(afterRestart.getRelay("browser-durable-1").status())
                .isEqualTo(BrowserRelay.Status.DISCONNECTED);
        assertThat(afterRestart.pendingCommands("browser-durable-1"))
                .extracting(BrowserCommand::id)
                .containsExactly(first.id(), second.id());

        afterRestart.registerRelay("browser-durable-1", "ext-1");
        BrowserCommand poppedFirst = afterRestart.popCommand("browser-durable-1");
        assertThat(poppedFirst.id()).isEqualTo(first.id());
        assertThat(poppedFirst.status()).isEqualTo(BrowserCommand.Status.SENT);

        // Neustart zwischen Abholen und Ergebnis: Befehl bleibt zuordenbar.
        BrowserRelayService afterSecondRestart = new BrowserRelayService(port, journal);
        BrowserCommand completed = afterSecondRestart.receiveResult(
                first.id(), BrowserCommand.Status.COMPLETED, "ok-1");
        assertThat(completed.status()).isEqualTo(BrowserCommand.Status.COMPLETED);
        assertThat(completed.result()).isEqualTo("ok-1");

        BrowserCommand poppedSecond = afterSecondRestart.popCommand("browser-durable-1");
        assertThat(poppedSecond.id()).isEqualTo(second.id());
        afterSecondRestart.receiveResult(second.id(), BrowserCommand.Status.COMPLETED, "ok-2");

        // Ergebnisse sind auch nach einem weiteren Neustart abrufbar.
        BrowserRelayService afterThirdRestart = new BrowserRelayService(port, journal);
        assertThat(afterThirdRestart.getCommand(first.id()).result()).isEqualTo("ok-1");
        assertThat(afterThirdRestart.getCommand(second.id()).result()).isEqualTo("ok-2");
        assertThat(afterThirdRestart.pendingCommandCount()).isZero();
    }

    @Test
    void expiredLeaseIsRequeuedAfterRestartAndLateResultRemovesIt() {
        BrowserRelayStore port = new BrowserRelayStore();
        Instant start = Instant.parse("2027-01-01T10:00:00Z");
        BrowserRelayService beforeRestart = new BrowserRelayService(port, journal,
                Clock.fixed(start, ZoneOffset.UTC), Duration.ofSeconds(30));
        beforeRestart.registerRelay("browser-lease-1", "ext-lease");
        BrowserCommand first = beforeRestart.enqueueCommand("browser-lease-1", "openUrl", "{}");
        BrowserCommand second = beforeRestart.enqueueCommand("browser-lease-1", "readPage", "{}");
        beforeRestart.popCommand("browser-lease-1");

        BrowserRelayService afterRestart = new BrowserRelayService(port, journal,
                Clock.fixed(start.plusSeconds(31), ZoneOffset.UTC), Duration.ofSeconds(30));
        assertThat(afterRestart.pendingCommands("browser-lease-1"))
                .extracting(BrowserCommand::id)
                .containsExactly(first.id(), second.id());

        afterRestart.receiveResult(first.id(), BrowserCommand.Status.COMPLETED, "late");
        assertThat(afterRestart.pendingCommands("browser-lease-1"))
                .extracting(BrowserCommand::id)
                .containsExactly(second.id());
        BrowserCommand next = afterRestart.popCommand("browser-lease-1");
        assertThat(next.id()).isEqualTo(second.id());
    }
}
