package biz.brumm.domain.model;

import java.time.Instant;
import java.util.List;

/**
 * Gespeicherte Trajektorie eines Agent-Laufs (Run-History, P4-27) mit dem Status fuer die
 * Crash-Recovery (P4-30).
 *
 * @param runId          Eindeutige Lauf-ID (optional vom Aufrufer als Idempotenzschluessel gesetzt)
 * @param kind           Herkunft des Laufs
 * @param sessionId      Session-/Kontext-Bezug (darf null sein)
 * @param status         Status des Laufs
 * @param startedAt      Startzeitpunkt (Anlage als RUNNING)
 * @param finishedAt     Endzeitpunkt (null solange RUNNING)
 * @param prompt         Prompt des Laufs
 * @param completion     Antworttext (abgeschlossen)
 * @param toolInvocations Tool-Aufrufe des Laufs
 * @param iterations     Anzahl der Agent-Iterationen
 * @param usage          Token-Verbrauch
 * @param error          Fehlermeldung (FAILED/INTERRUPTED)
 * @param sizeBytes      Gespeicherte Groesse der Trajektorie in Bytes (vom Store gesetzt)
 */
public record RunTrajectory(String runId, RunKind kind, String sessionId, RunStatus status,
                            Instant startedAt, Instant finishedAt, String prompt, String completion,
                            List<ToolInvocation> toolInvocations, int iterations, TokenUsage usage,
                            String error, long sizeBytes) {

    public RunTrajectory {
        if (runId == null || runId.isBlank()) {
            throw new IllegalArgumentException("Run-ID darf nicht leer sein.");
        }
        if (kind == null) {
            throw new IllegalArgumentException("Run-Art darf nicht null sein.");
        }
        if (status == null) {
            throw new IllegalArgumentException("Run-Status darf nicht null sein.");
        }
        if (startedAt == null) {
            throw new IllegalArgumentException("Startzeit darf nicht null sein.");
        }
        toolInvocations = toolInvocations == null ? List.of() : List.copyOf(toolInvocations);
        usage = usage == null ? TokenUsage.NONE : usage;
    }

    public RunTrajectory(String runId, RunKind kind, String sessionId, RunStatus status,
                         Instant startedAt, Instant finishedAt, String prompt, String completion,
                         List<ToolInvocation> toolInvocations, int iterations, TokenUsage usage, String error) {
        this(runId, kind, sessionId, status, startedAt, finishedAt, prompt, completion,
                toolInvocations, iterations, usage, error, 0L);
    }

    public RunTrajectory withFinished(RunStatus finalStatus, String finalSessionId, String finalCompletion,
                                      List<ToolInvocation> finalToolInvocations, int finalIterations,
                                      TokenUsage finalUsage, String finalError, Instant finished) {
        return new RunTrajectory(runId, kind, finalSessionId, finalStatus, startedAt, finished, prompt,
                finalCompletion, finalToolInvocations, finalIterations, finalUsage, finalError, sizeBytes);
    }

    /** Rekonstruiert die Agent-Antwort fuer einen bereits abgeschlossenen Lauf (Idempotenz). */
    public AgentResponse toAgentResponse() {
        Instant timestamp = finishedAt != null ? finishedAt : startedAt;
        return new AgentResponse(completion == null ? "" : completion, timestamp, toolInvocations, iterations,
                sessionId, usage);
    }
}
