package com.landevicemonitor.server.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * JDBC repository for the {@code settings} SQLite key-value table.
 */
public final class SettingsRepository {

    private final SqliteConnectionFactory connectionFactory;

    public SettingsRepository(SqliteConnectionFactory connectionFactory) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory must not be null");
    }

    public Map<String, String> findAll() {
        String sql = "SELECT setting_key, setting_value FROM settings ORDER BY setting_key ASC";
        Map<String, String> settings = new LinkedHashMap<>();
        try (Connection conn = connectionFactory.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                settings.put(rs.getString("setting_key"), rs.getString("setting_value"));
            }
            return settings;
        } catch (SQLException ex) {
            throw new DatabaseException("Không thể đọc cấu hình từ SQLite", ex);
        }
    }

    public void upsertAll(Connection conn, Map<String, String> settings, Instant updatedAt) throws SQLException {
        String sql = """
                INSERT INTO settings (setting_key, setting_value, updated_at)
                VALUES (?, ?, ?)
                ON CONFLICT(setting_key) DO UPDATE SET
                    setting_value = excluded.setting_value,
                    updated_at = excluded.updated_at
                """;
        String timestamp = updatedAt.toString();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Map.Entry<String, String> entry : settings.entrySet()) {
                ps.setString(1, entry.getKey());
                ps.setString(2, entry.getValue());
                ps.setString(3, timestamp);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
