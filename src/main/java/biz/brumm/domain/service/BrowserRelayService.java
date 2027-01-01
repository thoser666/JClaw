package biz.brumm.domain.service;

import biz.brumm.config.RemoteControlProperties;
import biz.brumm.domain.model.BrowserCommand;
import biz.brumm.domain.model.BrowserRelay;
import biz.brumm.domain.port.out.BrowserCommandJournal;
import biz.brumm.domain.port.out.BrowserRelayPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

/**
 * Service für die Browser-Steuerung (P4-11).
 * <p>
 * Verwaltet verbundene Browser-Relays (Chrome-Extensions) und die
 * Befehls-Warteschlange Gateway ↔ Browser. Eine Extension meldet sich per
 * Heartbeat an, holt Befehle ab und sendet Ergebnisse zurück. So kann das
 * Gateway den Browser steuern, ohne selbst laufen zu müssen — die
 * Extension weckt das lokale Relay bei Bedarf.
 *
 * <p>Der Service ist reiner Zustands- und Koordinations-Layer ohne externe
 * Abhängigkeit; die eigentliche WebSocket-/HTTP-Verbindung zur Extension
 * wird durch den zugehörigen Controller/WebSocket-Handler realisiert.
 */
@Service
public class BrowserRelayService {

    private static final Logger log = LoggerFactory.getLogger(BrowserRelayService.class);

    private final BrowserRelayPort relayPort;
    private final BrowserCommandJournal journal;
    private final Clock clock;
    private final Duration leaseTimeout;

    private final Map<String, BrowserRelay> relays = new ConcurrentHashMap<>();
    private final Map<String, List<BrowserCommand>> commandQueues = new ConcurrentHashMap<>();
    /** Alle bekannten Befehle (auch bereits abgeholte), damit Ergebnisse nach dem Pop zuordenbar bleiben. */
    private final Map<String, BrowserCommand> commandsById = new ConcurrentHashMap<>();

    public BrowserRelayService(BrowserRelayPort relayPort) {
        this(relayPort, null);
    }

    public BrowserRelayService(BrowserRelayPort relayPort, BrowserCommandJournal journal) {
        this(relayPort, journal, Clock.systemUTC(), RemoteControlProperties.DEFAULT_COMMAND_LEASE_TIMEOUT);
    }

    public BrowserRelayService(BrowserRelayPort relayPort, BrowserCommandJournal journal,
                               Clock clock, Duration leaseTimeout) {
        this.relayPort = relayPort;
        this.journal = journal;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.leaseTimeout = leaseTimeout == null || leaseTimeout.isZero() || leaseTimeout.isNegative()
                ? RemoteControlProperties.DEFAULT_COMMAND_LEASE_TIMEOUT : leaseTimeout;
        restoreState();
    }

    @Autowired
    public BrowserRelayService(BrowserRelayPort relayPort, BrowserCommandJournal journal,
                               RemoteControlProperties properties, Clock clock) {
        this(relayPort, journal, clock,
                properties == null ? null : properties.commandLeaseTimeout());
    }

    /**
     * Stellt Relays und offene Befehle aus dem dauerhaften Journal wieder her (P4-44).
     */
    private void restoreState() {
        if (journal == null) {
            return;
        }
        for (BrowserRelay relay : journal.loadRelays()) {
            relays.put(relay.id(), relay);
        }
        for (BrowserCommand command : journal.loadOpenCommands()) {
            commandsById.put(command.id(), command);
            if (command.status() == BrowserCommand.Status.PENDING) {
                commandQueues.computeIfAbsent(command.relayId(), k -> new ArrayList<>()).add(command);
            }
        }
        requeueExpired();
        // Zaehler an die tatsaechlich wartenden Befehle angleichen.
        for (BrowserRelay relay : new ArrayList<>(relays.values())) {
            int pending = commandQueues.getOrDefault(relay.id(), List.of()).size();
            relays.put(relay.id(), new BrowserRelay(relay.id(), relay.extensionId(), relay.status(),
                    relay.lastHeartbeat(), pending, relay.createdAt()));
        }
    }

    /* ---------- Relay-Verwaltung ---------- */

