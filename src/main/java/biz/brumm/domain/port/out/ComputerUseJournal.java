package biz.brumm.domain.port.out;

import biz.brumm.domain.model.ComputerUseCommand;
import biz.brumm.domain.model.ComputerUseSession;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Dauerhaftes Journal fuer Computer-Use-Sessions, Befehle und Ergebnisse (P4-44).
 */
public interface ComputerUseJournal {

    ComputerUseSession saveSession(ComputerUseSession session);

    List<ComputerUseSession> loadSessions();

    ComputerUseCommand enqueue(ComputerUseCommand command);

    ComputerUseCommand markSent(String commandId, Instant leaseExpiresAt);

    ComputerUseCommand requeue(String commandId);

    ComputerUseCommand updateResult(String commandId, ComputerUseCommand.Status status, String result);

    Optional<ComputerUseCommand> findCommand(String commandId);

    /**
     * @return alle noch nicht abgeschlossenen Befehle (PENDING/SENT) in Eingangsreihenfolge
     */
    List<ComputerUseCommand> loadOpenCommands();
}
