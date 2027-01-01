package biz.brumm.domain.service;

import biz.brumm.config.RemoteControlProperties;
import biz.brumm.domain.model.ComputerUseCommand;
import biz.brumm.domain.model.ComputerUseSession;
import biz.brumm.domain.model.Screenshot;
import biz.brumm.domain.port.out.ComputerUseJournal;
import biz.brumm.domain.port.out.ComputerUsePort;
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
 * Service für Computer-Use (P4-12): steuert Desktop-GUI (Klick, Text-Eingabe,
 * Hotkey, Scroll, Screenshot) über einen plattform-spezifischen Adapter.
 *
 * <p>Dies ist der hermetische Server-seitige Kern: Sessions, Befehls-Warteschlange,
 * Turn-Taking und Interruption-Recovery. Die eigentliche GUI-Automation
 * (xdotool/AutoIt/Accessibility) wird durch den {@link ComputerUsePort}
 * kapselt und ist platform-spezifisch.
 */
@Service
public class ComputerUseService {

    private static final Logger log = LoggerFactory.getLogger(ComputerUseService.class);

    private final ComputerUsePort computerUsePort;
    private final ComputerUseJournal journal;
    private final Clock clock;
    private final Duration leaseTimeout;

    private final Map<String, ComputerUseSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, List<ComputerUseCommand>> commandQueues = new ConcurrentHashMap<>();
    /** Alle bekannten Befehle (auch bereits abgeholte), damit Ergebnisse nach dem Pop zuordenbar bleiben. */
    private final Map<String, ComputerUseCommand> commandsById = new ConcurrentHashMap<>();
    private final Map<String, Screenshot> screenshots = new ConcurrentHashMap<>();

    public ComputerUseService(ComputerUsePort computerUsePort) {
        this(computerUsePort, null);
    }

    public ComputerUseService(ComputerUsePort computerUsePort, ComputerUseJournal journal) {
        this(computerUsePort, journal, Clock.systemUTC(),
                RemoteControlProperties.DEFAULT_COMMAND_LEASE_TIMEOUT);
    }

    public ComputerUseService(ComputerUsePort computerUsePort, ComputerUseJournal journal,
                              Clock clock, Duration leaseTimeout) {
        this.computerUsePort = computerUsePort;
        this.journal = journal;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.leaseTimeout = leaseTimeout == null || leaseTimeout.isZero() || leaseTimeout.isNegative()
                ? RemoteControlProperties.DEFAULT_COMMAND_LEASE_TIMEOUT : leaseTimeout;
        restoreState();
    }

    @Autowired
    public ComputerUseService(ComputerUsePort computerUsePort, ComputerUseJournal journal,
                              RemoteControlProperties properties, Clock clock) {
        this(computerUsePort, journal, clock,
                properties == null ? null : properties.commandLeaseTimeout());
    }

    /**
     * Stellt Sessions und offene Befehle aus dem dauerhaften Journal wieder her (P4-44).
     */
    private void restoreState() {
        if (journal == null) {
            return;
        }
        for (ComputerUseSession session : journal.loadSessions()) {
            sessions.put(session.id(), session);
        }
        for (ComputerUseCommand command : journal.loadOpenCommands()) {
            commandsById.put(command.id(), command);
            if (command.status() == ComputerUseCommand.Status.PENDING) {
                commandQueues.computeIfAbsent(command.sessionId(), k -> new ArrayList<>()).add(command);
            }
        }
        requeueExpired();
    }

    /* ---------- Sessions ---------- */

    /**
     * Erstellt eine neue Computer-Use-Session (Status IDLE).
     *
     * @param contextId optionale zugehörige JClaw-Konversation/Session
     * @return die erstellte Session
     */
    public ComputerUseSession createSession(String contextId) {
        ComputerUseSession session = new ComputerUseSession(
                UUID.randomUUID().toString(), contextId,
                ComputerUseSession.State.IDLE, null, null, null,
                Instant.now(), null);
        sessions.put(session.id(), session);
        if (journal != null) {
            journal.saveSession(session);
        }
        log.info("Computer-Use-Session erstellt: {} (contextId={})", session.id(), contextId);
        return session;
    }

    /**
     * @return die Session zur ID oder {@code null}
     */
    public ComputerUseSession getSession(String sessionId) {
        return sessions.get(sessionId);
    }

    /**
     * @return alle Sessions
     */
    public List<ComputerUseSession> listSessions() {
        return new ArrayList<>(sessions.values());
    }

    /* ---------- Screenshot ---------- */

    /**
     * Erfasst einen Screenshot über den Computer-Use-Port und speichert ihn.
     *
     * @param sessionId Session-ID
     * @return der erfasste Screenshot
     */
    public Screenshot takeScreenshot(String sessionId) {
        ComputerUseSession session = requireSession(sessionId);
        Screenshot screenshot = computerUsePort.screenshot(sessionId);
        screenshots.put(screenshot.id(), screenshot);
        log.info("Screenshot erfasst für Session {}: {}x{}", sessionId, screenshot.width(), screenshot.height());
        return screenshot;
    }

