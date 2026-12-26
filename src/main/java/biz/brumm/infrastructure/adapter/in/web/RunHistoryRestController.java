package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.AutomationRun;
import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.model.ToolInvocation;
import biz.brumm.domain.port.out.AutomationRunStore;
import biz.brumm.domain.service.RunHistoryService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * REST-API fuer Run-Historien (P4-27) und Automation-Claims (P4-30).
 */
@RestController
@RequestMapping("/api/v1/run-history")
public class RunHistoryRestController {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;

    private final RunHistoryService runHistoryService;
    private final AutomationRunStore automationRunStore;

    public RunHistoryRestController(RunHistoryService runHistoryService, AutomationRunStore automationRunStore) {
        this.runHistoryService = runHistoryService;
        this.automationRunStore = automationRunStore;
    }

    /** Letzte Agent-Laeufe, optional gefiltert nach {@code sessionId} und begrenzt ueber {@code limit}. */
    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(required = false) String sessionId,
                                          @RequestParam(required = false) Integer limit) {
        List<RunTrajectory> runs = sessionId == null || sessionId.isBlank()
                ? runHistoryService.recent(limit)
                : runHistoryService.findBySession(sessionId, limit);
        return runs.stream().map(this::runToMap).toList();
    }

    /** Einzelne Trajektorie inklusive Tool-Aufrufen. */
    @GetMapping("/{runId}")
    public ResponseEntity<Map<String, Object>> get(@PathVariable String runId) {
        return runHistoryService.findById(runId)
                .map(run -> ResponseEntity.ok(runToMap(run)))
                .orElse(ResponseEntity.notFound().build());
    }

    /** Letzte Automation-Claims (Cron-Jobs, Follow-ups) mit Status nach einem Neustart. */
    @GetMapping("/automations")
    public List<Map<String, Object>> automations(@RequestParam(required = false) Integer limit) {
        int size = normalizeLimit(limit);
        return automationRunStore.findRecent(size).stream().map(this::automationToMap).toList();
    }

    private Map<String, Object> runToMap(RunTrajectory run) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("runId", run.runId());
        map.put("kind", run.kind().name());
        map.put("sessionId", run.sessionId());
        map.put("status", run.status().name());
        map.put("startedAt", run.startedAt() != null ? run.startedAt().toString() : null);
        map.put("finishedAt", run.finishedAt() != null ? run.finishedAt().toString() : null);
        map.put("prompt", run.prompt());
        map.put("completion", run.completion());
        map.put("toolInvocations", run.toolInvocations().stream().map(this::invocationToMap).toList());
        map.put("iterations", run.iterations());
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("promptTokens", run.usage().promptTokens());
        usage.put("completionTokens", run.usage().completionTokens());
        usage.put("totalTokens", run.usage().totalTokens());
        map.put("usage", usage);
        map.put("error", run.error());
        map.put("sizeBytes", run.sizeBytes());
        return map;
    }

    private Map<String, Object> invocationToMap(ToolInvocation invocation) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", invocation.name());
        map.put("arguments", invocation.arguments());
        map.put("result", invocation.result());
        return map;
    }

    private Map<String, Object> automationToMap(AutomationRun run) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("runKey", run.runKey());
        map.put("kind", run.kind().name());
        map.put("refId", run.refId());
        map.put("status", run.status().name());
        map.put("startedAt", run.startedAt() != null ? run.startedAt().toString() : null);
        map.put("finishedAt", run.finishedAt() != null ? run.finishedAt().toString() : null);
        return map;
    }

    private static int normalizeLimit(Integer limit) {
        if (limit == null || limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }
}