    /**
     * Registriert ein neues Relay oder aktualisiert ein vorhandenes.
     * Ein neu registriertes Relay startet im Status CONNECTED.
     */
    public BrowserRelay registerRelay(String relayId, String extensionId) {
        BrowserRelay existing = relays.get(relayId);
        BrowserRelay relay;
        if (existing == null) {
            relay = new BrowserRelay(relayId, extensionId,
                    BrowserRelay.Status.CONNECTED, Instant.now(), 0, Instant.now());
        } else {
            relay = new BrowserRelay(relayId, extensionId,
                    BrowserRelay.Status.CONNECTED, Instant.now(),
                    existing.pendingCommands(), existing.createdAt());
        }
        relays.put(relayId, relay);
        relayPort.registerRelay(relay);
        if (journal != null) {
            journal.saveRelay(relay);
        }
        log.info("Browser-Relay registriert: {} (extension={})", relayId, extensionId);
        return relay;
    }

    /**
     * @return das Relay zur ID oder {@code null}
     */
    public BrowserRelay getRelay(String relayId) {
        return relays.get(relayId);
    }

    /**
     * @return alle verbundenen Relays
     */
    public List<BrowserRelay> listRelays() {
        return new ArrayList<>(relays.values());
    }

    /**
     * Aktualisiert den Heartbeat eines Relays (wird per WebSocket/HTTP gerufen).
     */
    public BrowserRelay heartbeat(String relayId) {
        BrowserRelay relay = relays.get(relayId);
        if (relay == null) {
            throw new IllegalArgumentException("Relay nicht gefunden: " + relayId);
        }
        BrowserRelay updated = relay.withHeartbeat();
        relays.put(relayId, updated);
        relayPort.registerRelay(updated);
        if (journal != null) {
            journal.saveRelay(updated);
        }
        return updated;
    }

    /**
     * Markiert ein Relay als getrennt.
     */
    public BrowserRelay disconnect(String relayId) {
        BrowserRelay relay = relays.get(relayId);
        if (relay == null) {
            throw new IllegalArgumentException("Relay nicht gefunden: " + relayId);
        }
        BrowserRelay updated = new BrowserRelay(relayId, relay.extensionId(),
                BrowserRelay.Status.DISCONNECTED, relay.lastHeartbeat(),
                relay.pendingCommands(), relay.createdAt());
        relays.put(relayId, updated);
        relayPort.registerRelay(updated);
        if (journal != null) {
            journal.saveRelay(updated);
        }
        log.info("Browser-Relay getrennt: {}", relayId);
        return updated;
    }

    /* ---------- Befehls-Warteschlange ---------- */

    /**
     * Erstellt einen Befehl für ein Relay und stellt ihn in die Warteschlange.
     *
     * @param relayId Ziel-Relay-ID
     * @param action  Aktion (z. B. "openUrl", "clickElement", "readPage")
     * @param payload JSON-Payload
     * @return der erstellte Befehl
     */
    public BrowserCommand enqueueCommand(String relayId, String action, String payload) {
        BrowserRelay relay = relays.get(relayId);
        if (relay == null) {
            throw new IllegalArgumentException("Relay nicht gefunden: " + relayId);
        }
        BrowserCommand command = new BrowserCommand(
                UUID.randomUUID().toString(), relayId, action, payload,
                BrowserCommand.Status.PENDING, Instant.now(), "");
        commandQueues.computeIfAbsent(relayId, k -> new ArrayList<>()).add(command);
        commandsById.put(command.id(), command);
        BrowserRelay updatedRelay = relay.withCommandAdded();
        relays.put(relayId, updatedRelay);
        relayPort.enqueueCommand(command);
        if (journal != null) {
            journal.enqueue(command);
            journal.saveRelay(updatedRelay);
        }
        log.debug("Befehl enqueued für Relay {}: {} {}", relayId, action, payload);
        return command;
    }

    /**
     * Liefert den nächsten ausstehenden Befehl für ein Relay und entfernt
     * ihn aus der Warteschlange. Wird vom Relay per Polling/WebSocket abgerufen.
     */
    public BrowserCommand popCommand(String relayId) {
        requeueExpired();
        List<BrowserCommand> queue = commandQueues.get(relayId);
        if (queue == null || queue.isEmpty()) {
            return null;
        }
        BrowserCommand command = queue.remove(0);
        BrowserCommand sent = command.withSent(clock.instant().plus(leaseTimeout));
        commandsById.put(sent.id(), sent);
        commandQueues.put(relayId, queue);
        BrowserRelay updatedRelay = relayWithDecremented(relayId);
        if (updatedRelay != null) {
            relays.put(relayId, updatedRelay);
        }
        relayPort.enqueueCommand(sent);
        if (journal != null) {
            journal.markSent(sent.id(), sent.leaseExpiresAt());
            if (updatedRelay != null) {
                journal.saveRelay(updatedRelay);
            }
        }
        log.debug("Befehl poped für Relay {}: {}", relayId, command.id());
        return sent;
    }

