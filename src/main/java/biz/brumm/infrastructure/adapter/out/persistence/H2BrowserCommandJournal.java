package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.BrowserCommand;
import biz.brumm.domain.model.BrowserRelay;
import biz.brumm.domain.port.out.BrowserCommandJournal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * H2-Journal fuer Browser-Relays und Befehle (Tabellen {@code browser_relay},
 * {@code browser_command}, P4-44).
 */
@Repository
public class H2BrowserCommandJournal implements BrowserCommandJournal {

    private static final String SELECT_RELAY =
            "id, extension_id, status, last_heartbeat, pending_commands, created_at";
    private static final String SELECT_COMMAND =
            "id, relay_id, action, payload, status, result, created_at, lease_expires_at";

    private final JdbcTemplate jdbc;

    public H2BrowserCommandJournal(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public BrowserRelay saveRelay(BrowserRelay relay) {
        int updated = jdbc.update(
                "UPDATE browser_relay SET extension_id = ?, status = ?, last_heartbeat = ?, " +
                        "pending_commands = ? WHERE id = ?",
                relay.extensionId(), relay.status().name(), toTimestamp(relay.lastHeartbeat()),
                relay.pendingCommands(), relay.id());
        if (updated == 0) {
            jdbc.update(
                    "INSERT INTO browser_relay (" + SELECT_RELAY + ") VALUES (?, ?, ?, ?, ?, ?)",
                    relay.id(), relay.extensionId(), relay.status().name(),
                    toTimestamp(relay.lastHeartbeat()), relay.pendingCommands(),
                    toTimestamp(relay.createdAt()));
        }
        return relay;
    }

    @Override
    public List<BrowserRelay> loadRelays() {
        return jdbc.query(
                "SELECT " + SELECT_RELAY + " FROM browser_relay ORDER BY created_at, id",
                relayRowMapper());
    }

    @Override
    public BrowserCommand enqueue(BrowserCommand command) {
        jdbc.update(
                "INSERT INTO browser_command (id, relay_id, action, payload, status, result, created_at, " +
                        "lease_expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                command.id(), command.relayId(), command.action(), command.payload(),
                command.status().name(), command.result(), toTimestamp(command.createdAt()),
                toTimestamp(command.leaseExpiresAt()));
        return command;
    }

    @Override
    public BrowserCommand markSent(String commandId, Instant leaseExpiresAt) {
        jdbc.update("UPDATE browser_command SET status = 'SENT', lease_expires_at = ? WHERE id = ?",
                toTimestamp(leaseExpiresAt), commandId);
        return findCommand(commandId)
                .orElseThrow(() -> new IllegalArgumentException("Befehl nicht gefunden: " + commandId));
    }

    @Override
    public BrowserCommand requeue(String commandId) {
        jdbc.update("UPDATE browser_command SET status = 'PENDING', result = '', " +
                "lease_expires_at = NULL WHERE id = ?", commandId);
        return findCommand(commandId)
                .orElseThrow(() -> new IllegalArgumentException("Befehl nicht gefunden: " + commandId));
    }

    @Override
    public BrowserCommand updateResult(String commandId, BrowserCommand.Status status, String result) {
        jdbc.update("UPDATE browser_command SET status = ?, result = ?, lease_expires_at = NULL " +
                        "WHERE id = ?",
                status.name(), result == null ? "" : result, commandId);
        return findCommand(commandId)
                .orElseThrow(() -> new IllegalArgumentException("Befehl nicht gefunden: " + commandId));
    }

    @Override
    public Optional<BrowserCommand> findCommand(String commandId) {
        List<BrowserCommand> results = jdbc.query(
                "SELECT " + SELECT_COMMAND + " FROM browser_command WHERE id = ?",
                commandRowMapper(), commandId);
        return results.stream().findFirst();
    }

    @Override
    public List<BrowserCommand> loadOpenCommands() {
        return jdbc.query(
                "SELECT " + SELECT_COMMAND + " FROM browser_command " +
                        "WHERE status IN ('PENDING', 'SENT') ORDER BY command_seq",
                commandRowMapper());
    }

    private RowMapper<BrowserRelay> relayRowMapper() {
        return (rs, rowNum) -> new BrowserRelay(
                rs.getString("id"),
                rs.getString("extension_id"),
                BrowserRelay.Status.valueOf(rs.getString("status")),
                toInstant(rs.getTimestamp("last_heartbeat")),
                rs.getInt("pending_commands"),
                toInstant(rs.getTimestamp("created_at")));
    }

    private RowMapper<BrowserCommand> commandRowMapper() {
        return (rs, rowNum) -> new BrowserCommand(
                rs.getString("id"),
                rs.getString("relay_id"),
                rs.getString("action"),
                rs.getString("payload"),
                BrowserCommand.Status.valueOf(rs.getString("status")),
                toInstant(rs.getTimestamp("created_at")),
                rs.getString("result"),
                toInstant(rs.getTimestamp("lease_expires_at")));
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
