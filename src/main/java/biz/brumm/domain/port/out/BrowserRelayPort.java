package biz.brumm.domain.port.out;

import biz.brumm.domain.model.BrowserCommand;
import biz.brumm.domain.model.BrowserRelay;

/**
 * Port für Browser-Relays (P4-11 Browser-Steuerung).
 * <p>
 * Ermöglicht die Verwaltung verbundener Browser-Relays (Chrome-Extensions)
 * und das Senden/Empfangen von Befehlen an diese.
 */
public interface BrowserRelayPort {

    /**
     * Registriert oder aktualisiert ein Relay.
     */
    void registerRelay(BrowserRelay relay);

    /**
     * Liefert das Relay zur ID oder {@code null}.
     */
    BrowserRelay getRelay(String relayId);

    /**
     * @return alle verbundenen Relay-IDs
     */
    java.util.List<String> relayIds();

    /**
     * @return alle Relays
     */
    java.util.List<BrowserRelay> allRelays();

    /**
     * Speichert einen ausgehenden Befehl für ein Relay.
     */
    void enqueueCommand(BrowserCommand command);

    /**
     * Liefert den nächsten ausstehenden Befehl für ein Relay oder {@code null}.
     */
    BrowserCommand popCommand(String relayId);

    /**
     * Aktualisiert den Status eines Befehls (z. B. nach Empfang des Ergebnisses).
     */
    void updateCommandStatus(String commandId, BrowserCommand.Status status, String result);

    /**
     * @return Anzahl der verbundenen Relays
     */
    int relayCount();

    /**
     * @return Anzahl aller ausstehenden Befehle
     */
    int pendingCommandCount();
}