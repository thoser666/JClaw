package biz.brumm.domain.port.out;

import biz.brumm.domain.model.AutomationRun;
import biz.brumm.domain.model.RunStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Dauerhafte Ausfuehrungs-Claims fuer Automationen (Cron-Jobs, Follow-ups; P4-30).
 */
public interface AutomationRunStore {

    /**
     * Versucht, einen neuen Claim anzulegen. Liefert {@code true} nur, wenn der Schluessel
     * vorher nicht existierte (atomar ueber den Primary Key).
     */
    boolean claim(AutomationRun run);

    void finish(String runKey, RunStatus status, Instant finishedAt);

    /** Gibt einen Claim frei, damit ein fehlgeschlagener Lauf spaeter erneut versucht werden darf. */
    void release(String runKey);

    Optional<AutomationRun> findById(String runKey);

    List<AutomationRun> findRecent(int limit);

    int markRunningAsInterrupted(Instant finishedAt);

    /** Entfernt abgeschlossene Claims, die vor {@code cutoff} beendet wurden. */
    int deleteTerminalBefore(Instant cutoff);
}
