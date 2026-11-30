package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.TalkSession;
import biz.brumm.domain.service.TalkService;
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
 * REST-API für Talk (Realtime-Voice) (P4-13).
 * <p>
 * Endpoints:
 * <ul>
 *   <li>{@code POST /api/v1/talk/sessions} – neue Talk-Session anlegen</li>
 *   <li>{@code GET /api/v1/talk/sessions/{id}} – Talk-Session abfragen</li>
 *   <li>{@code GET /api/v1/talk/sessions} – alle Talk-Sessions auflisten</li>
 *   <li>{@code POST /api/v1/talk/sessions/{id}/mic} – Mikrofon-Permission setzen</li>
 *   <li>{@code POST /api/v1/talk/sessions/{id}/turn} – Turn-Taking wechseln</li>
 *   <li>{@code POST /api/v1/talk/sessions/{id}/interrupt} – Unterbrechung (Interruption-Recovery)</li>
 *   <li>{@code POST /api/v1/talk/sessions/{id}/recover} – aus Unterbrechung wiederherstellen</li>
 *   <li>{@code DELETE /api/v1/talk/sessions/{id}} – Talk-Session beenden</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/talk")
public class TalkController {

    private final TalkService talkService;

    public TalkController(TalkService talkService) {
        this.talkService = talkService;
    }

    @PostMapping("/sessions")
    public ResponseEntity<TalkSession> createSession(@RequestBody Map<String, String> body) {
        String contextId = body.get("contextId");
        return ResponseEntity.ok(talkService.createSession(contextId));
    }

    @GetMapping("/sessions/{id}")
    public ResponseEntity<TalkSession> getSession(@PathVariable String id) {
        TalkSession session = talkService.getSession(id);
        if (session == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(session);
    }

    @GetMapping("/sessions")
    public ResponseEntity<List<TalkSession>> listSessions() {
        return ResponseEntity.ok(talkService.listSessions());
    }

    @PostMapping("/sessions/{id}/mic")
    public ResponseEntity<TalkSession> setMicPermission(@PathVariable String id,
                                                        @RequestBody Map<String, String> body) {
        String permission = body.get("permission");
        TalkSession.MicPermission micPermission;
        try {
            micPermission = TalkSession.MicPermission.valueOf(permission.toUpperCase());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(talkService.setMicPermission(id, micPermission));
    }

    @PostMapping("/sessions/{id}/turn")
    public ResponseEntity<TalkSession> takeTurn(@PathVariable String id,
                                                @RequestBody Map<String, String> body) {
        String nextTurn = body.get("nextTurn");
        return ResponseEntity.ok(talkService.takeTurn(id, nextTurn));
    }

    @PostMapping("/sessions/{id}/interrupt")
    public ResponseEntity<TalkSession> interrupt(@PathVariable String id) {
        return ResponseEntity.ok(talkService.interrupt(id));
    }

    @PostMapping("/sessions/{id}/recover")
    public ResponseEntity<TalkSession> recover(@PathVariable String id) {
        return ResponseEntity.ok(talkService.recover(id));
    }

    @DeleteMapping("/sessions/{id}")
    public ResponseEntity<Void> endSession(@PathVariable String id) {
        talkService.endSession(id);
        return ResponseEntity.noContent().build();
    }
}