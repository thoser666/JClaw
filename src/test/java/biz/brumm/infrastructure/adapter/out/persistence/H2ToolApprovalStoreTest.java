package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.TaintSourceKind;
import biz.brumm.domain.model.ToolApprovalRequest;
import biz.brumm.domain.model.ToolApprovalStatus;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class H2ToolApprovalStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    private static final Instant EXPIRES = NOW.plusSeconds(300);

    private H2ToolApprovalStore store;

    @BeforeEach
    void setUp() {
        String url = "jdbc:h2:mem:approval_" + UUID.randomUUID().toString().replace("-", "")
                + ";DB_CLOSE_DELAY=-1";
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, "sa", "");
        migrate(dataSource);
        store = new H2ToolApprovalStore(new JdbcTemplate(dataSource));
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

    private static ToolApprovalRequest pending(String id, String runId, String toolName, String hash) {
        List<TaintSource> sources = List.of(
                new TaintSource(TaintSourceKind.WEB, "web_fetch", NOW, "example.com"));
        return ToolApprovalRequest.pending(id, runId, toolName, hash, "{\"cmd\":\"echo hi\"}",
                sources, NOW, EXPIRES);
    }

    @Test
    void savesAndReadsRequestWithTaintSources() {
        store.save(pending("a1", "run-1", "runCommand", "hash-1"));

        ToolApprovalRequest loaded = store.findById("a1").orElseThrow();

        assertThat(loaded.runId()).isEqualTo("run-1");
        assertThat(loaded.toolName()).isEqualTo("runCommand");
        assertThat(loaded.argumentHash()).isEqualTo("hash-1");
        assertThat(loaded.argumentSummary()).isEqualTo("{\"cmd\":\"echo hi\"}");
        assertThat(loaded.status()).isEqualTo(ToolApprovalStatus.PENDING);
        assertThat(loaded.createdAt()).isEqualTo(NOW);
        assertThat(loaded.expiresAt()).isEqualTo(EXPIRES);
        assertThat(loaded.taintSources()).singleElement().satisfies(source -> {
            assertThat(source.kind()).isEqualTo(TaintSourceKind.WEB);
            assertThat(source.reference()).isEqualTo("example.com");
        });
        assertThat(store.findByStatus(ToolApprovalStatus.PENDING)).hasSize(1);
        assertThat(store.findLatest("run-1", "runCommand", "hash-1", ToolApprovalStatus.PENDING)).isPresent();
        assertThat(store.findLatest("run-2", "runCommand", "hash-1", ToolApprovalStatus.PENDING)).isEmpty();
    }

    @Test
    void transitionIsAtomicAndApprovalIsSingleUse() {
        store.save(pending("a1", "run-1", "runCommand", "hash-1"));

        assertThat(store.transition("a1", ToolApprovalStatus.PENDING, ToolApprovalStatus.APPROVED,
                "token:op", NOW.plusSeconds(10))).isTrue();
        assertThat(store.transition("a1", ToolApprovalStatus.PENDING, ToolApprovalStatus.REJECTED,
                "token:op", NOW.plusSeconds(11))).isFalse();

        assertThat(store.markUsed("a1", NOW.plusSeconds(20))).isTrue();
        assertThat(store.markUsed("a1", NOW.plusSeconds(21))).isFalse();

        ToolApprovalRequest used = store.findById("a1").orElseThrow();
        assertThat(used.status()).isEqualTo(ToolApprovalStatus.USED);
        assertThat(used.decidedBy()).isEqualTo("token:op");
        assertThat(used.usedAt()).isEqualTo(NOW.plusSeconds(20));
    }

    @Test
    void pendingAndApprovedRequestsSurviveRestartWithoutAutoExecution(@TempDir Path dir) {
        String fileUrl = "jdbc:h2:file:" + dir.resolve("approvals").toAbsolutePath().toString().replace('\\', '/')
                + ";DB_CLOSE_DELAY=-1";
        DriverManagerDataSource firstDs = new DriverManagerDataSource(fileUrl, "sa", "");
        migrate(firstDs);
        H2ToolApprovalStore first = new H2ToolApprovalStore(new JdbcTemplate(firstDs));
        first.save(pending("pending-1", "run-1", "runCommand", "hash-1"));
        first.save(pending("approved-1", "run-2", "writeFile", "hash-2"));
        first.transition("approved-1", ToolApprovalStatus.PENDING, ToolApprovalStatus.APPROVED,
                "token:op", NOW.plusSeconds(10));

        DriverManagerDataSource secondDs = new DriverManagerDataSource(fileUrl, "sa", "");
        H2ToolApprovalStore restarted = new H2ToolApprovalStore(new JdbcTemplate(secondDs));

        ToolApprovalRequest pending = restarted.findById("pending-1").orElseThrow();
        ToolApprovalRequest approved = restarted.findById("approved-1").orElseThrow();
        assertThat(pending.status()).isEqualTo(ToolApprovalStatus.PENDING);
        assertThat(pending.usedAt()).isNull();
        assertThat(approved.status()).isEqualTo(ToolApprovalStatus.APPROVED);
        assertThat(approved.decidedBy()).isEqualTo("token:op");
        assertThat(approved.usedAt()).isNull();
        assertThat(restarted.findLatest("run-2", "writeFile", "hash-2", ToolApprovalStatus.APPROVED)).isPresent();
    }
}
