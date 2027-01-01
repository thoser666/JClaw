package biz.brumm.conformity;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * P4-05: API-Surface-Konformitätstest (Paritäts-Testsuite).
 * <p>
 * Introspiziert {@link RequestMappingHandlerMapping} und erzwingt einen 1:1-Abgleich mit der
 * deklarierten API-Schnittstelle (Methode + Pfad). Jede Änderung an den Endpoints — neue,
 * entfernte oder umbenannte Routen — bricht den Test und zwingt die Doku (bridge-protocol,
 * README) aktuell zu halten. Details ohne Feature-Gate: alle Controller sind im Standard-
 * Kontext verdrahtet (deny-by-default steuert nur die Funktionalität, nicht die Oberfläche).
 * Stand: 132 deklarierte Endpoints (inkl. Skill-Workshop, Goals, Background, Talk/Voice,
 * Computer Use, Browser-Relais, Prompt-Cache, Run-History und Tool-Freigaben).
 */
@SpringBootTest
class ApiSurfaceConformityTest {

    @Autowired
    private RequestMappingHandlerMapping handlerMapping;

    /** Deklarierte API-Oberfläche: "METHODE /pfad". Muss die aktuelle Implementierung exakt spiegeln. */
    private static final Set<String> DECLARED_API = Set.of(
            // TaskRestController
            "POST /api/v1/tasks",
            // SessionRestController
            "GET /api/v1/sessions",
            "GET /api/v1/sessions/{sessionId}",
            "DELETE /api/v1/sessions/{sessionId}",
            "PUT /api/v1/sessions/{sessionId}/group",
            "GET /api/v1/sessions/{sessionId}/transcript",
            // ConversationRestController
            "GET /api/v1/conversations/{contextId}",
            "DELETE /api/v1/conversations/{contextId}",
            // GoalRestController
            "GET /api/v1/sessions/{sessionId}/goal",
            "POST /api/v1/sessions/{sessionId}/goal/start",
            "POST /api/v1/sessions/{sessionId}/goal/edit",
            "POST /api/v1/sessions/{sessionId}/goal/pause",
            "POST /api/v1/sessions/{sessionId}/goal/resume",
            "POST /api/v1/sessions/{sessionId}/goal/block",
            "POST /api/v1/sessions/{sessionId}/goal/complete",
            "DELETE /api/v1/sessions/{sessionId}/goal",
            // FollowUpRestController
            "POST /api/v1/sessions/{sessionId}/follow-ups",
            "GET /api/v1/sessions/{sessionId}/follow-ups",
            "POST /api/v1/sessions/{sessionId}/follow-ups/drain",
            "DELETE /api/v1/follow-ups/{id}",
            // BackgroundTaskRestController
            "POST /api/v1/sessions/{sessionId}/background-tasks",
            "GET /api/v1/sessions/{sessionId}/background-tasks",
            "GET /api/v1/background-tasks/{id}",
            "GET /api/v1/background-tasks/{id}/events",
            // CronRestController
            "GET /api/v1/cron-jobs",
            "GET /api/v1/cron-jobs/{id}",
            "POST /api/v1/cron-jobs",
            "PUT /api/v1/cron-jobs/{id}",
            "DELETE /api/v1/cron-jobs/{id}",
            "POST /api/v1/cron-jobs/{id}/execute",
            // ChannelRestController
            "GET /api/v1/channels",
            "GET /api/v1/channels/{id}",
            "POST /api/v1/channels",
            "PUT /api/v1/channels/{id}",
            "DELETE /api/v1/channels/{id}",
            "POST /api/v1/channels/{id}/send",
            "POST /api/v1/channels/{id}/media",
            "POST /api/v1/channels/{id}/inbound",
            "GET /api/v1/channels/{id}/bindings",
            "POST /api/v1/channels/{id}/bindings",
            "DELETE /api/v1/channels/bindings/{bindingId}",
            "GET /api/v1/channels/adapters",
            // MemoryVaultController
            "POST /api/v1/memory/{contextId}/sync",
            "GET /api/v1/memory",
            "GET /api/v1/memory/search",
            // SharedMemoryPoolController (P4-15)
            "POST /api/v1/memory/pools",
            "GET /api/v1/memory/pools",
            "GET /api/v1/memory/pools/{id}",
            "DELETE /api/v1/memory/pools/{id}",
            "POST /api/v1/memory/pools/{id}/documents",
            "GET /api/v1/memory/pools/{id}/search",
            // BackupController
            "POST /api/v1/backup/create",
            "GET /api/v1/backup",
            "POST /api/v1/backup/verify",
            "POST /api/v1/backup/restore",
            "POST /api/v1/media/tts",
            "POST /api/v1/media/stt",
            // VoiceCallController (P4-14)
            "POST /api/v1/voice/personas",
            "GET /api/v1/voice/personas",
            "GET /api/v1/voice/personas/{id}",
            "POST /api/v1/voice/calls",
            "GET /api/v1/voice/calls/{id}",
            "GET /api/v1/voice/calls",
            "POST /api/v1/voice/calls/{id}/turn",
            "DELETE /api/v1/voice/calls/{id}",
            // TalkController (P4-13)
            "POST /api/v1/talk/sessions",
            "GET /api/v1/talk/sessions/{id}",
            "GET /api/v1/talk/sessions",
            "POST /api/v1/talk/sessions/{id}/mic",
            "POST /api/v1/talk/sessions/{id}/turn",
            "POST /api/v1/talk/sessions/{id}/interrupt",
            "POST /api/v1/talk/sessions/{id}/recover",
            "DELETE /api/v1/talk/sessions/{id}",
            // ComputerUseController (P4-12)
            "POST /api/v1/computer-use/sessions",
            "GET /api/v1/computer-use/sessions/{id}",
            "GET /api/v1/computer-use/sessions",
            "GET /api/v1/computer-use/sessions/{id}/screenshot",
            "POST /api/v1/computer-use/sessions/{id}/screenshot",
            "POST /api/v1/computer-use/sessions/{id}/click",
            "POST /api/v1/computer-use/sessions/{id}/type",
            "POST /api/v1/computer-use/sessions/{id}/hotkey",
            "POST /api/v1/computer-use/sessions/{id}/scroll",
            "POST /api/v1/computer-use/sessions/{id}/interrupt",
            "POST /api/v1/computer-use/sessions/{id}/recover",
            "GET /api/v1/computer-use/sessions/{id}/commands/next",
            "GET /api/v1/computer-use/commands/{id}",
            "POST /api/v1/computer-use/commands/{id}/result",
            "DELETE /api/v1/computer-use/sessions/{id}",
            // BrowserRelayController (P4-11)
            "POST /api/v1/browser/relays",
            "GET /api/v1/browser/relays",
            "GET /api/v1/browser/relays/{id}",
            "POST /api/v1/browser/relays/{id}/heartbeat",
            "DELETE /api/v1/browser/relays/{id}",
            "POST /api/v1/browser/relays/{id}/commands",
            "GET /api/v1/browser/relays/{id}/commands/next",
            "GET /api/v1/browser/commands/{id}",
            "POST /api/v1/browser/commands/{id}/result",
            // PromptCacheController (P4-17)
            "GET /api/v1/promptcache",
            "GET /api/v1/promptcache/{sessionId}",
            "POST /api/v1/promptcache/{sessionId}",
            "DELETE /api/v1/promptcache/{sessionId}",
            "POST /api/v1/promptcache/prewarm",
            "POST /api/v1/promptcache/clear",
            "GET /api/v1/promptcache/sessions",
            // VersionController (P4-16)
            "GET /api/version",
            // AuthRestController
            "GET /api/v1/auth/tokens",
            "POST /api/v1/auth/tokens",
            "DELETE /api/v1/auth/tokens/{id}",
            // ConfigRestController
            "POST /api/v1/config.apply",
            // AuditRestController
            "GET /api/v1/audit/events",
            "GET /api/v1/audit/verify",
            // RunHistoryRestController (P4-27/P4-30)
            "GET /api/v1/run-history",
            "GET /api/v1/run-history/{runId}",
            "GET /api/v1/run-history/automations",
            // ToolApprovalRestController (Issue #61)
            "GET /api/v1/tool-approvals",
            "GET /api/v1/tool-approvals/{id}",
            "POST /api/v1/tool-approvals/{id}/approve",
            "POST /api/v1/tool-approvals/{id}/reject",
            // McpConsentRestController (Issue #66)
            "GET /api/v1/mcp/consent",
            "POST /api/v1/mcp/consent/servers/{server}",
            "POST /api/v1/mcp/consent/tools/{tool}",
            // GatewayRestController
            "GET /api/v1/gateway/status",
            "GET /api/v1/gateway/health",
            "GET /api/v1/gateway/ready",
            "GET /api/v1/gateway/info",
            // PluginRestController
            "GET /api/v1/plugins",
            // SkillRestController
            "GET /api/v1/skills",
            // SkillWorkshopRestController (P4-06)
            "GET /api/v1/skills/workshop",
            "POST /api/v1/skills/workshop/proposals",
            "POST /api/v1/skills/workshop/proposals/update",
            "GET /api/v1/skills/workshop/proposals",
            "GET /api/v1/skills/workshop/proposals/{proposalId}",
            "POST /api/v1/skills/workshop/proposals/{proposalId}/revise",
            "POST /api/v1/skills/workshop/proposals/{proposalId}/apply",
            "POST /api/v1/skills/workshop/proposals/{proposalId}/reject",
            "POST /api/v1/skills/workshop/proposals/{proposalId}/quarantine"
    );

