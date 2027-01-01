package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.ComputerUseCommand;
import biz.brumm.domain.model.ComputerUseSession;
import biz.brumm.domain.port.out.ComputerUseJournal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * H2-Journal fuer Computer-Use-Sessions und Befehle (Tabellen
 * {@code computer_use_session}, {@code computer_use_command}, P4-44).
 */
@Repository
public class H2ComputerUseJournal implements ComputerUseJournal {

    private static final String SELECT_SESSION =
            "id, context_id, state, current_actor, screen_width, screen_height, created_at, ended_at";
    private static final String SELECT_COMMAND =
            "id, session_id, action, x, y, text, scroll_x, scroll_y, status, result, created_at, " +
                    "lease_expires_at";

    private final JdbcTemplate jdbc;

    public H2ComputerUseJournal(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ComputerUseSession saveSession(ComputerUseSession session) {
        int updated = jdbc.update(
                "UPDATE computer_use_session SET context_id = ?, state = ?, current_actor = ?, " +
                        "screen_width = ?, screen_height = ?, ended_at = ? WHERE id = ?",
                session.contextId(), session.state().name(), session.currentActor(),
                session.screenWidth(), session.screenHeight(),
                toTimestamp(session.endedAt()), session.id());
        if (updated == 0) {
            jdbc.update(
                    "INSERT INTO computer_use_session (" + SELECT_SESSION + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    session.id(), session.contextId(), session.state().name(), session.currentActor(),
                    session.screenWidth(), session.screenHeight(),
                    toTimestamp(session.createdAt()), toTimestamp(session.endedAt()));
        }
        return session;
    }

    @Override
    public List<ComputerUseSession> loadSessions() {
        return jdbc.query(
                "SELECT " + SELECT_SESSION + " FROM computer_use_session ORDER BY created_at, id",
                sessionRowMapper());
    }

    @Override
    public ComputerUseCommand enqueue(ComputerUseCommand command) {
        jdbc.update(
                "INSERT INTO computer_use_command (id, session_id, action, x, y, text, scroll_x, scroll_y, " +
                        "status, result, created_at, lease_expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                command.id(), command.sessionId(), command.action(), command.x(), command.y(),
                command.text(), command.scrollX(), command.scrollY(),
                command.status().name(), command.result(), toTimestamp(command.createdAt()),
                toTimestamp(command.leaseExpiresAt()));
        return command;
    }

    @Override
    public ComputerUseCommand markSent(String commandId, Instant leaseExpiresAt) {
        jdbc.update("UPDATE computer_use_command SET status = 'SENT', lease_expires_at = ? WHERE id = ?",
                toTimestamp(leaseExpiresAt), commandId);
        return findCommand(commandId)
                .orElseThrow(() -> new IllegalArgumentException("Befehl nicht gefunden: " + commandId));
    }

    @Override
    public ComputerUseCommand requeue(String commandId) {
        jdbc.update("UPDATE computer_use_command SET status = 'PENDING', result = '', " +
                "lease_expires_at = NULL WHERE id = ?", commandId);
        return findCommand(commandId)
                .orElseThrow(() -> new IllegalArgumentException("Befehl nicht gefunden: " + commandId));
    }

    @Override
    public ComputerUseCommand updateResult(String commandId, ComputerUseCommand.Status status, String result) {
        jdbc.update("UPDATE computer_use_command SET status = ?, result = ?, lease_expires_at = NULL " +
                        "WHERE id = ?",
                status.name(), result == null ? "" : result, commandId);
        return findCommand(commandId)
                .orElseThrow(() -> new IllegalArgumentException("Befehl nicht gefunden: " + commandId));
    }

    @Override
    public Optional<ComputerUseCommand> findCommand(String commandId) {
        List<ComputerUseCommand> results = jdbc.query(
                "SELECT " + SELECT_COMMAND + " FROM computer_use_command WHERE id = ?",
                commandRowMapper(), commandId);
        return results.stream().findFirst();
    }

    @Override
    public List<ComputerUseCommand> loadOpenCommands() {
        return jdbc.query(
                "SELECT " + SELECT_COMMAND + " FROM computer_use_command " +
                        "WHERE status IN ('PENDING', 'SENT') ORDER BY command_seq",
                commandRowMapper());
    }

    private RowMapper<ComputerUseSession> sessionRowMapper() {
        return (rs, rowNum) -> new ComputerUseSession(
                rs.getString("id"),
                rs.getString("context_id"),
                ComputerUseSession.State.valueOf(rs.getString("state")),
                rs.getString("current_actor"),
                nullableInt(rs, "screen_width"),
                nullableInt(rs, "screen_height"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("ended_at")));
    }

    private RowMapper<ComputerUseCommand> commandRowMapper() {
        return (rs, rowNum) -> new ComputerUseCommand(
                rs.getString("id"),
                rs.getString("session_id"),
                rs.getString("action"),
                nullableInt(rs, "x"),
                nullableInt(rs, "y"),
                rs.getString("text"),
                nullableInt(rs, "scroll_x"),
                nullableInt(rs, "scroll_y"),
                ComputerUseCommand.Status.valueOf(rs.getString("status")),
                rs.getString("result"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("lease_expires_at")));
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
