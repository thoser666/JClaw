package biz.brumm.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BrowserCommandTest {

    @Test
    void defaultsAndValues() {
        Instant now = Instant.now();
        BrowserCommand cmd = new BrowserCommand("c1", "r1", "openUrl",
                "{\"url\":\"https://example.com\"}",
                BrowserCommand.Status.SENT, now, "ok");
        assertThat(cmd.id()).isEqualTo("c1");
        assertThat(cmd.relayId()).isEqualTo("r1");
        assertThat(cmd.action()).isEqualTo("openUrl");
        assertThat(cmd.payload()).isEqualTo("{\"url\":\"https://example.com\"}");
        assertThat(cmd.status()).isEqualTo(BrowserCommand.Status.SENT);
        assertThat(cmd.createdAt()).isEqualTo(now);
        assertThat(cmd.result()).isEqualTo("ok");
    }

    @Test
    void defaults() {
        BrowserCommand cmd = new BrowserCommand("c1", "r1", "readPage", "{}",
                null, null, null);
        assertThat(cmd.status()).isEqualTo(BrowserCommand.Status.PENDING);
        assertThat(cmd.createdAt()).isNotNull();
        assertThat(cmd.result()).isEqualTo("");
    }

    @Test
    void withStatusAndResult() {
        BrowserCommand cmd = new BrowserCommand("c1", "r1", "clickElement",
                "{\"selector\":\"#btn\"}",
                BrowserCommand.Status.PENDING, Instant.now(), "");
        BrowserCommand updated = cmd.withStatus(BrowserCommand.Status.COMPLETED)
                .withResult("{ \"elementText\": \"Absenden\" }");
        assertThat(updated.status()).isEqualTo(BrowserCommand.Status.COMPLETED);
        assertThat(updated.result()).isEqualTo("{ \"elementText\": \"Absenden\" }");
        assertThat(cmd.status()).isEqualTo(BrowserCommand.Status.PENDING);
    }

    @Test
    void rejectsEmptyIdsAndAction() {
        assertThrows(IllegalArgumentException.class,
                () -> new BrowserCommand("", "r1", "action", "{}", null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new BrowserCommand("c1", "", "action", "{}", null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new BrowserCommand("c1", "r1", "", "{}", null, null, null));
    }
}
