package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.McpConsentStatus;
import biz.brumm.domain.model.McpServerConsent;
import biz.brumm.domain.model.McpToolConsent;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class H2McpConsentStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");

    private H2McpConsentStore store;

    @BeforeEach
    void setUp() {
        String url = "jdbc:h2:mem:mcp_consent_" + UUID.randomUUID().toString().replace("-", "")
                + ";DB_CLOSE_DELAY=-1";
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, "sa", "");
        migrate(dataSource);
        store = new H2McpConsentStore(new JdbcTemplate(dataSource));
    }

    private static void migrate(DriverManagerDataSource dataSource) {
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load()
                .migrate();
    }

    @Test
    void savesUpdatesAndListsServerAndToolConsents() {
        store.saveServer(new McpServerConsent("math", McpConsentStatus.PENDING, null, null));
        store.saveTool(new McpToolConsent("math_add", "math", McpConsentStatus.PENDING, null, null));

        assertThat(store.findServer("math").orElseThrow().status()).isEqualTo(McpConsentStatus.PENDING);
        assertThat(store.findTool("math_add").orElseThrow().status()).isEqualTo(McpConsentStatus.PENDING);

        store.saveServer(new McpServerConsent("math", McpConsentStatus.APPROVED, NOW, "token:op"));
        store.saveTool(new McpToolConsent("math_add", "math", McpConsentStatus.APPROVED, NOW, "token:op"));
        store.saveServer(new McpServerConsent("alpha", McpConsentStatus.REJECTED, NOW, "token:admin"));

        McpServerConsent server = store.findServer("math").orElseThrow();
        McpToolConsent tool = store.findTool("math_add").orElseThrow();
        assertThat(server.status()).isEqualTo(McpConsentStatus.APPROVED);
        assertThat(server.decidedAt()).isEqualTo(NOW);
        assertThat(server.decidedBy()).isEqualTo("token:op");
        assertThat(tool.serverId()).isEqualTo("math");
        assertThat(tool.status()).isEqualTo(McpConsentStatus.APPROVED);
        assertThat(tool.decidedBy()).isEqualTo("token:op");
        assertThat(store.findAllServers()).extracting(McpServerConsent::serverId)
                .containsExactly("alpha", "math");
        assertThat(store.findAllTools()).extracting(McpToolConsent::toolName).containsExactly("math_add");
        assertThat(store.findServer("missing")).isEmpty();
        assertThat(store.findTool("missing")).isEmpty();
    }

    @Test
    void statusesSurviveRestartWithoutAutoApproval(@TempDir Path dir) {
        String fileUrl = "jdbc:h2:file:" + dir.resolve("mcp-consent").toAbsolutePath().toString().replace('\\', '/')
                + ";DB_CLOSE_DELAY=-1";
        DriverManagerDataSource firstDs = new DriverManagerDataSource(fileUrl, "sa", "");
        migrate(firstDs);
        H2McpConsentStore first = new H2McpConsentStore(new JdbcTemplate(firstDs));
        first.saveServer(new McpServerConsent("math", McpConsentStatus.PENDING, null, null));
        first.saveServer(new McpServerConsent("rejected", McpConsentStatus.REJECTED, NOW, "token:op"));
        first.saveTool(new McpToolConsent("math_add", "math", McpConsentStatus.PENDING, null, null));
        first.saveTool(new McpToolConsent("math_read", "math", McpConsentStatus.APPROVED, NOW, "token:op"));

        DriverManagerDataSource secondDs = new DriverManagerDataSource(fileUrl, "sa", "");
        H2McpConsentStore restarted = new H2McpConsentStore(new JdbcTemplate(secondDs));

        assertThat(restarted.findServer("math").orElseThrow().status()).isEqualTo(McpConsentStatus.PENDING);
        assertThat(restarted.findServer("rejected").orElseThrow().status()).isEqualTo(McpConsentStatus.REJECTED);
        assertThat(restarted.findTool("math_add").orElseThrow().status()).isEqualTo(McpConsentStatus.PENDING);
        assertThat(restarted.findTool("math_read").orElseThrow().status()).isEqualTo(McpConsentStatus.APPROVED);
        assertThat(restarted.findServer("rejected").orElseThrow().decidedAt()).isEqualTo(NOW);
    }
}
