package biz.brumm.domain.model;

/** Feste Ereignistypen des Audit-Ledgers. */
public final class AuditEventTypes {

    public static final String AUTH_TOKEN_CREATED = "auth.token_created";
    public static final String AUTH_TOKEN_DELETED = "auth.token_deleted";
    public static final String AUTH_FAILED = "auth.failed";
    public static final String REMOTE_CONTROL_ACCESS = "remote_control.access";
    public static final String TOOL_CALL = "tool.call";
    public static final String PLUGIN_LOAD = "plugin.load";
    public static final String SECRET_EGRESS_BLOCKED = "secret_egress.blocked";
    public static final String PROMPT_INJECTION_DECISION = "prompt_injection.decision";
    public static final String AGENT_BUDGET_EXCEEDED = "agent.budget_exceeded";
    public static final String CONFIG_APPLY = "config.apply";
    public static final String CHANNEL_BINDING_CREATED = "channel.binding_created";
    public static final String CHANNEL_BINDING_DELETED = "channel.binding_deleted";
    public static final String CHANNEL_WEBHOOK_REJECTED = "channel.webhook_rejected";
    public static final String AUDIT_RETENTION = "audit.retention";
    public static final String TAINT_APPROVAL_REQUESTED = "taint.approval_requested";
    public static final String TAINT_APPROVAL_GRANTED = "taint.approval_granted";
    public static final String TAINT_APPROVAL_REJECTED = "taint.approval_rejected";
    public static final String TAINT_APPROVAL_EXPIRED = "taint.approval_expired";
    public static final String TAINT_TOOL_BLOCKED = "taint.tool_blocked";
    public static final String TAINT_TOOL_EXECUTED = "taint.tool_executed";
    public static final String RATE_LIMIT_EXCEEDED = "rate_limit.exceeded";
    public static final String MCP_CONSENT_GRANTED = "mcp.consent.granted";
    public static final String MCP_CONSENT_REVOKED = "mcp.consent.revoked";
    public static final String MCP_CONSENT_BLOCKED = "mcp.consent.blocked";
    public static final String SANDBOX_BLOCKED = "sandbox.blocked";

    private AuditEventTypes() {
    }
}
