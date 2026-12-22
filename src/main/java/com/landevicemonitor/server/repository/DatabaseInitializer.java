package com.landevicemonitor.server.repository;

import com.landevicemonitor.common.util.AppConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Automatically creates SQLite directories, tables, indexes, WAL mode, and default settings on Server startup.
 */
public final class DatabaseInitializer {

    private static final Logger log = LoggerFactory.getLogger(DatabaseInitializer.class);

    public static final String KEY_BIND_HOST = "server.bind_host";
    public static final String KEY_TCP_PORT = "server.tcp_port";
    public static final String KEY_HEARTBEAT_INTERVAL = "heartbeat.interval.seconds";
    public static final String KEY_OFFLINE_TIMEOUT = "offline.timeout.seconds";
    public static final String KEY_METRIC_PERSIST_INTERVAL = "metric.persist.interval.seconds";
    public static final String KEY_UI_REFRESH_INTERVAL = "ui.refresh.seconds";

    private final SqliteConnectionFactory connectionFactory;

    public DatabaseInitializer(SqliteConnectionFactory connectionFactory) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory must not be null");
    }

    public void initialize() {
        Path dbPath = connectionFactory.getDatabasePath().toAbsolutePath();
        Path parent = dbPath.getParent();
        if (parent != null) {
            try {
                Files.createDirectories(parent);
            } catch (IOException ex) {
                throw new DatabaseException("Không thể tạo thư mục dữ liệu SQLite: " + parent, ex);
            }
        }

        try (Connection conn = connectionFactory.openConnection()) {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("PRAGMA journal_mode = WAL;");
                stmt.execute("PRAGMA synchronous = NORMAL;");

                stmt.execute("""
                        CREATE TABLE IF NOT EXISTS devices (
                            agent_id TEXT PRIMARY KEY,
                            hostname TEXT NOT NULL,
                            alias TEXT NULL,
                            os_name TEXT NULL,
                            last_ip TEXT NULL,
                            status TEXT NOT NULL,
                            first_seen TEXT NOT NULL,
                            last_seen TEXT NULL,
                            last_disconnect TEXT NULL,
                            agent_version TEXT NULL,
                            created_at TEXT NOT NULL,
                            updated_at TEXT NOT NULL
                        )
                        """);

                stmt.execute("""
                        CREATE TABLE IF NOT EXISTS events (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            agent_id TEXT NULL,
                            event_type TEXT NOT NULL,
                            message TEXT NULL,
                            event_time TEXT NOT NULL,
                            severity TEXT NOT NULL,
                            FOREIGN KEY (agent_id) REFERENCES devices(agent_id) ON DELETE SET NULL
                        )
                        """);

                stmt.execute("""
                        CREATE TABLE IF NOT EXISTS metrics (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            agent_id TEXT NOT NULL,
                            sample_time TEXT NOT NULL,
                            cpu_percent REAL NULL,
                            ram_used_bytes INTEGER NULL,
                            ram_total_bytes INTEGER NULL,
                            ram_percent REAL NULL,
                            FOREIGN KEY (agent_id) REFERENCES devices(agent_id) ON DELETE CASCADE
                        )
                        """);

                stmt.execute("""
                        CREATE TABLE IF NOT EXISTS settings (
                            setting_key TEXT PRIMARY KEY,
                            setting_value TEXT NOT NULL,
                            updated_at TEXT NOT NULL
                        )
                        """);

                stmt.execute("""
                        CREATE TABLE IF NOT EXISTS chat_messages (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            message_id TEXT UNIQUE NOT NULL,
                            agent_id TEXT NOT NULL,
                            sender TEXT NOT NULL,
                            content TEXT NOT NULL,
                            timestamp TEXT NOT NULL,
                            delivery_status TEXT NULL
                        )
                        """);

                stmt.execute("CREATE INDEX IF NOT EXISTS idx_events_agent_time ON events(agent_id, event_time)");
                stmt.execute("CREATE INDEX IF NOT EXISTS idx_events_type_time ON events(event_type, event_time)");
                stmt.execute("CREATE INDEX IF NOT EXISTS idx_metrics_agent_time ON metrics(agent_id, sample_time)");
                stmt.execute("CREATE INDEX IF NOT EXISTS idx_chat_agent_time ON chat_messages(agent_id, timestamp)");
                stmt.execute("CREATE INDEX IF NOT EXISTS idx_chat_timestamp ON chat_messages(timestamp)");
            }

            seedDefaultSettings(conn);
            log.info("SQLite database initialized at {}", dbPath);
        } catch (SQLException ex) {
            throw new DatabaseException("Không thể khởi tạo cơ sở dữ liệu SQLite tại " + dbPath + ": " + ex.getMessage(), ex);
        }
    }

    private void seedDefaultSettings(Connection conn) throws SQLException {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put(KEY_BIND_HOST, AppConstants.DEFAULT_BIND_HOST);
        defaults.put(KEY_TCP_PORT, String.valueOf(AppConstants.DEFAULT_TCP_PORT));
        defaults.put(KEY_HEARTBEAT_INTERVAL, String.valueOf(AppConstants.DEFAULT_HEARTBEAT_INTERVAL_SECONDS));
        defaults.put(KEY_OFFLINE_TIMEOUT, String.valueOf(AppConstants.DEFAULT_OFFLINE_TIMEOUT_SECONDS));
        defaults.put(KEY_METRIC_PERSIST_INTERVAL, String.valueOf(AppConstants.DEFAULT_METRIC_PERSIST_INTERVAL_SECONDS));
        defaults.put(KEY_UI_REFRESH_INTERVAL, String.valueOf(AppConstants.DEFAULT_UI_REFRESH_SECONDS));

        String now = Instant.now().toString();
        String sql = "INSERT OR IGNORE INTO settings (setting_key, setting_value, updated_at) VALUES (?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Map.Entry<String, String> entry : defaults.entrySet()) {
                ps.setString(1, entry.getKey());
                ps.setString(2, entry.getValue());
                ps.setString(3, now);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
