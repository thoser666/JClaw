package biz.brumm;

import biz.brumm.config.ClawAgentProperties;
import biz.brumm.config.SkillProperties;
import biz.brumm.domain.port.in.ExecuteTaskUseCase;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.infrastructure.adapter.in.web.TaskRestController;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1"
})
class JClawApplicationTests {

    @Autowired
    private ExecuteTaskUseCase executeTaskUseCase;

    @Autowired
    private AiProviderPort aiProviderPort;

    @Autowired
    private TaskRestController taskRestController;

    @Autowired
    private ChatMemory chatMemory;

    @Autowired
    private ClawAgentProperties clawAgentProperties;

    @Autowired
    private SkillProperties skillProperties;

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void contextLoads() {
        assertThat(executeTaskUseCase).isNotNull();
        assertThat(aiProviderPort).isNotNull();
        assertThat(taskRestController).isNotNull();
        assertThat(chatMemory).isNotNull();
        assertThat(clawAgentProperties).isNotNull();
    }

    @Test
    void agentPropertiesAreBoundFromConfiguration() {
        assertThat(clawAgentProperties.maxIterations()).isEqualTo(8);
        assertThat(clawAgentProperties.maxHistoryMessages()).isEqualTo(10);
    }

    @Test
    void skillPropertiesUseDefaults() {
        assertThat(skillProperties.dir()).isEqualTo("./skills");
        assertThat(skillProperties.enabled()).isEmpty();
    }

    @Test
    void schemaMigrationIsWiredAndApplied() {
        assertThat(flyway.info().current()).isNotNull();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("9");
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'SESSION'", Integer.class))
                .isEqualTo(1);
        // V2: Token-Zaehler pro Session.
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = 'SESSION' "
                        + "AND COLUMN_NAME IN ('PROMPT_TOKENS', 'COMPLETION_TOKENS')", Integer.class))
                .isEqualTo(2);
        // V3: Audit-Tabellen.
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME IN ('AUDIT_EVENT', 'AUDIT_ANCHOR')",
                Integer.class))
                .isEqualTo(2);
        // V4: Aufrufer-Kontext fuer Hintergrundarbeit (P4-31).
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE "
                        + "(TABLE_NAME = 'CRON_JOB' AND COLUMN_NAME = 'CALLER_CONTEXT') OR "
                        + "(TABLE_NAME = 'BACKGROUND_TASK' AND COLUMN_NAME = 'CALLER_CONTEXT') OR "
                        + "(TABLE_NAME = 'FOLLOW_UP' AND COLUMN_NAME = 'CALLER_CONTEXT') OR "
                        + "(TABLE_NAME = 'API_KEY' AND COLUMN_NAME = 'ROLE')",
                Integer.class))
                .isEqualTo(4);
        // V5: Run-History und Automation-Claims (P4-27/P4-30).
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME IN ('AGENT_RUN', 'AUTOMATION_RUN')",
                Integer.class))
                .isEqualTo(2);
        // V6: persistente Operator-Freigaben (Issue #61).
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'TOOL_APPROVAL'",
                Integer.class))
                .isEqualTo(1);
        // V8: dauerhafte Channel-Zustellung und Befehls-Journale (P4-44).
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME IN "
                        + "('CHANNEL_DELIVERY', 'BROWSER_RELAY', 'BROWSER_COMMAND', "
                        + "'COMPUTER_USE_SESSION', 'COMPUTER_USE_COMMAND')",
                Integer.class))
                .isEqualTo(5);
        // V9: Lease-Ablauf fuer abgeholte Befehle.
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE "
                        + "(TABLE_NAME = 'BROWSER_COMMAND' AND COLUMN_NAME = 'LEASE_EXPIRES_AT') OR "
                        + "(TABLE_NAME = 'COMPUTER_USE_COMMAND' AND COLUMN_NAME = 'LEASE_EXPIRES_AT')",
                Integer.class))
                .isEqualTo(2);
    }

    @Test
    void chatMemoryWindowMatchesConfiguredHistoryLimit() {
        for (int i = 0; i < 12; i++) {
            chatMemory.add("cfg-test", List.of(new UserMessage("Nachricht " + i)));
        }

        assertThat(chatMemory.get("cfg-test")).hasSize(10);
        assertThat(chatMemory.get("cfg-test").get(0).getText()).isEqualTo("Nachricht 2");
    }

}
