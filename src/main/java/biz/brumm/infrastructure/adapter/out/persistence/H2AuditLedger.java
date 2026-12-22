package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.AuditAnchor;
import biz.brumm.domain.model.AuditChain;
import biz.brumm.domain.model.AuditDraft;
import biz.brumm.domain.model.AuditEvent;
import biz.brumm.domain.model.AuditMetadataJson;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.AuditPage;
import biz.brumm.domain.model.AuditQuery;
import biz.brumm.domain.port.out.AuditLedger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/**
 * H2-Adapter des Audit-Ledgers. Appends laufen unter einer JVM-Sperre und einer
 * Datenbank-Transaktion mit {@code SELECT ... FOR UPDATE} auf der Anchor-Zeile, damit
 * parallele Schreiber eine lueckenlose Sequenz und eine gueltige Hash-Kette erhalten.
 */
@Repository
public class H2AuditLedger implements AuditLedger {

    private static final String EVENT_COLUMNS =
            "sequence, occurred_at, actor, session_id, event_type, target, outcome, "
                    + "metadata_json, prev_hash, entry_hash";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate txTemplate;
    private final ReentrantLock writeLock = new ReentrantLock();

    @Autowired
    public H2AuditLedger(JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this(jdbc, new TransactionTemplate(txManager));
    }

    public H2AuditLedger(JdbcTemplate jdbc, TransactionTemplate txTemplate) {
        this.jdbc = jdbc;
        this.txTemplate = txTemplate;
    }

