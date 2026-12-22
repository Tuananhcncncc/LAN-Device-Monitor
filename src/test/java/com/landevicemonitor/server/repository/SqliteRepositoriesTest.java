package com.landevicemonitor.server.repository;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventSeverity;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MetricSample;
import com.landevicemonitor.common.model.MonitorEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqliteRepositoriesTest {

    @TempDir
    Path tempDir;

    @Test
    void initializerCreatesAllTablesIndexesForeignKeysAndDefaultSettings() throws Exception {
        SqliteConnectionFactory factory = new SqliteConnectionFactory(tempDir.resolve("test_init.db"));
        DatabaseInitializer initializer = new DatabaseInitializer(factory);
        initializer.initialize();

        try (Connection conn = factory.openConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("PRAGMA foreign_keys");
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }

            Set<String> tables = new HashSet<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT name FROM sqlite_master WHERE type='table'");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    tables.add(rs.getString("name"));
                }
            }
            assertTrue(tables.containsAll(Set.of("devices", "events", "metrics", "settings")));

            Set<String> indexes = new HashSet<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT name FROM sqlite_master WHERE type='index'");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    indexes.add(rs.getString("name"));
                }
            }
            assertTrue(indexes.containsAll(Set.of(
                    "idx_events_agent_time", "idx_events_type_time", "idx_metrics_agent_time")));
        }

        SettingsRepository settingsRepo = new SettingsRepository(factory);
        Map<String, String> settings = settingsRepo.findAll();
        assertEquals("5050", settings.get(DatabaseInitializer.KEY_TCP_PORT));
        assertEquals("15", settings.get(DatabaseInitializer.KEY_OFFLINE_TIMEOUT));
    }

    @Test
    void repositoriesPersistDevicesEventsMetricsSettingsAndEnforceForeignKeys() throws Exception {
        SqliteConnectionFactory factory = new SqliteConnectionFactory(tempDir.resolve("test_repo.db"));
        new DatabaseInitializer(factory).initialize();

        DeviceRepository deviceRepo = new DeviceRepository(factory);
        EventRepository eventRepo = new EventRepository(factory);
        MetricRepository metricRepo = new MetricRepository(factory);
        SettingsRepository settingsRepo = new SettingsRepository(factory);

        Instant t0 = Instant.parse("2026-12-01T01:00:00Z");
        Instant t1 = t0.plusSeconds(10);

        Device device = new Device(
                "agent-sql-1", "PC-ALPHA", null, "Windows 11", "192.168.1.15",
                DeviceStatus.ONLINE, t0, t0, null, "1.0.0", t0, t0,
                null, null, null, null, null, null
        );

        try (Connection conn = factory.openConnection()) {
            conn.setAutoCommit(false);
            deviceRepo.upsert(conn, device);
            deviceRepo.updateAlias(conn, "agent-sql-1", "Máy Giảng Viên", t1);

            MonitorEvent devEvent = eventRepo.insert(conn, new MonitorEvent(
                    "agent-sql-1", "PC-ALPHA", EventType.DEVICE_REGISTERED,
                    "Registered", t0, EventSeverity.INFO));
            assertNotNull(devEvent.id());

            eventRepo.insert(conn, new MonitorEvent(
                    null, "Server", EventType.SERVER_STARTED,
                    "Started", t1, EventSeverity.INFO));

            metricRepo.insert(conn, new MetricSample("agent-sql-1", t0, 22.5, 4096L, 8192L, 50.0));
            metricRepo.insert(conn, new MetricSample("agent-sql-1", t1, null, null, null, null));

            settingsRepo.upsertAll(conn, Map.of(DatabaseInitializer.KEY_TCP_PORT, "6060"), t1);
            conn.commit();
        }

        Device loaded = deviceRepo.findByAgentId("agent-sql-1").orElseThrow();
        assertEquals("Máy Giảng Viên", loaded.alias());
        assertEquals("192.168.1.15", loaded.lastIp());

        List<MonitorEvent> allEvents = eventRepo.findRecent(10);
        assertEquals(2, allEvents.size());
        assertEquals("Máy Giảng Viên", allEvents.get(1).deviceLabel());

        // Parameterized filter resists SQL injection characters safely
        List<MonitorEvent> injectionProbe = eventRepo.findFiltered(
                "'; DROP TABLE devices; --", null, null, null, null, 50);
        assertTrue(injectionProbe.isEmpty());
        assertEquals(1, deviceRepo.findAll().size());

        List<MonitorEvent> onlyRegistered = eventRepo.findFiltered(
                "giảng viên", EventType.DEVICE_REGISTERED, EventSeverity.INFO, t0, t1, 50);
        assertEquals(1, onlyRegistered.size());

        List<MetricSample> metrics = metricRepo.findByAgentAndTimeRange("agent-sql-1", t0, t1);
        assertEquals(2, metrics.size());
        assertEquals(22.5, metrics.get(0).cpuPercent());
        assertNull(metrics.get(1).cpuPercent());
        assertEquals(2, metricRepo.findByTimeRange(t0, t1).size());
        assertNotNull(metricRepo.findLatestByAgent("agent-sql-1").orElseThrow().id());

        assertEquals("6060", settingsRepo.findAll().get(DatabaseInitializer.KEY_TCP_PORT));

        // Foreign key enforcement on metrics table
        try (Connection conn = factory.openConnection()) {
            assertThrows(SQLException.class, () ->
                    metricRepo.insert(conn, new MetricSample("missing-agent", t0, 10.0, 100L, 200L, 50.0)));
        }
    }
}
