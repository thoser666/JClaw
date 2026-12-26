package biz.brumm.domain.port.out;

import biz.brumm.domain.model.RunTrajectory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistenz der Run-History (Trajektorien, P4-27) inklusive Atomaritaet fuer die
 * Idempotenzpruefung beim Start eines Laufs (P4-30).
 */
public interface RunTrajectoryStore {

    /**
     * Legt einen neuen Lauf an. Existiert die Run-ID bereits, bleibt der bestehende Eintrag
     * unveraendert und die Methode liefert {@code false}.
     */
    boolean insertIfAbsent(RunTrajectory trajectory);

    /** Aktualisiert einen bestehenden Lauf (Status, Antwort, Tool-Aufrufe, Groesse). */
    RunTrajectory save(RunTrajectory trajectory);

    Optional<RunTrajectory> findById(String runId);

    List<RunTrajectory> findRecent(int limit);

    List<RunTrajectory> findBySessionId(String sessionId, int limit);

    long totalSizeBytes();

    /** Markiert alle noch laufenden Trajektorien nach einem Neustart als INTERRUPTED. */
    int markRunningAsInterrupted(Instant finishedAt);

    /** Abgeschlossene Trajektorien (nicht RUNNING), die vor {@code cutoff} beendet wurden. */
    List<RunTrajectory> findTerminalBefore(Instant cutoff, int limit);

    /** Aelteste abgeschlossene Trajektorien (nicht RUNNING) fuer die Budget-Bereinigung. */
    List<RunTrajectory> findOldestTerminal(int limit);

    void deleteById(String runId);
}