    /**
     * Liefert den zuletzt erfassten Screenshot einer Session oder {@code null}.
     */
    public Screenshot getLatestScreenshot(String sessionId) {
        return screenshots.values().stream()
                .filter(s -> s.sessionId().equals(sessionId))
                .max((a, b) -> a.capturedAt().compareTo(b.capturedAt()))
                .orElse(null);
    }

    /* ---------- Befehle ---------- */

    /**
     * Führt einen Mausklick aus und stellt den Befehl in die Warteschlange.
     */
    public ComputerUseCommand click(String sessionId, int x, int y) {
        requireSession(sessionId);
        ComputerUseCommand command = new ComputerUseCommand(
                UUID.randomUUID().toString(), sessionId, "click", x, y, null, null, null,
                ComputerUseCommand.Status.PENDING, "", Instant.now());
        return enqueueCommand(command);
    }

    /**
     * Gibt Text ein und stellt den Befehl in die Warteschlange.
     */
    public ComputerUseCommand type(String sessionId, String text) {
        requireSession(sessionId);
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Text darf nicht leer sein.");
        }
        ComputerUseCommand command = new ComputerUseCommand(
                UUID.randomUUID().toString(), sessionId, "type", null, null, text, null, null,
                ComputerUseCommand.Status.PENDING, "", Instant.now());
        return enqueueCommand(command);
    }

    /**
     * Drückt eine Tastenkombination und stellt den Befehl in die Warteschlange.
     */
    public ComputerUseCommand hotkey(String sessionId, String keys) {
        requireSession(sessionId);
        if (keys == null || keys.isBlank()) {
            throw new IllegalArgumentException("Tastenkombination darf nicht leer sein.");
        }
        ComputerUseCommand command = new ComputerUseCommand(
                UUID.randomUUID().toString(), sessionId, "hotkey", null, null, keys, null, null,
                ComputerUseCommand.Status.PENDING, "", Instant.now());
        return enqueueCommand(command);
    }

    /**
     * Scrollt an der angegebenen Position und stellt den Befehl in die Warteschlange.
     */
    public ComputerUseCommand scroll(String sessionId, int x, int y, int scrollX, int scrollY) {
        requireSession(sessionId);
        ComputerUseCommand command = new ComputerUseCommand(
                UUID.randomUUID().toString(), sessionId, "scroll", x, y, null, scrollX, scrollY,
                ComputerUseCommand.Status.PENDING, "", Instant.now());
        return enqueueCommand(command);
    }

    /**
     * Liefert den nächsten ausstehenden Befehl einer Session und entfernt ihn
     * aus der Warteschlange (wird vom Adapter per Polling abgerufen).
     */
    public ComputerUseCommand popCommand(String sessionId) {
        requeueExpired();
        List<ComputerUseCommand> queue = commandQueues.get(sessionId);
        if (queue == null || queue.isEmpty()) {
            return null;
        }
        ComputerUseCommand command = queue.remove(0);
        ComputerUseCommand sent = command.withSent(clock.instant().plus(leaseTimeout));
        commandsById.put(sent.id(), sent);
        commandQueues.put(sessionId, queue);
        if (journal != null) {
            journal.markSent(sent.id(), sent.leaseExpiresAt());
        }
        log.debug("Befehl poped für Session {}: {}", sessionId, command.id());
        return sent;
    }

    /**
     * Empfängt das Ergebnis eines Befehls vom Adapter und aktualisiert den Status.
     */
    public ComputerUseCommand receiveResult(String commandId, ComputerUseCommand.Status status, String result) {
        ComputerUseCommand known = commandsById.get(commandId);
        if (known == null && journal != null) {
            known = journal.findCommand(commandId).orElse(null);
        }
        if (known == null) {
            throw new IllegalArgumentException("Befehl nicht gefunden: " + commandId);
        }
        ComputerUseCommand updated = known.withStatus(status).withResult(result);
        commandsById.put(commandId, updated);
        // Liegt der Befehl noch in der Warteschlange (nicht abgeholt oder erneut eingereiht),
        // entfernen terminale Ergebnisse ihn aus der Queue.
        List<ComputerUseCommand> queue = commandQueues.get(known.sessionId());
        if (queue != null) {
            if (updated.status() == ComputerUseCommand.Status.COMPLETED
                    || updated.status() == ComputerUseCommand.Status.FAILED) {
                queue.removeIf(c -> c.id().equals(commandId));
            } else {
                for (int i = 0; i < queue.size(); i++) {
                    if (queue.get(i).id().equals(commandId)) {
                        queue.set(i, updated);
                        break;
                    }
                }
            }
        }
        if (journal != null) {
            journal.updateResult(commandId, status, result);
        }
        log.debug("Befehl-Ergebnis empfangen: {} -> {} {}", commandId, status, result);
        return updated;
    }

    /**
     * Liefert einen bekannten Befehl samt gespeichertem Ergebnis (auch nach Neustart).
     */
    public ComputerUseCommand getCommand(String commandId) {
        ComputerUseCommand known = commandsById.get(commandId);
        if (known != null) {
            return known;
        }
        return journal == null ? null : journal.findCommand(commandId).orElse(null);
    }

    /**
     * @return alle ausstehenden Befehle einer Session
     */
    public List<ComputerUseCommand> pendingCommands(String sessionId) {
        List<ComputerUseCommand> queue = commandQueues.get(sessionId);
        if (queue == null) {
            return List.of();
        }
        return new ArrayList<>(queue);
    }

    /* ---------- Turn-Taking ---------- */

    /**
     * Wechselt den aktuellen Steuernden im geordneten Turn-Taking.
     */
    public ComputerUseSession withActor(String sessionId, String nextActor) {
        ComputerUseSession session = requireSession(sessionId);
        ComputerUseSession updated = session.withActor(nextActor);
        sessions.put(sessionId, updated);
        saveSession(updated);
        log.info("Actor gewechselt bei Session {}: {}", sessionId, nextActor);
        return updated;
    }

    /* ---------- Interruption-Recovery ---------- */

    /**
     * Markiert die Session als unterbrochen.
     */
    public ComputerUseSession interrupt(String sessionId) {
        ComputerUseSession session = requireSession(sessionId);
        if (session.state() == ComputerUseSession.State.FAILED ||
                session.state() == ComputerUseSession.State.COMPLETED) {
            throw new IllegalStateException("Session ist bereits beendet: " + session.state());
        }
        ComputerUseSession updated = session.withInterruption();
        sessions.put(sessionId, updated);
        saveSession(updated);
        log.info("Interruption bei Session {} (Anzahl bisher unbekannt)", sessionId);
        return updated;
    }

    /**
     * Setzt eine unterbrochene Session wieder fort (Recovery).
     */
    public ComputerUseSession recover(String sessionId) {
        ComputerUseSession session = requireSession(sessionId);
        if (session.state() != ComputerUseSession.State.INTERRUPTED) {
            throw new IllegalStateException("Session ist nicht unterbrochen: " + session.state());
        }
        ComputerUseSession updated = new ComputerUseSession(session.id(), session.contextId(),
                ComputerUseSession.State.IDLE, "user", session.screenWidth(),
                session.screenHeight(), session.createdAt(), session.endedAt());
        sessions.put(sessionId, updated);
        saveSession(updated);
        log.info("Interruption-Recovery bei Session {}: wieder IDLE", sessionId);
        return updated;
    }

    /* ---------- Session lifecycle ---------- */

    /**
     * Beendet eine Session erfolgreich.
     */
    public ComputerUseSession complete(String sessionId) {
        ComputerUseSession session = requireSession(sessionId);
        ComputerUseSession updated = session.withCompleted();
        sessions.put(sessionId, updated);
        saveSession(updated);
        return updated;
    }

    /**
     * Beendet eine Session mit Fehler.
     */
    public ComputerUseSession fail(String sessionId) {
        ComputerUseSession session = requireSession(sessionId);
        ComputerUseSession updated = session.withFailed();
        sessions.put(sessionId, updated);
        saveSession(updated);
        return updated;
    }

    /**
     * @return Anzahl der aktiven Sessions
     */
    public int size() {
        return sessions.size();
    }

    /* ---------- Hilfen ---------- */

    private void requeueExpired() {
        Instant now = clock.instant();
        List<ComputerUseCommand> expired = commandsById.values().stream()
                .filter(c -> c.status() == ComputerUseCommand.Status.SENT)
                .filter(c -> c.leaseExpiresAt() == null || !c.leaseExpiresAt().isAfter(now))
                .sorted(Comparator.comparing(ComputerUseCommand::createdAt).reversed())
                .toList();
        for (ComputerUseCommand command : expired) {
            ComputerUseCommand requeued = command.withRequeued();
            commandsById.put(requeued.id(), requeued);
            commandQueues.computeIfAbsent(requeued.sessionId(), k -> new ArrayList<>()).add(0, requeued);
            if (journal != null) {
                journal.requeue(requeued.id());
            }
            log.warn("Computer-Use-Befehl {}: Lease abgelaufen; erneut eingereiht.", command.id());
        }
    }

    private ComputerUseCommand enqueueCommand(ComputerUseCommand command) {
        commandQueues.computeIfAbsent(command.sessionId(), k -> new ArrayList<>()).add(command);
        commandsById.put(command.id(), command);
        if (journal != null) {
            journal.enqueue(command);
        }
        log.debug("Befehl enqueued für Session {}: {}", command.sessionId(), command.action());
        return command;
    }

    private void saveSession(ComputerUseSession session) {
        if (journal != null) {
            journal.saveSession(session);
        }
    }

    private ComputerUseSession requireSession(String sessionId) {
        ComputerUseSession session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("Session nicht gefunden: " + sessionId);
        }
        return session;
    }
}