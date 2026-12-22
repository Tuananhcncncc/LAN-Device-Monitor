package com.landevicemonitor.server.repository;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;

/**
 * Opens SQLite JDBC connections with foreign keys enabled and consistent timeout pragmas.
 */
public final class SqliteConnectionFactory {

    public static final Path DEFAULT_DB_PATH = Path.of("data", "lan_monitor.db");

    private final Path databasePath;
    private final String jdbcUrl;

    public SqliteConnectionFactory() {
        this(DEFAULT_DB_PATH);
    }

    public SqliteConnectionFactory(Path databasePath) {
        this.databasePath = Objects.requireNonNull(databasePath, "databasePath must not be null");
        this.jdbcUrl = "jdbc:sqlite:" + databasePath.toAbsolutePath();
    }

    public Connection openConnection() throws SQLException {
        Connection conn = DriverManager.getConnection(jdbcUrl);
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA foreign_keys = ON;");
            stmt.execute("PRAGMA busy_timeout = 5000;");
        }
        return conn;
    }

    public Path getDatabasePath() {
        return databasePath;
    }

    public String getJdbcUrl() {
        return jdbcUrl;
    }
}
