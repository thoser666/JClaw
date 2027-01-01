package biz.brumm.conformity;

import biz.brumm.config.AuditProperties;
import biz.brumm.config.AuthProperties;
import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.McpConsentProperties;
import biz.brumm.config.PluginRuntimeProperties;
import biz.brumm.config.PromptInjectionProperties;
import biz.brumm.config.RateLimitProperties;
import biz.brumm.config.SandboxProperties;
import biz.brumm.config.ShellToolProperties;
import biz.brumm.config.TaintTrackingProperties;
import biz.brumm.config.ToolPolicyProperties;
import biz.brumm.config.WebhookVerificationProperties;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.ChannelWebhookVerifier;
import biz.brumm.domain.service.CredentialLeakGuard;
import biz.brumm.domain.service.McpConsentService;
import biz.brumm.domain.service.PromptInjectionGuard;
import biz.brumm.domain.service.SecretEgressGuard;
import biz.brumm.domain.service.TaintTracker;
import biz.brumm.domain.service.ToolApprovalService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P4-05: Guardrail-Konformitätstest (Paritäts-Testsuite, Deny-by-Default-Gate).
 * <p>
 * Sichert die sicherheitskritischen Defaults der Anwendung: Guardrails sind Beans und
 * schützen Outbound-Daten nur, wenn explizit aktiviert; Feature-Schalter und Policy-Listen
 * sind im Auslieferungszustand aus (deny-by-default). Eine Änderung dieser Defaults bricht
 * den Test bewusst, damit sie als bewusste Entscheidung dokumentiert wird.
 */
@SpringBootTest
class GuardrailConformityTest {

    @Autowired
    private ApplicationContext context;
    @Autowired
    private GuardrailProperties guardrail;
    @Autowired
    private AuthProperties auth;
    @Autowired
    private RateLimitProperties rateLimit;
    @Autowired
    private PluginRuntimeProperties pluginRuntime;
    @Autowired
    private ToolPolicyProperties toolPolicy;
    @Autowired
    private PromptInjectionProperties promptInjection;
    @Autowired
    private AuditProperties audit;
    @Autowired
    private TaintTrackingProperties taintTracking;
    @Autowired
    private WebhookVerificationProperties webhookVerification;
    @Autowired
    private McpConsentProperties mcpConsent;
    @Autowired
    private ShellToolProperties shellTool;
    @Autowired
    private SandboxProperties sandbox;

    @Test
    void guardBeansAreWired() {
        assertThat(context.getBean(CredentialLeakGuard.class))
                .describedAs("CredentialLeakGuard muss als Bean verdrahtet sein.")
                .isNotNull();
        assertThat(context.getBean(SecretEgressGuard.class))
                .describedAs("SecretEgressGuard muss als Bean verdrahtet sein.")
                .isNotNull();
        assertThat(context.getBean(PromptInjectionGuard.class))
                .describedAs("PromptInjectionGuard muss als Bean verdrahtet sein.")
                .isNotNull();
        assertThat(context.getBean(AuditService.class))
                .describedAs("AuditService muss als Bean verdrahtet sein.")
                .isNotNull();
        assertThat(context.getBean(TaintTracker.class))
                .describedAs("TaintTracker muss als Bean verdrahtet sein.")
                .isNotNull();
        assertThat(context.getBean(ToolApprovalService.class))
                .describedAs("ToolApprovalService muss als Bean verdrahtet sein.")
                .isNotNull();
        assertThat(context.getBean(ChannelWebhookVerifier.class))
                .describedAs("ChannelWebhookVerifier muss als Bean verdrahtet sein.")
                .isNotNull();
        assertThat(context.getBean(McpConsentService.class))
                .describedAs("McpConsentService muss als Bean verdrahtet sein.")
                .isNotNull();
    }

