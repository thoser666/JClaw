package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.BrowserCommand;
import biz.brumm.domain.model.BrowserRelay;
import biz.brumm.domain.port.out.BrowserRelayPort;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * In-Memory-Implementierung des {@link BrowserRelayPort} (P4-11).
 * <p>
 * Hält Relays und Befehls-Warteschlangen im JVM-Speicher. Keine externe
 * Abhängigkeit.
 */
@Component
public class BrowserRelayStore implements BrowserRelayPort {

    private final Map<String, BrowserRelay> relays = new LinkedHashMap<>();
    private final Map<String, List<BrowserCommand>> commands = new LinkedHashMap<>();

    @Override
    public void registerRelay(BrowserRelay relay) {
        if (relay == null) {
            return;
        }
        relays.put(relay.id(), relay);
    }

    @Override
    public BrowserRelay getRelay(String relayId) {
        return relays.get(relayId);
    }

    @Override
    public List<String> relayIds() {
        return new ArrayList<>(relays.keySet());
    }

    @Override
    public List<BrowserRelay> allRelays() {
        return new ArrayList<>(relays.values());
    }

    @Override
    public void enqueueCommand(BrowserCommand command) {
        if (command == null) {
            return;
        }
        commands.computeIfAbsent(command.relayId(), k -> new ArrayList<>()).add(command);
    }

    @Override
    public BrowserCommand popCommand(String relayId) {
        List<BrowserCommand> queue = commands.get(relayId);
        if (queue == null || queue.isEmpty()) {
            return null;
        }
        return queue.remove(0);
    }

    @Override
    public void updateCommandStatus(String commandId, BrowserCommand.Status status, String result) {
        for (List<BrowserCommand> queue : commands.values()) {
            for (int i = 0; i < queue.size(); i++) {
                BrowserCommand cmd = queue.get(i);
                if (cmd.id().equals(commandId)) {
                    BrowserCommand updated = cmd.withStatus(status).withResult(result);
                    queue.set(i, updated);
                    return;
                }
            }
        }
    }

    @Override
    public int relayCount() {
        return relays.size();
    }

    @Override
    public int pendingCommandCount() {
        return commands.values().stream().mapToInt(List::size).sum();
    }
}