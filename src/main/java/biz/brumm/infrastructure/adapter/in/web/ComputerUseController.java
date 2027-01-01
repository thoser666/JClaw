package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.ComputerUseCommand;
import biz.brumm.domain.model.ComputerUseSession;
import biz.brumm.domain.model.Screenshot;
import biz.brumm.domain.service.ComputerUseService;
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
 * REST-API für Computer-Use (P4-12).
 * <p>
 * Endpoints:
 * <ul>
 *   <li>{@code POST /api/v1/computer-use/sessions} — Session anlegen</li>
 *   <li>{@code GET /api/v1/computer-use/sessions/{id}} — Session abfragen</li>
 *   <li>{@code GET /api/v1/computer-use/sessions} — alle Sessions auflisten</li>
 *   <li>{@code GET /api/v1/computer-use/sessions/{id}/screenshot} — letzten Screenshot abrufen</li>
 *   <li>{@code POST /api/v1/computer-use/sessions/{id}/screenshot} — Screenshot erfassen</li>
 *   <li>{@code POST /api/v1/computer-use/sessions/{id}/click} — Mausklick</li>
 *   <li>{@code POST /api/v1/computer-use/sessions/{id}/type} — Texteingabe</li>
 *   <li>{@code POST /api/v1/computer-use/sessions/{id}/hotkey} — Tastenkombination</li>
 *   <li>{@code POST /api/v1/computer-use/sessions/{id}/scroll} — Scrollen</li>
 *   <li>{@code POST /api/v1/computer-use/sessions/{id}/interrupt} — Unterbrechung</li>
 *   <li>{@code POST /api/v1/computer-use/sessions/{id}/recover} — Wiederherstellung</li>
 *   <li>{@code GET /api/v1/computer-use/sessions/{id}/commands/next} — nächsten Befehl abholen (Adapter-seitig)</li>
 *   <li>{@code GET /api/v1/computer-use/commands/{id}} — Befehl samt gespeichertem Ergebnis abfragen</li>
 *   <li>{@code POST /api/v1/computer-use/commands/{id}/result} — Befehlsergebnis empfangen</li>
 *   <li>{@code DELETE /api/v1/computer-use/sessions/{id}} — Session beenden</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/computer-use")
public class ComputerUseController {

    private final ComputerUseService computerUseService;

    public ComputerUseController(ComputerUseService computerUseService) {
        this.computerUseService = computerUseService;
    }

    @PostMapping("/sessions")
    public ResponseEntity<ComputerUseSession> createSession(@RequestBody Map<String, String> body) {
        String contextId = body.get("contextId");
        return ResponseEntity.ok(computerUseService.createSession(contextId));
    }

    @GetMapping("/sessions/{id}")
    public ResponseEntity<ComputerUseSession> getSession(@PathVariable String id) {
        ComputerUseSession session = computerUseService.getSession(id);
        if (session == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(session);
    }

    @GetMapping("/sessions")
    public ResponseEntity<List<ComputerUseSession>> listSessions() {
        return ResponseEntity.ok(computerUseService.listSessions());
    }

    @GetMapping("/sessions/{id}/screenshot")
    public ResponseEntity<Screenshot> getScreenshot(@PathVariable String id) {
        Screenshot screenshot = computerUseService.getLatestScreenshot(id);
        if (screenshot == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(screenshot);
    }

    @PostMapping("/sessions/{id}/screenshot")
    public ResponseEntity<Screenshot> takeScreenshot(@PathVariable String id) {
        return ResponseEntity.ok(computerUseService.takeScreenshot(id));
    }

    @PostMapping("/sessions/{id}/click")
    public ResponseEntity<ComputerUseCommand> click(@PathVariable String id,
                                                    @RequestBody Map<String, Object> body) {
        int x = ((Number) body.get("x")).intValue();
        int y = ((Number) body.get("y")).intValue();
        return ResponseEntity.ok(computerUseService.click(id, x, y));
    }

    @PostMapping("/sessions/{id}/type")
    public ResponseEntity<ComputerUseCommand> type(@PathVariable String id,
                                                   @RequestBody Map<String, String> body) {
        String text = body.get("text");
        return ResponseEntity.ok(computerUseService.type(id, text));
    }

    @PostMapping("/sessions/{id}/hotkey")
    public ResponseEntity<ComputerUseCommand> hotkey(@PathVariable String id,
                                                     @RequestBody Map<String, String> body) {
        String keys = body.get("keys");
        return ResponseEntity.ok(computerUseService.hotkey(id, keys));
    }

    @PostMapping("/sessions/{id}/scroll")
    public ResponseEntity<ComputerUseCommand> scroll(@PathVariable String id,
                                                     @RequestBody Map<String, Object> body) {
        int x = ((Number) body.get("x")).intValue();
        int y = ((Number) body.get("y")).intValue();
        int sx = ((Number) body.get("scrollX")).intValue();
        int sy = ((Number) body.get("scrollY")).intValue();
        return ResponseEntity.ok(computerUseService.scroll(id, x, y, sx, sy));
    }

    @PostMapping("/sessions/{id}/interrupt")
    public ResponseEntity<ComputerUseSession> interrupt(@PathVariable String id) {
        return ResponseEntity.ok(computerUseService.interrupt(id));
    }

    @PostMapping("/sessions/{id}/recover")
    public ResponseEntity<ComputerUseSession> recover(@PathVariable String id) {
        return ResponseEntity.ok(computerUseService.recover(id));
    }

    @GetMapping("/sessions/{id}/commands/next")
    public ResponseEntity<ComputerUseCommand> popCommand(@PathVariable String id) {
        ComputerUseCommand command = computerUseService.popCommand(id);
        if (command == null) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(command);
    }

    @GetMapping("/commands/{id}")
    public ResponseEntity<ComputerUseCommand> getCommand(@PathVariable String id) {
        ComputerUseCommand command = computerUseService.getCommand(id);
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
        ComputerUseCommand.Status status;
        try {
            status = ComputerUseCommand.Status.valueOf(statusStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        computerUseService.receiveResult(id, status, result);
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/sessions/{id}")
    public ResponseEntity<Void> deleteSession(@PathVariable String id) {
        computerUseService.fail(id);
        return ResponseEntity.noContent().build();
    }
}