    public H2AuditLedger(JdbcTemplate jdbc) {
        this(jdbc, new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource()))));
    }

    @Override
    public AuditEvent append(AuditDraft draft) {
        Instant timestamp = (draft.timestamp() == null ? Instant.now() : draft.timestamp())
                .truncatedTo(ChronoUnit.MICROS);
        String metadataJson = AuditMetadataJson.write(draft.metadata());
        AuditOutcome outcome = draft.outcome() == null ? AuditOutcome.FAILED : draft.outcome();
        writeLock.lock();
        try {
            AuditEvent appended = txTemplate.execute(status -> {
                AuditAnchor anchor = selectAnchorForUpdate();
                long sequence = anchor.lastSequence() + 1;
                String prevHash = anchor.lastHash();
                String entryHash = AuditChain.entryHash(sequence, timestamp, draft.actor(), draft.sessionId(),
                        draft.eventType(), draft.target(), outcome.name(), metadataJson, prevHash);
                jdbc.update("INSERT INTO audit_event (" + EVENT_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        sequence, Timestamp.from(timestamp), draft.actor(), draft.sessionId(), draft.eventType(),
                        draft.target(), outcome.name(), metadataJson, prevHash, entryHash);
                jdbc.update("UPDATE audit_anchor SET last_sequence = ?, last_hash = ? WHERE id = 1",
                        sequence, entryHash);
                return new AuditEvent(sequence, timestamp, draft.actor(), draft.sessionId(), draft.eventType(),
                        draft.target(), outcome, metadataJson, prevHash, entryHash);
            });
            if (appended == null) {
                throw new IllegalStateException("Audit-Append lieferte kein Ergebnis.");
            }
            return appended;
        } finally {
            writeLock.unlock();
        }
    }

    @Override
    public AuditPage query(AuditQuery query) {
        StringBuilder where = new StringBuilder();
        List<Object> args = new ArrayList<>();
        appendCondition(where, args, "occurred_at >= ?", query.from() == null ? null : Timestamp.from(query.from()));
        appendCondition(where, args, "occurred_at <= ?", query.to() == null ? null : Timestamp.from(query.to()));
        appendCondition(where, args, "event_type = ?", query.eventType());
        appendCondition(where, args, "outcome = ?", query.outcome() == null ? null : query.outcome().name());
        appendCondition(where, args, "actor = ?", query.actor());

        String whereClause = where.isEmpty() ? "" : " WHERE " + where;
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM audit_event" + whereClause, Long.class,
                args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(query.size());
        pageArgs.add((long) query.page() * query.size());
        List<AuditEvent> events = jdbc.query(
                "SELECT " + EVENT_COLUMNS + " FROM audit_event" + whereClause
                        + " ORDER BY sequence DESC LIMIT ? OFFSET ?",
                eventMapper(), pageArgs.toArray());
        return new AuditPage(events, query.page(), query.size(), total == null ? 0 : total);
    }

    @Override
    public List<AuditEvent> findAllOrdered() {
        return jdbc.query("SELECT " + EVENT_COLUMNS + " FROM audit_event ORDER BY sequence ASC", eventMapper());
    }

    @Override
    public AuditAnchor anchor() {
        List<AuditAnchor> rows = jdbc.query(
                "SELECT last_sequence, last_hash, pruned_through_sequence, pruned_through_hash "
                        + "FROM audit_anchor WHERE id = 1",
                anchorMapper());
        if (rows.isEmpty()) {
            throw new IllegalStateException("audit_anchor fehlt.");
        }
        return rows.get(0);
    }

    @Override
    public List<AuditEvent> findExpired(Instant cutoff, int limit) {
        return jdbc.query("SELECT " + EVENT_COLUMNS + " FROM audit_event WHERE occurred_at < ? "
                        + "ORDER BY sequence ASC LIMIT ?",
                eventMapper(), Timestamp.from(cutoff), limit);
    }

    @Override
    public void pruneThrough(long sequence, String expectedHash) {
        writeLock.lock();
        try {
            txTemplate.execute(status -> {
                AuditAnchor anchor = selectAnchorForUpdate();
                if (sequence <= anchor.prunedThroughSequence()) {
                    throw new IllegalArgumentException("Sequenz bereits bereinigt: " + sequence);
                }
                if (sequence > anchor.lastSequence()) {
                    throw new IllegalArgumentException("Sequenz liegt hinter dem Anchor: " + sequence);
                }
                List<String> hashes = jdbc.query("SELECT entry_hash FROM audit_event WHERE sequence = ?",
                        (rs, rowNum) -> rs.getString(1), sequence);
                if (hashes.isEmpty() || !hashes.get(0).equals(expectedHash)) {
                    throw new IllegalArgumentException("Ereignis-Hash passt nicht zur Sequenz " + sequence + ".");
                }
                jdbc.update("DELETE FROM audit_event WHERE sequence <= ?", sequence);
                jdbc.update("UPDATE audit_anchor SET pruned_through_sequence = ?, pruned_through_hash = ? "
                        + "WHERE id = 1", sequence, expectedHash);
                return null;
            });
        } finally {
            writeLock.unlock();
        }
    }

    private AuditAnchor selectAnchorForUpdate() {
        List<AuditAnchor> rows = jdbc.query(
                "SELECT last_sequence, last_hash, pruned_through_sequence, pruned_through_hash "
                        + "FROM audit_anchor WHERE id = 1 FOR UPDATE",
                anchorMapper());
        if (rows.isEmpty()) {
            throw new IllegalStateException("audit_anchor fehlt.");
        }
        return rows.get(0);
    }

    private static void appendCondition(StringBuilder where, List<Object> args, String condition, Object value) {
        if (value == null) {
            return;
        }
        if (!where.isEmpty()) {
            where.append(" AND ");
        }
        where.append(condition);
        args.add(value);
    }

    private static RowMapper<AuditAnchor> anchorMapper() {
        return (rs, rowNum) -> new AuditAnchor(
                rs.getLong("last_sequence"),
                rs.getString("last_hash"),
                rs.getLong("pruned_through_sequence"),
                rs.getString("pruned_through_hash"));
    }

    private static RowMapper<AuditEvent> eventMapper() {
        return (rs, rowNum) -> {
            AuditOutcome outcome = parseOutcome(rs);
            return new AuditEvent(
                    rs.getLong("sequence"),
                    rs.getTimestamp("occurred_at").toInstant(),
                    rs.getString("actor"),
                    rs.getString("session_id"),
                    rs.getString("event_type"),
                    rs.getString("target"),
                    outcome,
                    rs.getString("metadata_json"),
                    rs.getString("prev_hash"),
                    rs.getString("entry_hash"));
        };
    }

    /** Ein manipuliertes/ungueltiges Ergebnis wird als {@code null} gelesen und faellt in der Verifikation auf. */
    private static AuditOutcome parseOutcome(ResultSet rs) throws SQLException {
        String raw = rs.getString("outcome");
        if (raw == null) {
            return null;
        }
        try {
            return AuditOutcome.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
