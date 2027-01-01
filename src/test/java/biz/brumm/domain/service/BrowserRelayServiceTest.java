package biz.brumm.domain.service;

import biz.brumm.domain.model.BrowserCommand;
import biz.brumm.domain.model.BrowserRelay;
import biz.brumm.domain.port.out.BrowserRelayPort;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BrowserRelayServiceTest {

    private BrowserRelayPort port() {
        return new BrowserRelayPort() {
            private final java.util.Map<String, BrowserRelay> m = new java.util.LinkedHashMap<>();
            private final java.util.Map<String, List<BrowserCommand>> c = new java.util.LinkedHashMap<>();

            @Override
            public void registerRelay(BrowserRelay relay) {
                m.put(relay.id(), relay);
            }

            @Override
            public BrowserRelay getRelay(String relayId) {
                return m.get(relayId);
            }

            @Override
            public List<String> relayIds() {
                return List.copyOf(m.keySet());
            }

            @Override
            public List<BrowserRelay> allRelays() {
                return new java.util.ArrayList<>(m.values());
            }

            @Override
            public void enqueueCommand(BrowserCommand command) {
                c.computeIfAbsent(command.relayId(), k -> new java.util.ArrayList<>()).add(command);
            }

            @Override
            public BrowserCommand popCommand(String relayId) {
                List<BrowserCommand> queue = c.get(relayId);
                if (queue == null || queue.isEmpty()) {
                    return null;
                }
                return queue.remove(0);
            }

            @Override
            public void updateCommandStatus(String commandId, BrowserCommand.Status status, String result) {
                // noop for test
            }

            @Override
            public int relayCount() {
                return m.size();
            }

            @Override
            public int pendingCommandCount() {
                return c.values().stream().mapToInt(List::size).sum();
            }
        };
    }

    @Test
    void registerRelay() {
        BrowserRelayService service = new BrowserRelayService(port());
        BrowserRelay relay = service.registerRelay("r1", "ext-123");
        assertThat(relay.id()).isEqualTo("r1");
        assertThat(relay.extensionId()).isEqualTo("ext-123");
        assertThat(relay.status()).isEqualTo(BrowserRelay.Status.CONNECTED);
        assertThat(service.relayCount()).isEqualTo(1);
    }

    @Test
    void listRelays() {
        BrowserRelayService service = new BrowserRelayService(port());
        service.registerRelay("r1", "ext-1");
        service.registerRelay("r2", "ext-2");
        assertThat(service.listRelays()).hasSize(2);
    }

    @Test
    void heartbeatUpdatesRelay() {
        BrowserRelayService service = new BrowserRelayService(port());
        service.registerRelay("r1", "ext-1");
        Instant before = Instant.now().minusSeconds(10);
        BrowserRelay updated = service.heartbeat("r1");
        assertThat(updated.lastHeartbeat()).isAfter(before);
    }

    @Test
    void heartbeatFailsOnUnknownRelay() {
        BrowserRelayService service = new BrowserRelayService(port());
        assertThrows(IllegalArgumentException.class, () -> service.heartbeat("nope"));
    }

    @Test
    void enqueueAndPopCommand() {
        BrowserRelayService service = new BrowserRelayService(port());
        service.registerRelay("r1", "ext-1");
        BrowserCommand cmd = service.enqueueCommand("r1", "openUrl",
                "{\"url\":\"https://example.com\"}");
        assertThat(cmd.action()).isEqualTo("openUrl");
        assertThat(cmd.status()).isEqualTo(BrowserCommand.Status.PENDING);

        BrowserCommand popped = service.popCommand("r1");
        assertThat(popped.id()).isEqualTo(cmd.id());
        assertThat(popped.status()).isEqualTo(BrowserCommand.Status.SENT);
        assertThat(service.pendingCommandCount()).isEqualTo(0);
    }

    @Test
    void popCommandReturnsNullWhenEmpty() {
        BrowserRelayService service = new BrowserRelayService(port());
        service.registerRelay("r1", "ext-1");
        assertThat(service.popCommand("r1")).isNull();
    }

    @Test
    void receiveResultUpdatesCommand() {
        BrowserRelayService service = new BrowserRelayService(port());
        service.registerRelay("r1", "ext-1");
        BrowserCommand cmd = service.enqueueCommand("r1", "readPage", "{}");
        BrowserCommand result = service.receiveResult(cmd.id(),
                BrowserCommand.Status.COMPLETED, "<html>...</html>");
        assertThat(result.status()).isEqualTo(BrowserCommand.Status.COMPLETED);
        assertThat(result.result()).isEqualTo("<html>...</html>");
    }

    @Test
    void receiveResultAfterPopCompletesCommand() {
        BrowserRelayService service = new BrowserRelayService(port());
        service.registerRelay("r1", "ext-1");
        BrowserCommand cmd = service.enqueueCommand("r1", "openUrl",
                "{\"url\":\"https://example.com\"}");
        BrowserCommand popped = service.popCommand("r1");
        assertThat(popped.id()).isEqualTo(cmd.id());
        assertThat(popped.status()).isEqualTo(BrowserCommand.Status.SENT);
        assertThat(service.pendingCommandCount()).isEqualTo(0);

        // Ergebnis muss auch nach dem Abholen (Befehl nicht mehr in der Queue) zuordenbar sein.
        BrowserCommand completed = service.receiveResult(popped.id(),
                BrowserCommand.Status.COMPLETED, "ok");

        assertThat(completed.status()).isEqualTo(BrowserCommand.Status.COMPLETED);
        assertThat(completed.result()).isEqualTo("ok");
    }

    @Test
    void receiveResultFailsOnUnknownCommand() {
        BrowserRelayService service = new BrowserRelayService(port());
        assertThrows(IllegalArgumentException.class,
                () -> service.receiveResult("nope",
                        BrowserCommand.Status.COMPLETED, "ok"));
    }

    @Test
    void enqueueCommandFailsOnUnknownRelay() {
        BrowserRelayService service = new BrowserRelayService(port());
        assertThrows(IllegalArgumentException.class,
                () -> service.enqueueCommand("nope", "openUrl", "{}"));
    }

    @Test
    void disconnectSetsStatus() {
        BrowserRelayService service = new BrowserRelayService(port());
        service.registerRelay("r1", "ext-1");
        BrowserRelay disconnected = service.disconnect("r1");
        assertThat(disconnected.status()).isEqualTo(BrowserRelay.Status.DISCONNECTED);
    }

    @Test
    void expiredLeaseRequeuesCommandInOrder() {
        Instant start = Instant.parse("2027-01-01T10:00:00Z");
        MutableClock clock = new MutableClock(start);
        BrowserRelayService service = new BrowserRelayService(
                port(), null, clock, Duration.ofSeconds(30));
        service.registerRelay("r1", "ext-1");
        BrowserCommand first = service.enqueueCommand("r1", "openUrl", "{}");
        BrowserCommand second = service.enqueueCommand("r1", "readPage", "{}");

        BrowserCommand popped = service.popCommand("r1");
        assertThat(popped.id()).isEqualTo(first.id());
        assertThat(popped.leaseExpiresAt()).isEqualTo(start.plusSeconds(30));

        clock.advance(Duration.ofSeconds(30));
        BrowserCommand retried = service.popCommand("r1");

        assertThat(retried.id()).isEqualTo(first.id());
        assertThat(retried.status()).isEqualTo(BrowserCommand.Status.SENT);
        assertThat(retried.leaseExpiresAt()).isEqualTo(start.plusSeconds(60));
        assertThat(service.pendingCommands("r1"))
                .extracting(BrowserCommand::id)
                .containsExactly(second.id());
    }

    @Test
    void pendingCommandCount() {
        BrowserRelayService service = new BrowserRelayService(port());
        service.registerRelay("r1", "ext-1");
        service.registerRelay("r2", "ext-2");
        service.enqueueCommand("r1", "openUrl", "{}");
        service.enqueueCommand("r2", "clickElement", "{}");
        service.enqueueCommand("r2", "readPage", "{}");
        assertThat(service.pendingCommandCount()).isEqualTo(3);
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
