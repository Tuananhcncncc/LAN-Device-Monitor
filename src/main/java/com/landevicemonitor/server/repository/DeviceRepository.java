package com.landevicemonitor.server.repository;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC repository for the {@code devices} SQLite table.
 */
public final class DeviceRepository {

    private final SqliteConnectionFactory connectionFactory;

    public DeviceRepository(SqliteConnectionFactory connectionFactory) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory must not be null");
    }

    public void upsert(Connection conn, Device device) throws SQLException {
        String sql = """
                INSERT INTO devices (
                    agent_id, hostname, alias, os_name, last_ip, status,
                    first_seen, last_seen, last_disconnect, agent_version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(agent_id) DO UPDATE SET
                    hostname = excluded.hostname,
                    alias = excluded.alias,
                    os_name = excluded.os_name,
                    last_ip = excluded.last_ip,
                    status = excluded.status,
                    last_seen = excluded.last_seen,
                    last_disconnect = excluded.last_disconnect,
                    agent_version = excluded.agent_version,
                    updated_at = excluded.updated_at
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, device.agentId());
            ps.setString(2, device.hostname());
            setNullableString(ps, 3, device.alias());
            setNullableString(ps, 4, device.osName());
            setNullableString(ps, 5, device.lastIp());
            ps.setString(6, device.status().name());
            ps.setString(7, device.firstSeen().toString());
            setNullableString(ps, 8, device.lastSeen() != null ? device.lastSeen().toString() : null);
            setNullableString(ps, 9, device.lastDisconnect() != null ? device.lastDisconnect().toString() : null);
            setNullableString(ps, 10, device.agentVersion());
            ps.setString(11, device.createdAt().toString());
            ps.setString(12, device.updatedAt().toString());
            ps.executeUpdate();
        }
    }

    public void updateAlias(Connection conn, String agentId, String alias, Instant updatedAt) throws SQLException {
        String sql = "UPDATE devices SET alias = ?, updated_at = ? WHERE agent_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            String normalizedAlias = (alias != null && !alias.isBlank()) ? alias.trim() : null;
            setNullableString(ps, 1, normalizedAlias);
            ps.setString(2, updatedAt.toString());
            ps.setString(3, agentId);
            ps.executeUpdate();
        }
    }

    /**
     * Marks any devices persisted as ONLINE from a previous Server run as UNKNOWN on startup
     * until a fresh registration/heartbeat is received in the current session.
     */
    public int markOnlineDevicesUnknownOnStartup(Connection conn, Instant now) throws SQLException {
        String sql = "UPDATE devices SET status = ?, updated_at = ? WHERE status = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, DeviceStatus.UNKNOWN.name());
            ps.setString(2, now.toString());
            ps.setString(3, DeviceStatus.ONLINE.name());
            return ps.executeUpdate();
        }
    }

    public Optional<Device> findByAgentId(String agentId) {
        String sql = """
                SELECT agent_id, hostname, alias, os_name, last_ip, status,
                       first_seen, last_seen, last_disconnect, agent_version, created_at, updated_at
                FROM devices
                WHERE agent_id = ?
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
            throw new DatabaseException("Không thể đọc thiết bị " + agentId + " từ SQLite", ex);
        }
    }

    public List<Device> findAll() {
        String sql = """
                SELECT agent_id, hostname, alias, os_name, last_ip, status,
                       first_seen, last_seen, last_disconnect, agent_version, created_at, updated_at
                FROM devices
                ORDER BY LOWER(hostname) ASC
                """;
        List<Device> results = new ArrayList<>();
        try (Connection conn = connectionFactory.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                results.add(mapRow(rs));
            }
            return results;
        } catch (SQLException ex) {
            throw new DatabaseException("Không thể đọc danh sách thiết bị từ SQLite", ex);
        }
    }

    private static Device mapRow(ResultSet rs) throws SQLException {
        DeviceStatus status = DeviceStatus.valueOf(rs.getString("status"));
        String reason = switch (status) {
            case OFFLINE -> "Không nhận heartbeat quá thời hạn";
            case UNKNOWN -> "Chờ heartbeat trong phiên Server hiện tại";
            case ONLINE -> null;
        };
        return new Device(
                rs.getString("agent_id"),
                rs.getString("hostname"),
                rs.getString("alias"),
                rs.getString("os_name"),
                rs.getString("last_ip"),
                status,
                Instant.parse(rs.getString("first_seen")),
                parseOptionalInstant(rs.getString("last_seen")),
                parseOptionalInstant(rs.getString("last_disconnect")),
                rs.getString("agent_version"),
                Instant.parse(rs.getString("created_at")),
                Instant.parse(rs.getString("updated_at")),
                null,
                null,
                null,
                null,
                null,
                reason
        );
    }

    private static Instant parseOptionalInstant(String raw) {
        return (raw != null && !raw.isBlank()) ? Instant.parse(raw) : null;
    }

    private static void setNullableString(PreparedStatement ps, int index, String value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value);
        }
    }
}
