package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.PromptCacheEntry;
import biz.brumm.domain.service.PromptCacheService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * REST-API für Prompt Caching (P4-17).
 */
@RestController
@RequestMapping("/api/v1/promptcache")
public class PromptCacheController {

    private final PromptCacheService promptCacheService;

    public PromptCacheController(PromptCacheService promptCacheService) {
        this.promptCacheService = promptCacheService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> stats() {
        return ResponseEntity.ok(Map.of(
                "enabled", true,
                "size", promptCacheService.size(),
                "sessionIds", promptCacheService.sessionIds()));
    }

    @GetMapping("/{sessionId}")
    public ResponseEntity<PromptCacheEntry> get(@PathVariable String sessionId) {
        PromptCacheEntry entry = promptCacheService.get(sessionId);
        if (entry == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(entry);
    }

    @PostMapping("/{sessionId}")
    public ResponseEntity<Void> put(@PathVariable String sessionId,
                                    @RequestParam String prompt) {
        promptCacheService.put(sessionId, prompt);
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/{sessionId}")
    public ResponseEntity<Void> remove(@PathVariable String sessionId) {
        promptCacheService.remove(sessionId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/prewarm")
    public ResponseEntity<Map<String, Object>> prewarm() {
        int warmed = promptCacheService.prewarmIdleSessions();
        return ResponseEntity.ok(Map.of("warmed", warmed, "size", promptCacheService.size()));
    }

    @PostMapping("/clear")
    public ResponseEntity<Map<String, Object>> clear() {
        promptCacheService.clear();
        return ResponseEntity.ok(Map.of("cleared", true));
    }

    @GetMapping("/sessions")
    public ResponseEntity<List<String>> sessions() {
        return ResponseEntity.ok(promptCacheService.sessionIds());
    }
}