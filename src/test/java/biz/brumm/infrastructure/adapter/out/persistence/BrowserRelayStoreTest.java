package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.BrowserCommand;
import biz.brumm.domain.model.BrowserRelay;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BrowserRelayStoreTest {

    @Test
    void registerAndGetRelay() {
        BrowserRelayStore store = new BrowserRelayStore();
        BrowserRelay relay = new BrowserRelay("r1", "ext-1",
                BrowserRelay.Status.CONNECTED, Instant.now(), 0, Instant.now());
        store.registerRelay(relay);
        assertThat(store.getRelay("r1")).isEqualTo(relay);
        assertThat(store.relayCount()).isEqualTo(1);
        assertThat(store.relayIds()).containsExactly("r1");
    }

    @Override
    public String toString() {
        return "BrowserRelayStoreTest";
    }

    @Test
    void enqueueAndPopCommand() {
        BrowserRelayStore store = new BrowserRelayStore();
        BrowserRelay relay = new BrowserRelay("r1", "ext-1",
                BrowserRelay.Status.CONNECTED, Instant.now(), 0, Instant.now());
        store.registerRelay(relay);
        BrowserCommand cmd = new BrowserCommand("c1", "r1", "openUrl", "{}",
                BrowserCommand.Status.PENDING, Instant.now(), "");
        store.enqueueCommand(cmd);
        BrowserCommand popped = store.popCommand("r1");
        assertThat(popped.id()).isEqualTo("c1");
        assertThat(store.pendingCommandCount()).isEqualTo(0);
    }

    @Test
    void updateCommandStatus() {
        BrowserRelayStore store = new BrowserRelayStore();
        BrowserRelay relay = new BrowserRelay("r1", "ext-1",
                BrowserRelay.Status.CONNECTED, Instant.now(), 0, Instant.now());
        store.registerRelay(relay);
        BrowserCommand cmd = new BrowserCommand("c1", "r1", "readPage", "{}",
                BrowserCommand.Status.PENDING, Instant.now(), "");
        store.enqueueCommand(cmd);
        store.updateCommandStatus("c1", BrowserCommand.Status.COMPLETED, "<html/>");
        BrowserCommand updated = store.popCommand("r1");
        assertThat(updated.status()).isEqualTo(BrowserCommand.Status.COMPLETED);
        assertThat(updated.result()).isEqualTo("<html/>");
    }

    @Test
    void allRelays() {
        BrowserRelayStore store = new BrowserRelayStore();
        store.registerRelay(new BrowserRelay("r1", null, null, null, 0, null));
        store.registerRelay(new BrowserRelay("r2", null, null, null, 0, null));
        assertThat(store.allRelays()).hasSize(2);
    }
}
