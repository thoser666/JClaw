package biz.brumm.domain.port.out;

import biz.brumm.domain.model.BrowserCommand;
import biz.brumm.domain.model.BrowserRelay;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Dauerhaftes Journal fuer Browser-Relays, Befehle und Befehls-Ergebnisse (P4-44).
 */
public interface BrowserCommandJournal {

    BrowserRelay saveRelay(BrowserRelay relay);

    List<BrowserRelay> loadRelays();

    BrowserCommand enqueue(BrowserCommand command);

    BrowserCommand markSent(String commandId, Instant leaseExpiresAt);

    BrowserCommand requeue(String commandId);

    BrowserCommand updateResult(String commandId, BrowserCommand.Status status, String result);

    Optional<BrowserCommand> findCommand(String commandId);

    /**
     * @return alle noch nicht abgeschlossenen Befehle (PENDING/SENT) in Eingangsreihenfolge
     */
    List<BrowserCommand> loadOpenCommands();
}
