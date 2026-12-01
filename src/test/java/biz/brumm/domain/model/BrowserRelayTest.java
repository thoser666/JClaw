package biz.brumm.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BrowserRelayTest {

    @Test
    void defaultsAndValues() {
        Instant now = Instant.now();
        BrowserRelay relay = new BrowserRelay("r1", "ext-123",
                BrowserRelay.Status.CONNECTED, now, 5, now);
        assertThat(relay.id()).isEqualTo("r1");
        assertThat(relay.extensionId()).isEqualTo("ext-123");
        assertThat(relay.status()).isEqualTo(BrowserRelay.Status.CONNECTED);
        assertThat(relay.lastHeartbeat()).isEqualTo(now);
        assertThat(relay.pendingCommands()).isEqualTo(5);
        assertThat(relay.createdAt()).isEqualTo(now);
    }

    @Test
    void defaults() {
        BrowserRelay relay = new BrowserRelay("r1", null, BrowserRelay.Status.IDLE,
                Instant.now(), 0, Instant.now());
        assertThat(relay.status()).isEqualTo(BrowserRelay.Status.IDLE);
        assertThat(relay.lastHeartbeat()).isNotNull();
        assertThat(relay.createdAt()).isNotNull();
        assertThat(relay.pendingCommands()).isEqualTo(0);
    }

    @Test
    void withHeartbeatUpdatesTime() {
        Instant old = Instant.now().minusSeconds(100);
        BrowserRelay relay = new BrowserRelay("r1", null, BrowserRelay.Status.IDLE, old, 0, old);
        BrowserRelay updated = relay.withHeartbeat();
        assertThat(updated.lastHeartbeat()).isAfter(old);
        assertThat(updated.status()).isEqualTo(BrowserRelay.Status.IDLE);
    }

    @Test
    void withCommandAddedIncrements() {
        BrowserRelay relay = new BrowserRelay("r1", null, BrowserRelay.Status.IDLE,
                Instant.now(), 2, Instant.now());
        BrowserRelay updated = relay.withCommandAdded();
        assertThat(updated.pendingCommands()).isEqualTo(3);
        assertThat(updated.status()).isEqualTo(BrowserRelay.Status.BUSY);
    }

    @Test
    void withCommandRemovedDecrementsToIdle() {
        BrowserRelay relay = new BrowserRelay("r1", null, BrowserRelay.Status.BUSY,
                Instant.now(), 1, Instant.now());
        BrowserRelay updated = relay.withCommandRemoved();
        assertThat(updated.pendingCommands()).isEqualTo(0);
        assertThat(updated.status()).isEqualTo(BrowserRelay.Status.IDLE);
    }

    @Test
    void rejectsEmptyId() {
        assertThrows(IllegalArgumentException.class,
                () -> new BrowserRelay("", null, BrowserRelay.Status.IDLE, Instant.now(), 0, Instant.now()));
    }
}
