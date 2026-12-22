package com.landevicemonitor.server.service;

import com.landevicemonitor.agent.network.AgentConnectionStatus;
import com.landevicemonitor.agent.network.AgentNetworkListener;
import com.landevicemonitor.agent.network.AgentTcpClient;
import com.landevicemonitor.agent.network.ReconnectBackoffPolicy;
import com.landevicemonitor.agent.service.OshiMetricsCollector;
import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.MetricSample;
import com.landevicemonitor.common.protocol.HeartbeatMessage;
import com.landevicemonitor.server.network.AgentSessionInfo;
import com.landevicemonitor.server.network.TcpServer;
import com.landevicemonitor.server.repository.SqliteConnectionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricPersistenceIntegrationTest {

    @TempDir
    Path tempDir;

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advance(Duration delta) {
            current.updateAndGet(t -> t.plus(delta));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    @Test
    void persistsMetricsAt30SecondIntervalsWhileUpdatingLiveDeviceEveryHeartbeat() throws Exception {
        Path dbPath = tempDir.resolve("metrics_throttle.db");
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T03:00:00Z"));
        List<String> dbErrors = new CopyOnWriteArrayList<>();

        MonitorPersistenceService persistence =
                new MonitorPersistenceService(new SqliteConnectionFactory(dbPath), dbErrors::add);
        DeviceMonitorService service = new DeviceMonitorService(
                new MonitorEventListener() { },
                clock,
                Duration.ofSeconds(15),
                Duration.ofSeconds(1),
                persistence
        );
        service.initializeFromStorage();

        service.onAgentRegistered(new AgentSessionInfo(
                "metric-agent-1", "PC-METRIC", "192.168.1.40", "Windows 11", "1.0.0",
                DeviceStatus.ONLINE, clock.instant(), clock.instant()
        ), false);

        // t = 0s: heartbeat with all-null metrics must NOT insert a synthetic DB metric row
        service.onHeartbeatReceived("metric-agent-1",
                new HeartbeatMessage("metric-agent-1", clock.instant(), null, null, null, null),
                clock.instant());

        // t = 5s: first valid metric -> persisted (sample #1)
        clock.advance(Duration.ofSeconds(5));
        Instant firstSavedAt = clock.instant();
        service.onHeartbeatReceived("metric-agent-1",
                new HeartbeatMessage("metric-agent-1", clock.instant(), 15.0, 4000L, 8000L, 50.0),
                clock.instant());

        // t = 15s and t = 34s (< 30s since t=5s): live Device updates, DB remains throttled
        clock.advance(Duration.ofSeconds(10));
        service.onHeartbeatReceived("metric-agent-1",
                new HeartbeatMessage("metric-agent-1", clock.instant(), 22.0, 4400L, 8000L, 55.0),
                clock.instant());
        assertEquals(22.0, service.getDevice("metric-agent-1").latestCpuPercent());

        clock.advance(Duration.ofSeconds(19)); // t = 34s (29s after firstSavedAt)
        service.onHeartbeatReceived("metric-agent-1",
                new HeartbeatMessage("metric-agent-1", clock.instant(), 28.0, 4800L, 8000L, 60.0),
                clock.instant());

        // t = 35s (30s after firstSavedAt): persisted (sample #2)
        clock.advance(Duration.ofSeconds(1));
        Instant secondSavedAt = clock.instant();
        service.onHeartbeatReceived("metric-agent-1",
                new HeartbeatMessage("metric-agent-1", clock.instant(), 33.5, 5000L, 8000L, 62.5),
                clock.instant());

        persistence.flushAndShutdown();
        assertTrue(dbErrors.isEmpty(), "Unexpected DB errors: " + dbErrors);

        List<MetricSample> stored = persistence.getMetricRepository().findByAgentAndTimeRange(
                "metric-agent-1", firstSavedAt.minusSeconds(10), secondSavedAt.plusSeconds(10));
        assertEquals(2, stored.size());
        assertEquals(15.0, stored.get(0).cpuPercent());
        assertEquals(33.5, stored.get(1).cpuPercent());
    }

    @Test
    void streamsRealOshiMetricsFromAgentToServerAndSqlite() throws Exception {
        Path dbPath = tempDir.resolve("e2e_oshi.db");
        List<String> dbErrors = new CopyOnWriteArrayList<>();
        CountDownLatch metricReceivedOnServer = new CountDownLatch(1);

        MonitorPersistenceService persistence =
                new MonitorPersistenceService(new SqliteConnectionFactory(dbPath), dbErrors::add);
        DeviceMonitorService service = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onDeviceUpdated(Device device) {
                        if (device.latestRamPercent() != null) {
                            metricReceivedOnServer.countDown();
                        }
                    }
                },
                Clock.systemUTC(),
                Duration.ofSeconds(15),
                Duration.ofSeconds(1),
                persistence
        );
        service.initializeFromStorage();

        TcpServer server = new TcpServer(service);
        server.start("127.0.0.1", 0);
        int port = server.getBoundPort();

        OshiMetricsCollector collector = new OshiMetricsCollector();
        collector.warmUp();

        CountDownLatch connected = new CountDownLatch(1);
        AgentTcpClient client = new AgentTcpClient(
                "oshi-e2e-agent",
                new AgentNetworkListener() {
                    @Override
                    public void onStatusChanged(AgentConnectionStatus status, String detail) {
                        if (status == AgentConnectionStatus.CONNECTED) {
                            connected.countDown();
                        }
                    }
                },
                new ReconnectBackoffPolicy(),
                collector::sample
        );

        try {
            client.connect("127.0.0.1", port, Duration.ofMillis(150));
            assertTrue(connected.await(5, TimeUnit.SECONDS));
            assertTrue(metricReceivedOnServer.await(5, TimeUnit.SECONDS));

            Device tracked = service.getDevice("oshi-e2e-agent");
            assertNotNull(tracked.latestRamTotalBytes());
            assertTrue(tracked.latestRamTotalBytes() > 0L);
        } finally {
            client.shutdown();
            server.stop();
            persistence.flushAndShutdown();
        }

        assertTrue(dbErrors.isEmpty(), "Unexpected DB errors: " + dbErrors);
        assertTrue(persistence.getMetricRepository().findLatestByAgent("oshi-e2e-agent").isPresent());
    }

    @Test
    void continuesHeartbeatWhenMetricsSupplierFailsWithoutInsertingFakeMetrics() throws Exception {
        Path dbPath = tempDir.resolve("failing_oshi.db");
        List<String> dbErrors = new CopyOnWriteArrayList<>();
        CountDownLatch heartbeatsSent = new CountDownLatch(2);
        CountDownLatch heartbeatsReceivedOnServer = new CountDownLatch(2);

        MonitorPersistenceService persistence =
                new MonitorPersistenceService(new SqliteConnectionFactory(dbPath), dbErrors::add);
        DeviceMonitorService service = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onDeviceUpdated(Device device) {
                        if ("failing-oshi-agent".equals(device.agentId()) && device.status() == DeviceStatus.ONLINE) {
                            heartbeatsReceivedOnServer.countDown();
                        }
                    }
                },
                Clock.systemUTC(),
                Duration.ofSeconds(15),
                Duration.ofSeconds(1),
                persistence
        );
        service.initializeFromStorage();

        TcpServer server = new TcpServer(service);
        server.start("127.0.0.1", 0);
        int port = server.getBoundPort();

        AgentTcpClient client = new AgentTcpClient(
                "failing-oshi-agent",
                new AgentNetworkListener() {
                    @Override
                    public void onHeartbeatSent(Instant sentTime) {
                        heartbeatsSent.countDown();
                    }
                },
                new ReconnectBackoffPolicy(),
                () -> {
                    throw new IllegalStateException("Simulated OSHI failure");
                }
        );

        try {
            client.connect("127.0.0.1", port, Duration.ofMillis(100));
            assertTrue(heartbeatsSent.await(5, TimeUnit.SECONDS));
            assertTrue(heartbeatsReceivedOnServer.await(5, TimeUnit.SECONDS));

            Device tracked = service.getDevice("failing-oshi-agent");
            assertEquals(DeviceStatus.ONLINE, tracked.status());
            assertNull(tracked.latestCpuPercent());
            assertNull(tracked.latestRamPercent());
        } finally {
            client.shutdown();
            server.stop();
            persistence.flushAndShutdown();
        }

        assertTrue(dbErrors.isEmpty(), "Unexpected DB errors: " + dbErrors);
        assertTrue(persistence.getMetricRepository().findLatestByAgent("failing-oshi-agent").isEmpty());
    }

    @Test
    void handlesDatabaseWriteErrorWithoutCrashingMonitorService() throws Exception {
        Path dbPath = tempDir.resolve("db_error.db");
        List<String> dbErrors = new CopyOnWriteArrayList<>();
        CountDownLatch dbErrorReported = new CountDownLatch(1);

        SqliteConnectionFactory factory = new SqliteConnectionFactory(dbPath);
        MonitorPersistenceService persistence = new MonitorPersistenceService(factory, msg -> {
            dbErrors.add(msg);
            dbErrorReported.countDown();
        });
        DeviceMonitorService service = new DeviceMonitorService(
                new MonitorEventListener() { },
                Clock.systemUTC(),
                Duration.ofSeconds(15),
                Duration.ofSeconds(1),
                persistence
        );
        service.initializeFromStorage();

        service.onAgentRegistered(new AgentSessionInfo(
                "db-err-agent", "PC-DB-ERR", "192.168.1.99", "Windows 11", "1.0.0",
                DeviceStatus.ONLINE, Instant.now(), Instant.now()
        ), false);

        // Simulate a SQLite write error specifically on metrics insertion
        try (Connection conn = factory.openConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TRIGGER fail_metric_insert
                    BEFORE INSERT ON metrics
                    BEGIN
                        SELECT RAISE(ABORT, 'Simulated SQLite disk error');
                    END;
                    """);
        }

        service.onHeartbeatReceived(
                "db-err-agent",
                new HeartbeatMessage("db-err-agent", Instant.now(), 42.0, 4000L, 8000L, 50.0),
                Instant.now()
        );

        assertTrue(dbErrorReported.await(5, TimeUnit.SECONDS));
        assertEquals(1, dbErrors.size());
        assertTrue(dbErrors.get(0).contains("Simulated SQLite disk error"));

        // Service remains healthy in memory and continues accepting updates without crashing
        service.onHeartbeatReceived(
                "db-err-agent",
                new HeartbeatMessage("db-err-agent", Instant.now(), 45.0, 4200L, 8000L, 52.5),
                Instant.now()
        );
        assertEquals(DeviceStatus.ONLINE, service.getDevice("db-err-agent").status());
        assertEquals(45.0, service.getDevice("db-err-agent").latestCpuPercent());

        persistence.flushAndShutdown();
    }
}
