package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.config.AuditProperties;
import biz.brumm.config.GuardrailProperties;
import biz.brumm.domain.model.AuditAnchor;
import biz.brumm.domain.model.AuditChain;
import biz.brumm.domain.model.AuditDraft;
import biz.brumm.domain.model.AuditEvent;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.AuditPage;
import biz.brumm.domain.model.AuditQuery;
import biz.brumm.domain.model.AuditVerification;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.CredentialLeakGuard;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class H2AuditLedgerTest {

    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;
    private H2AuditLedger ledger;

    @BeforeEach
    void setUp() {
        String url = "jdbc:h2:mem:audit_" + UUID.randomUUID().toString().replace("-", "")
                + ";DB_CLOSE_DELAY=-1";
        dataSource = new DriverManagerDataSource(url, "sa", "");
        migrate(dataSource);
        jdbc = new JdbcTemplate(dataSource);
        ledger = new H2AuditLedger(jdbc);
    }

    private static void migrate(DriverManagerDataSource ds) {
        Flyway.configure()
                .dataSource(ds)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load()
                .migrate();
    }

    private AuditEvent append(String eventType, AuditOutcome outcome, String actor, String target,
                              Instant timestamp, Map<String, String> metadata) {
        return ledger.append(new AuditDraft(timestamp, actor, "session-1", eventType, target, outcome, metadata));
    }

    private List<AuditEvent> seedThree() {
        List<AuditEvent> events = new ArrayList<>();
        events.add(append("tool.call", AuditOutcome.ALLOWED, "agent", "tool-a", NOW, Map.of("step", "1")));
        events.add(append("tool.call", AuditOutcome.BLOCKED, "agent", "tool-b", NOW.plusSeconds(1), Map.of("step", "2")));
        events.add(append("remote_control.access", AuditOutcome.ALLOWED, "token:1", "/path", NOW.plusSeconds(2),
                Map.of("step", "3")));
        return events;
    }

    @Test
    void appendBuildsSequentialHashChainAndVerificationPasses() {
        List<AuditEvent> events = seedThree();

        assertThat(events).extracting(AuditEvent::sequence).containsExactly(1L, 2L, 3L);
        assertThat(events.get(0).prevHash()).isEqualTo(AuditChain.GENESIS_HASH);
        assertThat(events.get(1).prevHash()).isEqualTo(events.get(0).entryHash());
        assertThat(events.get(2).prevHash()).isEqualTo(events.get(1).entryHash());
        assertThat(events).allSatisfy(event -> assertThat(event.entryHash()).matches("[0-9a-f]{64}"));

        AuditAnchor anchor = ledger.anchor();
        assertThat(anchor.lastSequence()).isEqualTo(3);
        assertThat(anchor.lastHash()).isEqualTo(events.get(2).entryHash());
        assertThat(anchor.prunedThroughSequence()).isZero();
        assertThat(anchor.prunedThroughHash()).isEqualTo(AuditChain.GENESIS_HASH);

        AuditVerification verification = AuditChain.verify(anchor, ledger.findAllOrdered());
        assertThat(verification.valid()).isTrue();
        assertThat(verification.checkedEvents()).isEqualTo(3);
    }

    @Test
    void ledgerPersistsAcrossRestartAndContinuesChain(@TempDir Path tempDir) {
        String url = "jdbc:h2:file:" + tempDir.resolve("auditdb").toAbsolutePath().toString().replace('\\', '/')
                + ";DB_CLOSE_DELAY=-1";
        DriverManagerDataSource firstDs = new DriverManagerDataSource(url, "sa", "");
        migrate(firstDs);
        H2AuditLedger first = new H2AuditLedger(new JdbcTemplate(firstDs));
        AuditEvent firstEvent = first.append(new AuditDraft(NOW, "system", null, "auth.failed",
                "/api", AuditOutcome.BLOCKED, Map.of("reason", "invalid_token")));
        AuditEvent secondEvent = first.append(new AuditDraft(NOW.plusSeconds(1), "system", null, "tool.call",
                "t", AuditOutcome.ALLOWED, Map.of()));

        DriverManagerDataSource secondDs = new DriverManagerDataSource(url, "sa", "");
        H2AuditLedger restarted = new H2AuditLedger(new JdbcTemplate(secondDs));

        assertThat(restarted.findAllOrdered()).hasSize(2);
        assertThat(restarted.anchor().lastHash()).isEqualTo(secondEvent.entryHash());
        AuditEvent third = restarted.append(new AuditDraft(NOW.plusSeconds(2), "system", null, "config.apply",
                "openclaw.json", AuditOutcome.ALLOWED, Map.of()));

        assertThat(third.sequence()).isEqualTo(3);
        assertThat(third.prevHash()).isEqualTo(secondEvent.entryHash());
        assertThat(firstEvent.sequence()).isEqualTo(1);
        assertThat(AuditChain.verify(restarted.anchor(), restarted.findAllOrdered()).valid()).isTrue();
    }

    @Test
    void parallelAppendsProduceContiguousValidChain() throws Exception {
        int threads = 8;
        int perThread = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                int worker = t;
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        ledger.append(new AuditDraft(Instant.now(), "worker-" + worker, "s-" + worker,
                                "tool.call", "t-" + worker, AuditOutcome.ALLOWED,
                                Map.of("worker", String.valueOf(worker), "iteration", String.valueOf(i))));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        List<AuditEvent> events = ledger.findAllOrdered();
        assertThat(events).hasSize(threads * perThread);
        for (int i = 0; i < events.size(); i++) {
            assertThat(events.get(i).sequence()).isEqualTo(i + 1L);
        }
        assertThat(AuditChain.verify(ledger.anchor(), events).valid()).isTrue();
    }

    @Test
    void queryAppliesAllFiltersAndPagination() {
        append("tool.call", AuditOutcome.ALLOWED, "alice", "a", Instant.parse("2026-01-01T00:00:00Z"), Map.of());
        append("auth.failed", AuditOutcome.BLOCKED, "bob", "b", Instant.parse("2026-01-02T00:00:00Z"), Map.of());
        append("remote_control.access", AuditOutcome.BLOCKED, "alice", "c",
                Instant.parse("2026-01-03T00:00:00Z"), Map.of());
        append("auth.token_created", AuditOutcome.ALLOWED, "alice", "d",
                Instant.parse("2026-01-04T00:00:00Z"), Map.of());

        AuditPage byRangeAndActor = ledger.query(AuditQuery.of(
                Instant.parse("2026-01-02T00:00:00Z"), Instant.parse("2026-01-04T00:00:00Z"),
                null, null, "alice", 0, 50));
        assertThat(byRangeAndActor.totalElements()).isEqualTo(2);
        assertThat(byRangeAndActor.events()).extracting(AuditEvent::sequence).containsExactly(4L, 3L);

        assertThat(ledger.query(AuditQuery.of(null, null, "auth.failed", null, null, null, null))
                .events()).extracting(AuditEvent::sequence).containsExactly(2L);
        assertThat(ledger.query(AuditQuery.of(null, null, null, AuditOutcome.BLOCKED, null, null, null))
                .events()).extracting(AuditEvent::sequence).containsExactly(3L, 2L);

        AuditPage page0 = ledger.query(AuditQuery.of(null, null, null, null, null, 0, 2));
        assertThat(page0.totalElements()).isEqualTo(4);
        assertThat(page0.totalPages()).isEqualTo(2);
        assertThat(page0.events()).extracting(AuditEvent::sequence).containsExactly(4L, 3L);

        AuditPage page1 = ledger.query(AuditQuery.of(null, null, null, null, null, 1, 2));
        assertThat(page1.events()).extracting(AuditEvent::sequence).containsExactly(2L, 1L);

        AuditPage beyond = ledger.query(AuditQuery.of(null, null, null, null, null, 5, 2));
        assertThat(beyond.events()).isEmpty();
        assertThat(beyond.totalElements()).isEqualTo(4);
    }

    @Test
    void queryRejectsInvalidBoundsAndPagination() {
        Instant from = Instant.parse("2026-01-02T00:00:00Z");
        Instant to = Instant.parse("2026-01-01T00:00:00Z");
        assertThatThrownBy(() -> AuditQuery.of(from, to, null, null, null, 0, 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("from");
        assertThatThrownBy(() -> AuditQuery.of(null, null, null, null, null, -1, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuditQuery.of(null, null, null, null, null, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuditQuery.of(null, null, null, null, null, 0, AuditQuery.MAX_SIZE + 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void modifiedEventIsDetected() {
        seedThree();

        jdbc.update("UPDATE audit_event SET target = ? WHERE sequence = 2", "manipuliert");

        AuditVerification verification = AuditChain.verify(ledger.anchor(), ledger.findAllOrdered());
        assertThat(verification.valid()).isFalse();
        assertThat(verification.failure()).contains("Manipulation").contains("2");
    }

    @Test
    void deletedMiddleEventIsDetected() {
        seedThree();

        jdbc.update("DELETE FROM audit_event WHERE sequence = 2");

        AuditVerification verification = AuditChain.verify(ledger.anchor(), ledger.findAllOrdered());
        assertThat(verification.valid()).isFalse();
        assertThat(verification.failure()).contains("Sequenzluecke");
    }

    @Test
    void reorderedEventsAreDetected() {
        seedThree();

        jdbc.update("UPDATE audit_event SET sequence = -2 WHERE sequence = 2");
        jdbc.update("UPDATE audit_event SET sequence = 2 WHERE sequence = 3");
        jdbc.update("UPDATE audit_event SET sequence = 3 WHERE sequence = -2");

        AuditVerification verification = AuditChain.verify(ledger.anchor(), ledger.findAllOrdered());
        assertThat(verification.valid()).isFalse();
    }

    @Test
    void truncatedTailIsDetectedByAnchor() {
        seedThree();

        jdbc.update("DELETE FROM audit_event WHERE sequence = 3");

        AuditVerification verification = AuditChain.verify(ledger.anchor(), ledger.findAllOrdered());
        assertThat(verification.valid()).isFalse();
        assertThat(verification.failure()).contains("fehlen am Ende").contains("3");
    }

    @Test
    void tamperedOutcomeAndAnchorAreDetected() {
        seedThree();

        jdbc.update("UPDATE audit_event SET outcome = 'BOGUS' WHERE sequence = 1");
        AuditVerification outcomeCheck = AuditChain.verify(ledger.anchor(), ledger.findAllOrdered());
        assertThat(outcomeCheck.valid()).isFalse();
        assertThat(outcomeCheck.failure()).contains("Manipulation");
    }

    @Test
    void tamperedAnchorHashIsDetected() {
        seedThree();

        jdbc.update("UPDATE audit_anchor SET last_hash = ? WHERE id = 1", AuditChain.GENESIS_HASH);

        AuditVerification verification = AuditChain.verify(ledger.anchor(), ledger.findAllOrdered());
        assertThat(verification.valid()).isFalse();
        assertThat(verification.failure()).contains("Anchor-Hash");
    }

    @Test
    void retentionRemovesPrefixAndKeepsChainVerifiable() {
        AuditService service = new AuditService(ledger, new AuditProperties(true, 30),
                new CredentialLeakGuard(new GuardrailProperties(false, List.of(), List.of()), null));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        AuditEvent old1 = append("tool.call", AuditOutcome.ALLOWED, "system", "old-1", now.minus(40, ChronoUnit.DAYS),
                Map.of());
        AuditEvent old2 = append("tool.call", AuditOutcome.ALLOWED, "system", "old-2", now.minus(35, ChronoUnit.DAYS),
                Map.of());
        AuditEvent fresh = append("tool.call", AuditOutcome.ALLOWED, "system", "fresh", now, Map.of());

        int removed = service.pruneExpired();

        assertThat(removed).isEqualTo(2);
        AuditAnchor anchor = ledger.anchor();
        assertThat(anchor.prunedThroughSequence()).isEqualTo(2);
        assertThat(anchor.prunedThroughHash()).isEqualTo(old2.entryHash());
        assertThat(old1.sequence()).isEqualTo(1);
        List<AuditEvent> remaining = ledger.findAllOrdered();
        assertThat(remaining).extracting(AuditEvent::sequence).containsExactly(3L, 4L);
        assertThat(remaining.get(1).eventType()).isEqualTo(AuditEventTypes.AUDIT_RETENTION);
        assertThat(remaining.get(1).metadata()).containsEntry("removed", "2");
        assertThat(remaining.get(1).prevHash()).isEqualTo(fresh.entryHash());

        AuditVerification verification = service.verify();
        assertThat(verification.valid()).isTrue();
        assertThat(verification.firstSequence()).isEqualTo(3);
        assertThat(verification.lastSequence()).isEqualTo(4);
        assertThat(service.pruneExpired()).isZero();
    }

    @Test
    void pruneThroughValidatesSequenceAndHash() {
        List<AuditEvent> events = seedThree();
        String firstHash = events.get(0).entryHash();
        String thirdHash = events.get(2).entryHash();

        assertThatThrownBy(() -> ledger.pruneThrough(1, "falscher-hash"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Hash");
        assertThatThrownBy(() -> ledger.pruneThrough(99, thirdHash))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Anchor");

        ledger.pruneThrough(1, firstHash);
        assertThatThrownBy(() -> ledger.pruneThrough(1, firstHash))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bereits bereinigt");
        assertThat(ledger.anchor().prunedThroughSequence()).isEqualTo(1);
        assertThat(AuditChain.verify(ledger.anchor(), ledger.findAllOrdered()).valid()).isTrue();
    }

    @Test
    void appendWithoutTimestampAndNullMetadataWorks() {
        AuditEvent event = ledger.append(new AuditDraft(null, null, null, "tool.call",
                null, null, null));

        assertThat(event.sequence()).isEqualTo(1);
        assertThat(event.timestamp()).isNotNull();
        assertThat(event.outcome()).isEqualTo(AuditOutcome.FAILED);
        assertThat(event.metadataJson()).isEqualTo("{}");
        assertThat(AuditChain.verify(ledger.anchor(), ledger.findAllOrdered()).valid()).isTrue();
    }
}
