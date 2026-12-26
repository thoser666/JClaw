package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.port.out.RunTrajectoryStore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * H2-Persistenz der Run-History (Tabelle {@code agent_run}, P4-27/P4-30).
 */
@Repository
public class H2RunTrajectoryStore implements RunTrajectoryStore {

    private static final String SELECT_COLUMNS =
            "run_id, kind, session_id, status, started_at, finished_at, size_bytes, trajectory_json";
    private static final String SELECT_BASE = "SELECT " + SELECT_COLUMNS + " FROM agent_run ";
    private static final String INSERT_SQL =
            "INSERT INTO agent_run (" + SELECT_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String UPDATE_SQL =
            "UPDATE agent_run SET kind = ?, session_id = ?, status = ?, started_at = ?, finished_at = ?, " +
                    "size_bytes = ?, trajectory_json = ? WHERE run_id = ?";

    private final JdbcTemplate jdbc;

    public H2RunTrajectoryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(RunTrajectory trajectory) {
        String payload = RunTrajectoryCodec.encodePayload(trajectory);
        long size = payload.getBytes(StandardCharsets.UTF_8).length;
        try {
            jdbc.update(INSERT_SQL, trajectory.runId(), trajectory.kind().name(), trajectory.sessionId(),
                    trajectory.status().name(), toTimestamp(trajectory.startedAt()),
                    toTimestamp(trajectory.finishedAt()), size, payload);
            return true;
        } catch (DataIntegrityViolationException _) {
            return false;
        }
    }

    @Override
    public RunTrajectory save(RunTrajectory trajectory) {
        String payload = RunTrajectoryCodec.encodePayload(trajectory);
        long size = payload.getBytes(StandardCharsets.UTF_8).length;
        int updated = jdbc.update(UPDATE_SQL, trajectory.kind().name(), trajectory.sessionId(),
                trajectory.status().name(), toTimestamp(trajectory.startedAt()),
                toTimestamp(trajectory.finishedAt()), size, payload, trajectory.runId());
        if (updated == 0) {
            jdbc.update(INSERT_SQL, trajectory.runId(), trajectory.kind().name(), trajectory.sessionId(),
                    trajectory.status().name(), toTimestamp(trajectory.startedAt()),
                    toTimestamp(trajectory.finishedAt()), size, payload);
        }
        return new RunTrajectory(trajectory.runId(), trajectory.kind(), trajectory.sessionId(),
                trajectory.status(), trajectory.startedAt(), trajectory.finishedAt(), trajectory.prompt(),
                trajectory.completion(), trajectory.toolInvocations(), trajectory.iterations(),
                trajectory.usage(), trajectory.error(), size);
    }

    @Override
    public Optional<RunTrajectory> findById(String runId) {
        List<RunTrajectory> results = jdbc.query(
                SELECT_BASE + "WHERE run_id = ?", rowMapper(), runId);
        return results.stream().findFirst();
    }

    @Override
    public List<RunTrajectory> findRecent(int limit) {
        return jdbc.query(SELECT_BASE + "ORDER BY started_at DESC, run_id DESC LIMIT ?", rowMapper(), limit);
    }

    @Override
    public List<RunTrajectory> findBySessionId(String sessionId, int limit) {
        return jdbc.query(SELECT_BASE + "WHERE session_id = ? " +
                "ORDER BY started_at DESC, run_id DESC LIMIT ?", rowMapper(), sessionId, limit);
    }

    @Override
    public long totalSizeBytes() {
        Long total = jdbc.queryForObject("SELECT COALESCE(SUM(size_bytes), 0) FROM agent_run", Long.class);
        return total == null ? 0L : total;
    }

    @Override
    public int markRunningAsInterrupted(Instant finishedAt) {
        return jdbc.update("UPDATE agent_run SET status = 'INTERRUPTED', finished_at = ? " +
                "WHERE status = 'RUNNING'", toTimestamp(finishedAt));
    }

    @Override
    public List<RunTrajectory> findTerminalBefore(Instant cutoff, int limit) {
        return jdbc.query(SELECT_BASE +
                        "WHERE status <> 'RUNNING' AND COALESCE(finished_at, started_at) < ? " +
                        "ORDER BY COALESCE(finished_at, started_at) ASC, run_id ASC LIMIT ?",
                rowMapper(), toTimestamp(cutoff), limit);
    }

    @Override
    public List<RunTrajectory> findOldestTerminal(int limit) {
        return jdbc.query(SELECT_BASE + "WHERE status <> 'RUNNING' " +
                "ORDER BY COALESCE(finished_at, started_at) ASC, run_id ASC LIMIT ?", rowMapper(), limit);
    }

    @Override
    public void deleteById(String runId) {
        jdbc.update("DELETE FROM agent_run WHERE run_id = ?", runId);
    }

    private RowMapper<RunTrajectory> rowMapper() {
        return (rs, rowNum) -> {
            RunTrajectoryCodec.Payload payload = RunTrajectoryCodec.decodePayload(rs.getString("trajectory_json"));
            return new RunTrajectory(
                    rs.getString("run_id"),
                    RunKind.valueOf(rs.getString("kind")),
                    rs.getString("session_id"),
                    RunStatus.valueOf(rs.getString("status")),
                    toInstant(rs.getTimestamp("started_at")),
                    toInstant(rs.getTimestamp("finished_at")),
                    payload.prompt(),
                    payload.completion(),
                    payload.toolInvocations(),
                    payload.iterations(),
                    payload.usage(),
                    payload.error(),
                    rs.getLong("size_bytes"));
        };
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
