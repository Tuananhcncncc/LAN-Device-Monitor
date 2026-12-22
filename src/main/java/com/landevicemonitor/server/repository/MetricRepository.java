package com.landevicemonitor.server.repository;

import com.landevicemonitor.common.model.MetricSample;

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
import java.util.Optional;

/**
 * JDBC repository for the {@code metrics} SQLite table.
 */
public final class MetricRepository {

    private final SqliteConnectionFactory connectionFactory;

    public MetricRepository(SqliteConnectionFactory connectionFactory) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory must not be null");
    }

    public MetricSample insert(Connection conn, MetricSample sample) throws SQLException {
        String sql = """
                INSERT INTO metrics (agent_id, sample_time, cpu_percent, ram_used_bytes, ram_total_bytes, ram_percent)
                VALUES (?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, sample.agentId());
            ps.setString(2, sample.sampleTime().toString());
            setNullableDouble(ps, 3, sample.cpuPercent());
            setNullableLong(ps, 4, sample.ramUsedBytes());
            setNullableLong(ps, 5, sample.ramTotalBytes());
            setNullableDouble(ps, 6, sample.ramPercent());
            ps.executeUpdate();

            Long generatedId = null;
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    generatedId = keys.getLong(1);
                }
            }
            return new MetricSample(
                    generatedId,
                    sample.agentId(),
                    sample.sampleTime(),
                    sample.cpuPercent(),
                    sample.ramUsedBytes(),
                    sample.ramTotalBytes(),
                    sample.ramPercent()
            );
        }
    }

    public List<MetricSample> findByAgentAndTimeRange(String agentId, Instant fromInclusive, Instant toInclusive) {
        String sql = """
                SELECT id, agent_id, sample_time, cpu_percent, ram_used_bytes, ram_total_bytes, ram_percent
                FROM metrics
                WHERE agent_id = ? AND sample_time >= ? AND sample_time <= ?
                ORDER BY sample_time ASC, id ASC
                """;
        List<MetricSample> samples = new ArrayList<>();
        try (Connection conn = connectionFactory.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, agentId);
            ps.setString(2, fromInclusive.toString());
            ps.setString(3, toInclusive.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    samples.add(mapRow(rs));
                }
            }
            return samples;
        } catch (SQLException ex) {
            throw new DatabaseException("Không thể đọc dữ liệu metric cho thiết bị " + agentId, ex);
        }
    }

    public List<MetricSample> findByTimeRange(Instant fromInclusive, Instant toInclusive) {
        String sql = """
                SELECT id, agent_id, sample_time, cpu_percent, ram_used_bytes, ram_total_bytes, ram_percent
                FROM metrics
                WHERE sample_time >= ? AND sample_time <= ?
                ORDER BY sample_time ASC, id ASC
                """;
        List<MetricSample> samples = new ArrayList<>();
        try (Connection conn = connectionFactory.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, fromInclusive.toString());
            ps.setString(2, toInclusive.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    samples.add(mapRow(rs));
                }
            }
            return samples;
        } catch (SQLException ex) {
            throw new DatabaseException("Không thể đọc dữ liệu metric tổng hợp từ SQLite", ex);
        }
    }

    public Optional<MetricSample> findLatestByAgent(String agentId) {
        String sql = """
                SELECT id, agent_id, sample_time, cpu_percent, ram_used_bytes, ram_total_bytes, ram_percent
                FROM metrics
                WHERE agent_id = ?
                ORDER BY sample_time DESC, id DESC
                LIMIT 1
                """;
        try (Connection conn = connectionFactory.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, agentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
                return Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Không thể đọc metric mới nhất cho thiết bị " + agentId, ex);
        }
    }

    private static MetricSample mapRow(ResultSet rs) throws SQLException {
        return new MetricSample(
                rs.getLong("id"),
                rs.getString("agent_id"),
                Instant.parse(rs.getString("sample_time")),
                getNullableDouble(rs, "cpu_percent"),
                getNullableLong(rs, "ram_used_bytes"),
                getNullableLong(rs, "ram_total_bytes"),
                getNullableDouble(rs, "ram_percent")
        );
    }

    private static void setNullableDouble(PreparedStatement ps, int index, Double value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.REAL);
        } else {
            ps.setDouble(index, value);
        }
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setLong(index, value);
        }
    }

    private static Double getNullableDouble(ResultSet rs, String col) throws SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    private static Long getNullableLong(ResultSet rs, String col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }
}