    /**
     * Empfängt das Ergebnis eines Befehls vom Relay und aktualisiert den
     * Befehls-Status.
     */
    public BrowserCommand receiveResult(String commandId, BrowserCommand.Status status, String result) {
        BrowserCommand known = commandsById.get(commandId);
        if (known == null && journal != null) {
            known = journal.findCommand(commandId).orElse(null);
        }
        if (known == null) {
            throw new IllegalArgumentException("Befehl nicht gefunden: " + commandId);
        }
        BrowserCommand updated = known.withStatus(status).withResult(result);
        commandsById.put(commandId, updated);
        // Liegt der Befehl noch in der Warteschlange (nicht abgeholt oder erneut eingereiht),
        // entfernen terminale Ergebnisse ihn aus der Queue.
        List<BrowserCommand> queue = commandQueues.get(known.relayId());
        if (queue != null) {
            if (updated.status() == BrowserCommand.Status.COMPLETED
                    || updated.status() == BrowserCommand.Status.FAILED) {
                if (queue.removeIf(c -> c.id().equals(commandId))) {
                    BrowserRelay updatedRelay = relayWithDecremented(known.relayId());
                    if (updatedRelay != null) {
                        relayPort.registerRelay(updatedRelay);
                        if (journal != null) {
                            journal.saveRelay(updatedRelay);
                        }
                    }
                }
            } else {
                for (int i = 0; i < queue.size(); i++) {
                    if (queue.get(i).id().equals(commandId)) {
                        queue.set(i, updated);
                        break;
                    }
                }
            }
        }
        relayPort.updateCommandStatus(commandId, status, result);
        if (journal != null) {
            journal.updateResult(commandId, status, result);
        }
        log.debug("Befehl-Ergebnis empfangen: {} -> {} {}", commandId, status, result);
        return updated;
    }

    /**
     * Liefert einen bekannten Befehl samt gespeichertem Ergebnis (auch nach Neustart).
     */
    public BrowserCommand getCommand(String commandId) {
        BrowserCommand known = commandsById.get(commandId);
        if (known != null) {
            return known;
        }
        return journal == null ? null : journal.findCommand(commandId).orElse(null);
    }

    /**
     * @return alle ausstehenden Befehle eines Relays
     */
    public List<BrowserCommand> pendingCommands(String relayId) {
        List<BrowserCommand> queue = commandQueues.get(relayId);
        if (queue == null) {
            return List.of();
        }
        return new ArrayList<>(queue);
    }

    /**
     * @return Anzahl der verbundenen Relays
     */
    public int relayCount() {
        return relays.size();
    }

    /**
     * @return Anzahl aller ausstehenden Befehle
     */
    public int pendingCommandCount() {
        return commandQueues.values().stream().mapToInt(List::size).sum();
    }

    /* ---------- Hilfen ---------- */

    private void requeueExpired() {
        Instant now = clock.instant();
        List<BrowserCommand> expired = commandsById.values().stream()
                .filter(c -> c.status() == BrowserCommand.Status.SENT)
                .filter(c -> c.leaseExpiresAt() == null || !c.leaseExpiresAt().isAfter(now))
                .sorted(Comparator.comparing(BrowserCommand::createdAt).reversed())
                .toList();
        for (BrowserCommand command : expired) {
            BrowserCommand requeued = command.withRequeued();
            commandsById.put(requeued.id(), requeued);
            commandQueues.computeIfAbsent(requeued.relayId(), k -> new ArrayList<>()).add(0, requeued);
            if (journal != null) {
                journal.requeue(requeued.id());
            }
            BrowserRelay relay = relays.get(requeued.relayId());
            if (relay != null) {
                BrowserRelay updatedRelay = relay.withCommandAdded();
                relays.put(relay.id(), updatedRelay);
                relayPort.registerRelay(updatedRelay);
                if (journal != null) {
                    journal.saveRelay(updatedRelay);
                }
            }
            log.warn("Browser-Befehl {}: Lease abgelaufen; erneut eingereiht.", command.id());
        }
    }

    private BrowserRelay relayWithDecremented(String relayId) {
        BrowserRelay relay = relays.get(relayId);
        if (relay == null) {
            return null;
        }
        BrowserRelay updated = relay.withCommandRemoved();
        relays.put(relayId, updated);
        return updated;
    }
}