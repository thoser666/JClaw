package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.config.RunHistoryProperties;
import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.model.ToolInvocation;
import biz.brumm.domain.port.out.RunHistoryArchive;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * Datei-Archiv fuer Run-Trajektorien (P4-27): eine JSON-Datei je Lauf unter
 * {@code jclaw.run-history.archive-dir}. Die Datei wird zuerst vollstaendig geschrieben
 * und danach verschoben, damit kein halbes Archiv entsteht.
 */
@Component
public class FileRunHistoryArchive implements RunHistoryArchive {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Path archiveDir;

    @Autowired
    public FileRunHistoryArchive(RunHistoryProperties properties) {
        this(Paths.get(properties.archiveDir()));
    }

    public FileRunHistoryArchive(Path archiveDir) {
        this.archiveDir = archiveDir;
    }

    public Path archiveDir() {
        return archiveDir;
    }

    @Override
    public void archive(RunTrajectory trajectory) throws IOException {
        Files.createDirectories(archiveDir);
        Path target = archiveDir.resolve(fileName(trajectory.runId())).normalize();
        if (!target.startsWith(archiveDir.toAbsolutePath().normalize()) && !target.startsWith(archiveDir.normalize())) {
            throw new IOException("Archivpfad liegt ausserhalb des Archivverzeichnisses.");
        }
        String json = toJson(trajectory);
        Path temp = Files.createTempFile(archiveDir, "run-", ".tmp");
        try {
            Files.writeString(temp, json, StandardCharsets.UTF_8);
            moveIntoPlace(temp, target);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(temp);
            throw e;
        }
    }

    private static void moveIntoPlace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException _) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static String fileName(String runId) {
        String safe = runId == null ? "" : runId.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.isBlank() || ".".equals(safe) || "..".equals(safe)) {
            safe = "run-" + Integer.toHexString(String.valueOf(runId).hashCode());
        }
        return safe + ".json";
    }

    private static String toJson(RunTrajectory trajectory) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("runId", trajectory.runId());
        node.put("kind", trajectory.kind().name());
        if (trajectory.sessionId() != null) {
            node.put("sessionId", trajectory.sessionId());
        }
        node.put("status", trajectory.status().name());
        node.put("startedAt", trajectory.startedAt().toString());
        if (trajectory.finishedAt() != null) {
            node.put("finishedAt", trajectory.finishedAt().toString());
        }
        if (trajectory.prompt() != null) {
            node.put("prompt", trajectory.prompt());
        }
        if (trajectory.completion() != null) {
            node.put("completion", trajectory.completion());
        }
        if (trajectory.error() != null) {
            node.put("error", trajectory.error());
        }
        node.put("iterations", trajectory.iterations());
        node.put("sizeBytes", trajectory.sizeBytes());
        ObjectNode usage = node.putObject("usage");
        usage.put("promptTokens", trajectory.usage().promptTokens());
        usage.put("completionTokens", trajectory.usage().completionTokens());
        ArrayNode invocations = node.putArray("toolInvocations");
        for (ToolInvocation invocation : trajectory.toolInvocations()) {
            invocations.addObject()
                    .put("name", invocation.name())
                    .put("arguments", invocation.arguments())
                    .put("result", invocation.result());
        }
        return MAPPER.writeValueAsString(node);
    }
}