    /** Nur Framework-Mappings (Error-Handler), kein Teil der deklarierten API. */
    private static final Set<String> IGNORED_PATTERNS = Set.of("/error");

    @Test
    void everyExposedEndpointIsDeclared() {
        Set<String> actual = collectMappingKeys();
        assertThat(actual)
                .describedAs("Undokumentierte Endpoints gefunden (Referenz-Drift): API-Contract und "
                        + "Bridge-Protocol-Doku müssen aktualisiert werden oder der Endpoint gekappt werden.")
                .allSatisfy(key -> assertThat(DECLARED_API).describedAs("undokumentiert: %s", key).contains(key));
    }

    @Test
    void everyDeclaredEndpointIsExposed() {
        Set<String> actual = collectMappingKeys();
        assertThat(DECLARED_API)
                .describedAs("Deklarierte Endpoints fehlen in der Implementierung (dangling Doku).")
                .allSatisfy(key -> assertThat(actual).describedAs("fehlend: %s", key).contains(key));
    }

    @Test
    void exposedSurfaceMatchesDeclaredSurfaceExactly() {
        assertThat(collectMappingKeys())
                .describedAs("API-Oberfläche ≠ deklarierter API-Contract. Expected = Contract, Actual = Runtime.")
                .isEqualTo(new TreeSet<>(DECLARED_API));
    }

    private Set<String> collectMappingKeys() {
        Set<String> keys = new TreeSet<>();
        handlerMapping.getHandlerMethods().forEach((info, handlerMethod) -> {
            Set<String> patterns = new HashSet<>();
            if (info.getPathPatternsCondition() != null) {
                info.getPathPatternsCondition().getPatterns()
                        .forEach(p -> patterns.add(p.getPatternString()));
            } else if (info.getPatternsCondition() != null) {
                patterns.addAll(info.getPatternsCondition().getPatterns());
            }
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            String method = methods.isEmpty() ? "ANY" : methods.stream()
                    .map(Enum::name).sorted().collect(joining(","));
            for (String pattern : patterns) {
                if (IGNORED_PATTERNS.contains(pattern)) continue;
                keys.add(method + " " + pattern);
            }
        });
        return keys;
    }
}