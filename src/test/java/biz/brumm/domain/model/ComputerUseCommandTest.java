package biz.brumm.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ComputerUseCommandTest {

    @Test
    void defaultsAndValues() {
        Instant now = Instant.now();
        ComputerUseCommand cmd = new ComputerUseCommand("c1", "s1", "click",
                500, 300, null, null, null,
                ComputerUseCommand.Status.SENT, "ok", now);
        assertThat(cmd.id()).isEqualTo("c1");
        assertThat(cmd.sessionId()).isEqualTo("s1");
        assertThat(cmd.action()).isEqualTo("click");
        assertThat(cmd.x()).isEqualTo(500);
        assertThat(cmd.y()).isEqualTo(300);
        assertThat(cmd.status()).isEqualTo(ComputerUseCommand.Status.SENT);
        assertThat(cmd.result()).isEqualTo("ok");
        assertThat(cmd.createdAt()).isEqualTo(now);
    }

    @Test
    void defaults() {
        ComputerUseCommand cmd = new ComputerUseCommand("c1", "s1", "type",
                null, null, "Hallo", null, null,
                null, null, null);
        assertThat(cmd.status()).isEqualTo(ComputerUseCommand.Status.PENDING);
        assertThat(cmd.createdAt()).isNotNull();
        assertThat(cmd.result()).isEqualTo("");
    }

    @Test
    void withStatusAndResult() {
        ComputerUseCommand cmd = new ComputerUseCommand("c1", "s1", "type",
                null, null, "Hallo", null, null,
                ComputerUseCommand.Status.PENDING, "", Instant.now());
        ComputerUseCommand updated = cmd.withStatus(ComputerUseCommand.Status.COMPLETED)
                .withResult("{\"charsTyped\":5}");
        assertThat(updated.status()).isEqualTo(ComputerUseCommand.Status.COMPLETED);
        assertThat(updated.result()).isEqualTo("{\"charsTyped\":5}");
        assertThat(cmd.status()).isEqualTo(ComputerUseCommand.Status.PENDING);
    }

    @Test
    void rejectsEmptyIdsAndAction() {
        assertThrows(IllegalArgumentException.class,
                () -> new ComputerUseCommand("", "s1", "click", null, null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new ComputerUseCommand("c1", "", "click", null, null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new ComputerUseCommand("c1", "s1", "", null, null, null, null, null, null, null, null));
    }
}
