package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.AutomationRun;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.port.out.AutomationRunStore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * H2-Persistenz der Automation-Claims (Tabelle {@code automation_run}, P4-30).
 */
@Repository
public class H2AutomationRunStore implements AutomationRunStore {

    private static final String SELECT_COLUMNS = "run_key, kind, ref_id, status, started_at, finished_at";

    private final JdbcTemplate jdbc;

    public H2AutomationRunStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean claim(AutomationRun run) {
        try {
            jdbc.update("INSERT INTO automation_run (" + SELECT_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?)",
                    run.runKey(), run.kind().name(), run.refId(), run.status().name(),
                    toTimestamp(run.startedAt()), toTimestamp(run.finishedAt()));
            return true;
        } catch (DataIntegrityViolationException _) {
            return false;
        }
    }

    @Override
    public void finish(String runKey, RunStatus status, Instant finishedAt) {
        jdbc.update("UPDATE automation_run SET status = ?, finished_at = ? WHERE run_key = ?",
                status.name(), toTimestamp(finishedAt), runKey);
    }

    @Override
    public void release(String runKey) {
        jdbc.update("DELETE FROM automation_run WHERE run_key = ?", runKey);
    }

    @Override
    public Optional<AutomationRun> findById(String runKey) {
        List<AutomationRun> results = jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM automation_run WHERE run_key = ?", rowMapper(), runKey);
        return results.stream().findFirst();
    }

    @Override
    public List<AutomationRun> findRecent(int limit) {
        return jdbc.query("SELECT " + SELECT_COLUMNS + " FROM automation_run " +
                "ORDER BY started_at DESC, run_key DESC LIMIT ?", rowMapper(), limit);
    }

    @Override
    public int markRunningAsInterrupted(Instant finishedAt) {
        return jdbc.update("UPDATE automation_run SET status = 'INTERRUPTED', finished_at = ? " +
                "WHERE status = 'RUNNING'", toTimestamp(finishedAt));
    }

    @Override
    public int deleteTerminalBefore(Instant cutoff) {
        return jdbc.update("DELETE FROM automation_run WHERE status <> 'RUNNING' " +
                "AND COALESCE(finished_at, started_at) < ?", toTimestamp(cutoff));
    }

    private RowMapper<AutomationRun> rowMapper() {
        return (rs, rowNum) -> new AutomationRun(
                rs.getString("run_key"),
                RunKind.valueOf(rs.getString("kind")),
                rs.getString("ref_id"),
                RunStatus.valueOf(rs.getString("status")),
                toInstant(rs.getTimestamp("started_at")),
                toInstant(rs.getTimestamp("finished_at")));
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
