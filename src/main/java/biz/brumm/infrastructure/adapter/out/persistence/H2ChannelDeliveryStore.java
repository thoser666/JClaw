package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.ChannelDelivery;
import biz.brumm.domain.model.MediaAttachment;
import biz.brumm.domain.port.out.ChannelDeliveryStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * H2-Persistenz der dauerhaften Channel-Ausgangsablage (Tabelle {@code channel_delivery}, P4-44).
 */
@Repository
public class H2ChannelDeliveryStore implements ChannelDeliveryStore {

    private static final String SELECT_COLUMNS =
            "id, channel_id, content, thread_id, session_id, media_kind, media_mime_type, " +
                    "media_file_name, media_data, status, attempts, next_attempt_at, last_error, " +
                    "external_message_id, created_at, updated_at, delivered_at";

    private final JdbcTemplate jdbc;

    public H2ChannelDeliveryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ChannelDelivery enqueue(ChannelDelivery delivery) {
        MediaAttachment attachment = delivery.attachment();
        jdbc.update(
                "INSERT INTO channel_delivery (id, channel_id, content, thread_id, session_id, " +
                        "media_kind, media_mime_type, media_file_name, media_data, status, attempts, " +
                        "next_attempt_at, last_error, external_message_id, created_at, updated_at, delivered_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                delivery.id(), delivery.channelId(), delivery.content(), delivery.threadId(), delivery.sessionId(),
                attachment == null ? null : attachment.kind().name(),
                attachment == null ? null : attachment.mimeType(),
                attachment == null ? null : attachment.fileName(),
                attachment == null ? null : Base64.getEncoder().encodeToString(attachment.data()),
                delivery.status().name(), delivery.attempts(),
                toTimestamp(delivery.nextAttemptAt()), delivery.lastError(), delivery.externalMessageId(),
                toTimestamp(delivery.createdAt()), toTimestamp(delivery.updatedAt()),
                toTimestamp(delivery.deliveredAt()));
        return delivery;
    }

    @Override
    public ChannelDelivery update(ChannelDelivery delivery) {
        jdbc.update(
                "UPDATE channel_delivery SET status = ?, attempts = ?, next_attempt_at = ?, last_error = ?, " +
                        "external_message_id = ?, updated_at = ?, delivered_at = ? WHERE id = ?",
                delivery.status().name(), delivery.attempts(), toTimestamp(delivery.nextAttemptAt()),
                delivery.lastError(), delivery.externalMessageId(), toTimestamp(delivery.updatedAt()),
                toTimestamp(delivery.deliveredAt()), delivery.id());
        return delivery;
    }

    @Override
    public Optional<ChannelDelivery> findById(String id) {
        List<ChannelDelivery> results = jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM channel_delivery WHERE id = ?", rowMapper(), id);
        return results.stream().findFirst();
    }

    @Override
    public List<ChannelDelivery> findPendingOrdered() {
        return jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM channel_delivery " +
                        "WHERE status = 'PENDING' ORDER BY delivery_seq",
                rowMapper());
    }

    @Override
    public List<ChannelDelivery> findByChannelId(String channelId) {
        return jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM channel_delivery " +
                        "WHERE channel_id = ? ORDER BY delivery_seq",
                rowMapper(), channelId);
    }

    @Override
    public int countPending() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM channel_delivery WHERE status = 'PENDING'", Integer.class);
        return count == null ? 0 : count;
    }

    private RowMapper<ChannelDelivery> rowMapper() {
        return (rs, rowNum) -> new ChannelDelivery(
                rs.getString("id"),
                rs.getString("channel_id"),
                rs.getString("content"),
                rs.getString("thread_id"),
                rs.getString("session_id"),
                attachmentFrom(rs),
                ChannelDelivery.Status.valueOf(rs.getString("status")),
                rs.getInt("attempts"),
                toInstant(rs.getTimestamp("next_attempt_at")),
                rs.getString("last_error"),
                rs.getString("external_message_id"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")),
                toInstant(rs.getTimestamp("delivered_at")));
    }

    private static MediaAttachment attachmentFrom(ResultSet rs) throws SQLException {
        String kind = rs.getString("media_kind");
        if (kind == null || kind.isBlank()) {
            return null;
        }
        String data = rs.getString("media_data");
        byte[] bytes = data == null ? new byte[0] : Base64.getDecoder().decode(data);
        return new MediaAttachment(
                MediaAttachment.MediaKind.valueOf(kind),
                rs.getString("media_mime_type"),
                rs.getString("media_file_name"),
                bytes);
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
