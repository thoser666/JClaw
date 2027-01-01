package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.BrowserCommand;
import biz.brumm.domain.model.BrowserRelay;
import biz.brumm.domain.service.BrowserRelayService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * REST-API für die Browser-Steuerung (P4-11).
 * <p>
 * Endpoints:
 * <ul>
 *   <li>{@code POST /api/v1/browser/relays} — Relay registrieren/aktualisieren</li>
 *   <li>{@code GET /api/v1/browser/relays} — alle Relays auflisten</li>
 *   <li>{@code GET /api/v1/browser/relays/{id}} — einzelnes Relay abfragen</li>
 *   <li>{@code POST /api/v1/browser/relays/{id}/heartbeat} — Heartbeat des Relays</li>
 *   <li>{@code DELETE /api/v1/browser/relays/{id}} — Relay trennen</li>
 *   <li>{@code POST /api/v1/browser/relays/{id}/commands} — Befehl an Relay senden</li>
 *   <li>{@code GET /api/v1/browser/relays/{id}/commands/next} — nächsten Befehl abholen (Relay-seitig)</li>
 *   <li>{@code GET /api/v1/browser/commands/{id}} — Befehl samt gespeichertem Ergebnis abfragen</li>
 *   <li>{@code POST /api/v1/browser/commands/{id}/result} — Befehlsergebnis empfangen</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/browser")
public class BrowserRelayController {

    private final BrowserRelayService browserRelayService;

    public BrowserRelayController(BrowserRelayService browserRelayService) {
        this.browserRelayService = browserRelayService;
    }

    @PostMapping("/relays")
    public ResponseEntity<BrowserRelay> registerRelay(@RequestBody Map<String, String> body) {
        String relayId = body.get("relayId");
        String extensionId = body.get("extensionId");
        return ResponseEntity.ok(browserRelayService.registerRelay(relayId, extensionId));
    }

    @GetMapping("/relays")
    public ResponseEntity<List<BrowserRelay>> listRelays() {
        return ResponseEntity.ok(browserRelayService.listRelays());
    }

    @GetMapping("/relays/{id}")
    public ResponseEntity<BrowserRelay> getRelay(@PathVariable String id) {
        BrowserRelay relay = browserRelayService.getRelay(id);
        if (relay == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(relay);
    }

    @PostMapping("/relays/{id}/heartbeat")
    public ResponseEntity<BrowserRelay> heartbeat(@PathVariable String id) {
        return ResponseEntity.ok(browserRelayService.heartbeat(id));
    }

    @DeleteMapping("/relays/{id}")
    public ResponseEntity<Void> disconnect(@PathVariable String id) {
        browserRelayService.disconnect(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/relays/{id}/commands")
    public ResponseEntity<BrowserCommand> enqueueCommand(@PathVariable String id,
                                                         @RequestBody Map<String, String> body) {
        String action = body.get("action");
        String payload = body.get("payload");
        return ResponseEntity.ok(browserRelayService.enqueueCommand(id, action, payload));
    }

    @GetMapping("/relays/{id}/commands/next")
    public ResponseEntity<BrowserCommand> popCommand(@PathVariable String id) {
        BrowserCommand command = browserRelayService.popCommand(id);
        if (command == null) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(command);
    }

    @GetMapping("/commands/{id}")
    public ResponseEntity<BrowserCommand> getCommand(@PathVariable String id) {
        BrowserCommand command = browserRelayService.getCommand(id);
        if (command == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(command);
    }

    @PostMapping("/commands/{id}/result")
    public ResponseEntity<Void> receiveResult(@PathVariable String id,
                                              @RequestBody Map<String, String> body) {
        String statusStr = body.get("status");
        String result = body.get("result");
        BrowserCommand.Status status;
        try {
            status = BrowserCommand.Status.valueOf(statusStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        browserRelayService.receiveResult(id, status, result);
        return ResponseEntity.ok().build();
    }
}