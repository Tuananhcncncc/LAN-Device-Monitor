package com.landevicemonitor.server.repository;

import com.landevicemonitor.common.model.EventSeverity;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MonitorEvent;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * JDBC repository for the {@code events} SQLite table.
 */
public final class EventRepository {

    private final SqliteConnectionFactory connectionFactory;

    public EventRepository(SqliteConnectionFactory connectionFactory) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory must not be null");
    }

    public MonitorEvent insert(Connection conn, MonitorEvent event) throws SQLException {
        String sql = "INSERT INTO events (agent_id, event_type, message, event_time, severity) VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            if (event.agentId() == null || event.agentId().isBlank()) {
                ps.setNull(1, Types.VARCHAR);
            } else {
                ps.setString(1, event.agentId());
            }
            ps.setString(2, event.eventType().name());
            if (event.message() == null) {
                ps.setNull(3, Types.VARCHAR);
            } else {
                ps.setString(3, event.message());
            }
            ps.setString(4, event.eventTime().toString());
            ps.setString(5, event.severity().name());
            ps.executeUpdate();

            Long generatedId = null;
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    generatedId = keys.getLong(1);
                }
            }
            return new MonitorEvent(
                    generatedId,
                    event.agentId(),
                    event.deviceLabel(),
                    event.eventType(),
                    event.message(),
                    event.eventTime(),
                    event.severity()
            );
        }
    }

    public List<MonitorEvent> findRecent(int limit) {
        return findFiltered(null, null, null, null, null, limit);
    }

    public List<MonitorEvent> findFiltered(
            String agentOrKeyword,
            EventType eventType,
            EventSeverity severity,
            Instant fromInclusive,
            Instant toInclusive,
            int limit
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT e.id, e.agent_id,
                       COALESCE(NULLIF(TRIM(d.alias), ''), d.hostname, e.agent_id, 'Server') AS device_label,
                       e.event_type, e.message, e.event_time, e.severity
                FROM events e
                LEFT JOIN devices d ON e.agent_id = d.agent_id
                WHERE 1 = 1
                """);
        List<Object> params = new ArrayList<>();

        if (agentOrKeyword != null && !agentOrKeyword.isBlank()) {
            String likePattern = "%" + agentOrKeyword.trim().toLowerCase() + "%";
            sql.append(" AND (LOWER(COALESCE(e.agent_id, '')) LIKE ? "
                    + "OR LOWER(COALESCE(d.hostname, '')) LIKE ? "
                    + "OR LOWER(COALESCE(d.alias, '')) LIKE ?)");
            params.add(likePattern);
            params.add(likePattern);
            params.add(likePattern);
        }
        if (eventType != null) {
            sql.append(" AND e.event_type = ?");
            params.add(eventType.name());
        }
        if (severity != null) {
            sql.append(" AND e.severity = ?");
            params.add(severity.name());
        }
        if (fromInclusive != null) {
            sql.append(" AND e.event_time >= ?");
            params.add(fromInclusive.toString());
        }
        if (toInclusive != null) {
            sql.append(" AND e.event_time <= ?");
            params.add(toInclusive.toString());
        }

        sql.append(" ORDER BY e.event_time DESC, e.id DESC LIMIT ?");
        params.add(Math.max(1, limit));

        List<MonitorEvent> events = new ArrayList<>();
        try (Connection conn = connectionFactory.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                Object param = params.get(i);
                if (param instanceof Integer intVal) {
                    ps.setInt(i + 1, intVal);
                } else {
                    ps.setString(i + 1, param.toString());
                }
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    events.add(new MonitorEvent(
                            rs.getLong("id"),
                            rs.getString("agent_id"),
                            rs.getString("device_label"),
                            EventType.valueOf(rs.getString("event_type")),
                            rs.getString("message"),
                            Instant.parse(rs.getString("event_time")),
                            EventSeverity.valueOf(rs.getString("severity"))
                    ));
                }
            }
            return events;
        } catch (SQLException ex) {
            throw new DatabaseException("Không thể truy vấn lịch sử sự kiện từ SQLite", ex);
        }
    }
}
