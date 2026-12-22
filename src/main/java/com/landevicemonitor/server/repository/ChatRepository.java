package com.landevicemonitor.server.repository;

import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.ChatSender;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC repository for the {@code chat_messages} SQLite table with 48-hour retention queries.
 */
public final class ChatRepository {

    private final SqliteConnectionFactory connectionFactory;

    public ChatRepository(SqliteConnectionFactory connectionFactory) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory must not be null");
    }

    /**
     * Inserts a chat message if its {@code messageId} does not yet exist.
     */
    public ChatMessage insert(Connection conn, ChatMessage message) throws SQLException {
        String sql = """
                INSERT OR IGNORE INTO chat_messages (
                    message_id, agent_id, sender, content, timestamp, delivery_status
                ) VALUES (?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, message.messageId());
            ps.setString(2, message.agentId());
            ps.setString(3, message.sender().name());
            ps.setString(4, message.content());
            ps.setString(5, message.timestamp().toString());
            if (message.deliveryStatus() == null) {
                ps.setNull(6, Types.VARCHAR);
            } else {
                ps.setString(6, message.deliveryStatus().name());
            }

            int affected = ps.executeUpdate();
            if (affected > 0) {
                Long generatedId = null;
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        generatedId = keys.getLong(1);
                    }
                }
                return new ChatMessage(
                        generatedId,
                        message.messageId(),
                        message.agentId(),
                        message.sender(),
                        message.content(),
                        message.timestamp(),
                        message.deliveryStatus()
                );
            }
        }
        return findByMessageId(conn, message.messageId()).orElse(message);
    }

    public boolean updateDeliveryStatus(Connection conn, String messageId, ChatDeliveryStatus status)
            throws SQLException {
        String sql = "UPDATE chat_messages SET delivery_status = ? WHERE message_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (status == null) {
                ps.setNull(1, Types.VARCHAR);
            } else {
                ps.setString(1, status.name());
            }
            ps.setString(2, messageId);
            return ps.executeUpdate() > 0;
        }
    }

    /**
     * Queries chat messages strictly belonging to {@code agentId} with {@code timestamp >= cutoffInclusive},
     * ordered chronologically ascending.
     */
    public List<ChatMessage> findByAgentSince(String agentId, Instant cutoffInclusive) {
        Objects.requireNonNull(agentId, "agentId must not be null");
        Objects.requireNonNull(cutoffInclusive, "cutoffInclusive must not be null");

        // Subtract 1 second in SQL pre-filter so fractional ISO timestamps within the boundary second are compared cleanly in Java.
        Instant sqlLowerBound = cutoffInclusive.minusSeconds(1);
        String sql = """
                SELECT id, message_id, agent_id, sender, content, timestamp, delivery_status
                FROM chat_messages
                WHERE agent_id = ? AND timestamp >= ?
                ORDER BY timestamp ASC, id ASC
                """;
        List<ChatMessage> results = new ArrayList<>();
        try (Connection conn = connectionFactory.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, agentId);
            ps.setString(2, sqlLowerBound.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ChatMessage msg = mapRow(rs);
                    if (!msg.timestamp().isBefore(cutoffInclusive)) {
                        results.add(msg);
                    }
                }
            }
            results.sort(Comparator.comparing(ChatMessage::timestamp)
                    .thenComparing(m -> m.id() != null ? m.id() : Long.MAX_VALUE));
            return results;
        } catch (SQLException ex) {
            throw new DatabaseException("Không thể đọc lịch sử chat cho thiết bị " + agentId, ex);
        }
    }

    /**
     * Deletes all chat messages strictly older than {@code cutoffExclusive} using exact {@link Instant} comparison.
     */
    public int deleteOlderThan(Connection conn, Instant cutoffExclusive) throws SQLException {
        Objects.requireNonNull(cutoffExclusive, "cutoffExclusive must not be null");

        Instant sqlUpperBound = cutoffExclusive.plusSeconds(1);
        String selectSql = "SELECT id, timestamp FROM chat_messages WHERE timestamp <= ?";
        List<Long> expiredIds = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(selectSql)) {
            ps.setString(1, sqlUpperBound.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Instant ts = Instant.parse(rs.getString("timestamp"));
                    if (ts.isBefore(cutoffExclusive)) {
                        expiredIds.add(rs.getLong("id"));
                    }
                }
            }
        }

        if (expiredIds.isEmpty()) {
            return 0;
        }

        int deleted = 0;
        String deleteSql = "DELETE FROM chat_messages WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(deleteSql)) {
            for (Long id : expiredIds) {
                ps.setLong(1, id);
                ps.addBatch();
            }
            int[] counts = ps.executeBatch();
            for (int c : counts) {
                if (c > 0) {
                    deleted += c;
                }
            }
        }
        return deleted;
    }

    private Optional<ChatMessage> findByMessageId(Connection conn, String messageId) throws SQLException {
        String sql = """
                SELECT id, message_id, agent_id, sender, content, timestamp, delivery_status
                FROM chat_messages
                WHERE message_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, messageId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
            }
        }
        return Optional.empty();
    }

    private static ChatMessage mapRow(ResultSet rs) throws SQLException {
        String rawStatus = rs.getString("delivery_status");
        ChatDeliveryStatus status = (rawStatus != null && !rawStatus.isBlank())
                ? ChatDeliveryStatus.valueOf(rawStatus)
                : ChatDeliveryStatus.SAVED_AT_SERVER;
        return new ChatMessage(
                rs.getLong("id"),
                rs.getString("message_id"),
                rs.getString("agent_id"),
                ChatSender.valueOf(rs.getString("sender")),
                rs.getString("content"),
                Instant.parse(rs.getString("timestamp")),
                status
        );
    }
}