    @Test
    void securityDefaultsAreDenyByDefault() {
        assertThat(guardrail.enabled())
                .describedAs("Guardrail-Redaktion darf nicht ohne explizite Freigabe aktiv sein.")
                .isFalse();
        assertThat(guardrail.bindings())
                .describedAs("Secret-Egress-Host-Bindings müssen leer (fail-closed) sein.")
                .isEmpty();
        assertThat(auth.enabled())
                .describedAs("Auth darf nicht ohne explizite Freigabe aktiv sein.")
                .isFalse();
        assertThat(auth.publicPaths())
                .describedAs("Öffentliche Pfade dürfen nicht konfiguriert sein (deny-by-default).")
                .isEmpty();
        assertThat(auth.bootstrapToken())
                .describedAs("Bootstrap-Geheimnis ist standardmaessig leer (deny-by-default).")
                .isNull();
        assertThat(auth.maxTokens())
                .describedAs("Standard-Maximum fuer aktive API-Tokens ist 100.")
                .isEqualTo(AuthProperties.DEFAULT_MAX_TOKENS);
        assertThat(rateLimit.enabled())
                .describedAs("Rate-Limits duerfen nicht ohne explizite Freigabe aktiv sein (No-op).")
                .isFalse();
        assertThat(rateLimit.api().requestsPerMinute())
                .describedAs("Allgemeines Rate-Limit ist standardmaessig 120 Anfragen pro Minute.")
                .isEqualTo(RateLimitProperties.DEFAULT_API_REQUESTS_PER_MINUTE);
        assertThat(rateLimit.auth().requestsPerMinute())
                .describedAs("Rate-Limit fuer Auth-Endpunkte ist standardmaessig 10 Anfragen pro Minute.")
                .isEqualTo(RateLimitProperties.DEFAULT_AUTH_REQUESTS_PER_MINUTE);
        assertThat(rateLimit.trustedProxies())
                .describedAs("Ohne explizite Konfiguration wird X-Forwarded-For ignoriert.")
                .isEmpty();
        assertThat(promptInjection.enabled())
                .describedAs("Prompt-Injection-Schutz darf nicht ohne explizite Freigabe aktiv sein.")
                .isFalse();
        assertThat(promptInjection.mode())
                .describedAs("Standardmodus ist warn (nur protokollieren).")
                .isEqualTo(PromptInjectionProperties.Mode.WARN);
        assertThat(promptInjection.patterns())
                .describedAs("Ohne explizite Konfiguration gibt es keine zusaetzlichen Muster.")
                .isEmpty();
        assertThat(taintTracking.enabled())
                .describedAs("Taint-Tracking darf nicht ohne explizite Freigabe aktiv sein.")
                .isFalse();
        assertThat(taintTracking.approvalTtl())
                .describedAs("Standard-Gueltigkeit einer Freigabe ist 5 Minuten.")
                .isEqualTo(TaintTrackingProperties.DEFAULT_APPROVAL_TTL);
        assertThat(taintTracking.writeTools())
                .describedAs("Ohne explizite Konfiguration gibt es keine zusaetzlichen schreibenden Tools.")
                .isEmpty();
        assertThat(webhookVerification.verification())
                .describedAs("Webhook-Verifikation muss standardmaessig fail-closed (required) sein.")
                .isEqualTo(WebhookVerificationProperties.Mode.REQUIRED);
        assertThat(webhookVerification.timestampTolerance())
                .describedAs("Standard-Toleranz fuer Webhook-Zeitstempel ist 5 Minuten.")
                .isEqualTo(WebhookVerificationProperties.DEFAULT_TIMESTAMP_TOLERANCE);
        assertThat(webhookVerification.maxBodyBytes())
                .describedAs("Standard-Payloadlimit fuer Webhooks ist 1 MiB.")
                .isEqualTo(WebhookVerificationProperties.DEFAULT_MAX_BODY_BYTES);
        assertThat(audit.enabled())
                .describedAs("Audit-Ledger darf nicht ohne explizite Freigabe aktiv sein.")
                .isFalse();
        assertThat(audit.retentionDays())
                .describedAs("Ohne Konfiguration bleibt das Audit-Ledger unbegrenzt aufbewahrt.")
                .isZero();
        assertThat(mcpConsent.isRequired())
                .describedAs("MCP-Freigabe muss standardmaessig fail-closed (required) sein.")
                .isTrue();
        assertThat(mcpConsent.autoApproveServers())
                .describedAs("Ohne explizite Konfiguration wird kein MCP-Server automatisch freigegeben.")
                .isEmpty();
    }

    @Test
    void pluginAndToolDefaultsAreDenyByDefault() {
        assertThat(pluginRuntime.enabled())
                .describedAs("Plugin-Laufzeit (Node-Sidecar) darf nicht ohne Freigabe starten.")
                .isFalse();
        assertThat(pluginRuntime.allow())
                .describedAs("Keine Plugin-Operation-Freigaben ohne explizite Konfiguration.")
                .isEmpty();
        assertThat(pluginRuntime.allowedEnvironmentVariables())
                .describedAs("Node-Sidecar erbt ohne explizite Allowlist keine Host-Variablen.")
                .isEmpty();
        assertThat(shellTool.allowedEnvironmentVariables())
                .describedAs("Shell-Werkzeug erbt ohne explizite Allowlist keine Host-Variablen.")
                .isEmpty();
        assertThat(sandbox.enabled())
                .describedAs("Sandbox darf nicht ohne explizite Freigabe aktiv sein (No-op).")
                .isFalse();
        assertThat(sandbox.shell().workdirRoots())
                .describedAs("Ohne explizite Konfiguration gilt nur das konfigurierte Arbeitsverzeichnis.")
                .isEmpty();
        assertThat(sandbox.shell().allowCommands())
                .describedAs("Ohne explizite Allowlist ist kein Shell-Befehl erlaubt (fail-closed).")
                .isEmpty();
        assertThat(sandbox.shell().envAllowlist())
                .describedAs("Shell-Sandbox erbt ohne explizite Allowlist keine Host-Variablen.")
                .isEmpty();
        assertThat(toolPolicy.allow())
                .describedAs("Tool-Allowliste muss ohne Voreinträge ausgeliefert werden.")
                .isEmpty();
        assertThat(toolPolicy.deny())
                .describedAs("Tool-Denyliste muss ohne Voreinträge ausgeliefert werden.")
                .isEmpty();
    }
}