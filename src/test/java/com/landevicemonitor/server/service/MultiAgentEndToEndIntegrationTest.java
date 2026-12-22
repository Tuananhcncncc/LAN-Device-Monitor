package com.landevicemonitor.server.service;

import com.landevicemonitor.agent.network.AgentConnectionStatus;
import com.landevicemonitor.agent.network.AgentNetworkListener;
import com.landevicemonitor.agent.network.AgentTcpClient;
import com.landevicemonitor.agent.network.ReconnectBackoffPolicy;
import com.landevicemonitor.agent.service.OshiMetricsCollector;
import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MetricSample;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.server.network.TcpServer;
import com.landevicemonitor.server.repository.SqliteConnectionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MultiAgentEndToEndIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void runsFullMultiAgentLifecycleWithOshiSqliteAndCsvExport() throws Exception {
        Path dbPath = tempDir.resolve("e2e_multi.db");
        List<String> dbErrors = new CopyOnWriteArrayList<>();

        CountDownLatch twoAgentsOnline = new CountDownLatch(2);
        CountDownLatch agent1Offline = new CountDownLatch(1);
        CountDownLatch agent1Reconnected = new CountDownLatch(1);
        CountDownLatch metricsStored = new CountDownLatch(2);

        MonitorPersistenceService persistence =
                new MonitorPersistenceService(new SqliteConnectionFactory(dbPath), dbErrors::add);
        DeviceMonitorService monitor = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onDeviceUpdated(Device device) {
                        if (device.latestRamPercent() != null) {
                            metricsStored.countDown();
                        }
                    }

                    @Override
                    public void onEventRecorded(MonitorEvent event) {
                        if (event.eventType() == EventType.DEVICE_REGISTERED) {
                            twoAgentsOnline.countDown();
                        } else if (event.eventType() == EventType.DEVICE_OFFLINE
                                && "multi-agent-1".equals(event.agentId())) {
                            agent1Offline.countDown();
                        } else if (event.eventType() == EventType.DEVICE_RECONNECTED
                                && "multi-agent-1".equals(event.agentId())) {
                            agent1Reconnected.countDown();
                        }
                    }
                },
                Clock.systemUTC(),
                Duration.ofMillis(450),
                Duration.ofMillis(60),
                persistence
        );
        monitor.initializeFromStorage();
        monitor.setOfflineTimeout(Duration.ofMillis(450));
        monitor.startTimeoutMonitor();

        TcpServer server = new TcpServer(monitor);
        server.start("127.0.0.1", 0);
        int port = server.getBoundPort();

        OshiMetricsCollector collector1 = new OshiMetricsCollector();
        collector1.warmUp();
        OshiMetricsCollector collector2 = new OshiMetricsCollector();
        collector2.warmUp();

        CountDownLatch client1Up = new CountDownLatch(1);
        CountDownLatch client2Up = new CountDownLatch(1);

        AgentTcpClient client1 = new AgentTcpClient(
                "multi-agent-1",
                new AgentNetworkListener() {
                    @Override
                    public void onStatusChanged(AgentConnectionStatus status, String detail) {
                        if (status == AgentConnectionStatus.CONNECTED) {
                            client1Up.countDown();
                        }
                    }
                },
                new ReconnectBackoffPolicy(Duration.ofMillis(100)),
                collector1::sample
        );
        AgentTcpClient client2 = new AgentTcpClient(
                "multi-agent-2",
                new AgentNetworkListener() {
                    @Override
                    public void onStatusChanged(AgentConnectionStatus status, String detail) {
                        if (status == AgentConnectionStatus.CONNECTED) {
                            client2Up.countDown();
                        }
                    }
                },
                new ReconnectBackoffPolicy(Duration.ofMillis(100)),
                collector2::sample
        );

        try {
            client1.connect("127.0.0.1", port, Duration.ofMillis(120));
            client2.connect("127.0.0.1", port, Duration.ofMillis(120));

            assertTrue(client1Up.await(5, TimeUnit.SECONDS));
            assertTrue(client2Up.await(5, TimeUnit.SECONDS));
            assertTrue(twoAgentsOnline.await(5, TimeUnit.SECONDS));
            assertTrue(metricsStored.await(5, TimeUnit.SECONDS));

            // Disconnect Agent 1 -> goes OFFLINE while Agent 2 stays ONLINE
            client1.disconnect();
            assertTrue(agent1Offline.await(5, TimeUnit.SECONDS));
            assertEquals(DeviceStatus.OFFLINE, monitor.getDevice("multi-agent-1").status());
            assertEquals(DeviceStatus.ONLINE, monitor.getDevice("multi-agent-2").status());

            // Reconnect Agent 1 -> transitions back to ONLINE without duplicate device rows
            client1.connect("127.0.0.1", port, Duration.ofMillis(120));
            assertTrue(agent1Reconnected.await(5, TimeUnit.SECONDS));
            assertEquals(DeviceStatus.ONLINE, monitor.getDevice("multi-agent-1").status());
            assertEquals(2, monitor.getDevicesSnapshot().size());
        } finally {
            client1.shutdown();
            client2.shutdown();
            monitor.stopTimeoutMonitor();
            server.stop();
            persistence.flushAndShutdown();
        }

        assertTrue(dbErrors.isEmpty(), "Unexpected DB errors: " + dbErrors);

        // Export devices, events, and metrics to CSV and verify
        CsvExportService csv = new CsvExportService();
        Path devicesCsv = tempDir.resolve("out/devices.csv");
        Path eventsCsv = tempDir.resolve("out/events.csv");
        Path metricsCsv = tempDir.resolve("out/metrics.csv");

        List<Device> finalDevices = persistence.getDeviceRepository().findAll();
        List<MonitorEvent> finalEvents = persistence.getEventRepository().findRecent(100);
        List<MetricSample> finalMetrics = persistence.getMetricRepository()
                .findByTimeRange(Instant.EPOCH, Instant.now().plusSeconds(60));

        assertEquals(2, csv.exportDevices(devicesCsv, finalDevices));
        assertTrue(csv.exportEvents(eventsCsv, finalEvents) >= 4);
        assertTrue(csv.exportMetrics(metricsCsv, finalMetrics,
                Map.of("multi-agent-1", "Agent One", "multi-agent-2", "Agent Two")) >= 2);

        assertTrue(Files.size(devicesCsv) > 50);
        assertTrue(Files.size(eventsCsv) > 50);
        assertTrue(Files.size(metricsCsv) > 50);
    }
}
