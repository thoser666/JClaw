package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.ToolApprovalRequest;
import biz.brumm.domain.model.ToolApprovalStatus;
import biz.brumm.domain.port.out.ToolApprovalStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * H2-Persistenz fuer Operator-Freigaben (Tabelle {@code tool_approval}, Migration V6, Issue #61).
 * Statuswechsel sind atomar an den erwarteten Ausgangsstatus gebunden, damit eine Freigabe
 * genau einmal verbraucht werden kann und nach einem Neustart erhalten bleibt.
 */
@Repository
public class H2ToolApprovalStore implements ToolApprovalStore {

    private static final String SELECT_COLUMNS = "id, run_id, tool_name, argument_hash, argument_summary, "
            + "taint_sources, status, created_at, expires_at, decided_at, decided_by, used_at";

    private final JdbcTemplate jdbc;

    public H2ToolApprovalStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ToolApprovalRequest save(ToolApprovalRequest request) {
        jdbc.update(
                "INSERT INTO tool_approval (" + SELECT_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                request.id(), request.runId(), request.toolName(), request.argumentHash(),
                request.argumentSummary(), TaintSourceCodec.encode(request.taintSources()),
                request.status().name(), toTimestamp(request.createdAt()), toTimestamp(request.expiresAt()),
                toTimestamp(request.decidedAt()), request.decidedBy(), toTimestamp(request.usedAt()));
        return request;
    }

    @Override
    public Optional<ToolApprovalRequest> findById(String id) {
        return jdbc.query("SELECT " + SELECT_COLUMNS + " FROM tool_approval WHERE id = ?", rowMapper(), id)
                .stream().findFirst();
    }

    @Override
    public List<ToolApprovalRequest> findByStatus(ToolApprovalStatus status) {
        return jdbc.query("SELECT " + SELECT_COLUMNS + " FROM tool_approval WHERE status = ? "
                + "ORDER BY created_at DESC, id DESC", rowMapper(), status.name());
    }

    @Override
    public Optional<ToolApprovalRequest> findLatest(String runId, String toolName, String argumentHash,
                                                    ToolApprovalStatus status) {
        return jdbc.query("SELECT " + SELECT_COLUMNS + " FROM tool_approval "
                        + "WHERE run_id = ? AND tool_name = ? AND argument_hash = ? AND status = ? "
                        + "ORDER BY created_at DESC, id DESC FETCH FIRST 1 ROWS ONLY",
                rowMapper(), runId, toolName, argumentHash, status.name())
                .stream().findFirst();
    }

    @Override
    public boolean transition(String id, ToolApprovalStatus from, ToolApprovalStatus to, String decidedBy,
                              Instant decidedAt) {
        int updated = jdbc.update("UPDATE tool_approval SET status = ?, decided_by = ?, decided_at = ? "
                        + "WHERE id = ? AND status = ?",
                to.name(), decidedBy, toTimestamp(decidedAt), id, from.name());
        return updated == 1;
    }

    @Override
    public boolean markUsed(String id, Instant usedAt) {
        int updated = jdbc.update("UPDATE tool_approval SET status = ?, used_at = ? WHERE id = ? AND status = ?",
                ToolApprovalStatus.USED.name(), toTimestamp(usedAt), id, ToolApprovalStatus.APPROVED.name());
        return updated == 1;
    }

    private RowMapper<ToolApprovalRequest> rowMapper() {
        return (rs, rowNum) -> new ToolApprovalRequest(
                rs.getString("id"),
                rs.getString("run_id"),
                rs.getString("tool_name"),
                rs.getString("argument_hash"),
                rs.getString("argument_summary"),
                TaintSourceCodec.decode(rs.getString("taint_sources")),
                ToolApprovalStatus.valueOf(rs.getString("status")),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("expires_at")),
                toInstant(rs.getTimestamp("decided_at")),
                rs.getString("decided_by"),
                toInstant(rs.getTimestamp("used_at")));
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
