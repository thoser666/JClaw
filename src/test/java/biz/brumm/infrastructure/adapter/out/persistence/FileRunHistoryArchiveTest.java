package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.model.ToolInvocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileRunHistoryArchiveTest {

    @Test
    void writesOneJsonFilePerRun(@TempDir Path dir) throws IOException {
        Instant now = Instant.parse("2026-12-26T10:00:00Z");
        RunTrajectory run = new RunTrajectory("run-1", RunKind.TURN, "s1", RunStatus.COMPLETED, now, now.plusSeconds(1),
                "Prompt", "Antwort", List.of(new ToolInvocation("calculate", "{}", "4")), 2,
                new TokenUsage(5, 7), null, 42);
        FileRunHistoryArchive archive = new FileRunHistoryArchive(dir);

        archive.archive(run);

        Path file = dir.resolve("run-1.json");
        assertThat(file).exists();
        String json = Files.readString(file);
        assertThat(json).contains("\"runId\":\"run-1\"", "\"status\":\"COMPLETED\"", "\"completion\":\"Antwort\"",
                "\"name\":\"calculate\"", "\"sizeBytes\":42");
        try (var files = Files.list(dir)) {
            assertThat(files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".tmp"))).isEmpty();
        }
    }

    @Test
    void sanitizesUnsafeRunIdsIntoArchiveDirectory(@TempDir Path dir) throws IOException {
        Instant now = Instant.parse("2026-12-26T10:00:00Z");
        RunTrajectory run = new RunTrajectory("../escape/run", RunKind.BACKGROUND_TASK, null,
                RunStatus.COMPLETED, now, now, "Prompt", "Antwort", List.of(), 1, TokenUsage.NONE, null);
        FileRunHistoryArchive archive = new FileRunHistoryArchive(dir);

        archive.archive(run);

        Path file = dir.resolve(".._escape_run.json");
        assertThat(file).exists();
        assertThat(dir.toRealPath().resolveSibling("escape")).doesNotExist();
    }

    @Test
    void reportsArchiveFailure(@TempDir Path dir) throws IOException {
        Path notADirectory = Files.writeString(dir.resolve("blocked"), "x");
        FileRunHistoryArchive archive = new FileRunHistoryArchive(notADirectory);
        Instant now = Instant.parse("2026-12-26T10:00:00Z");
        RunTrajectory run = new RunTrajectory("run-1", RunKind.TURN, null, RunStatus.COMPLETED,
                now, now, "P", "A", List.of(), 1, TokenUsage.NONE, null);

        assertThatThrownBy(() -> archive.archive(run)).isInstanceOf(IOException.class);
    }
}
