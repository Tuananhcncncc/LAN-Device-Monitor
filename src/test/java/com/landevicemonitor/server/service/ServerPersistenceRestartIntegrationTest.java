package com.landevicemonitor.server.service;

import com.landevicemonitor.agent.network.AgentConnectionStatus;
import com.landevicemonitor.agent.network.AgentNetworkListener;
import com.landevicemonitor.agent.network.AgentTcpClient;
import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.server.network.AgentSessionInfo;
import com.landevicemonitor.server.network.TcpServer;
import com.landevicemonitor.server.repository.SqliteConnectionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerPersistenceRestartIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void persistsDevicesAliasAndEventsAcrossServerRestart() throws Exception {
        Path dbPath = tempDir.resolve("lan_monitor.db");
        List<String> dbErrors = new CopyOnWriteArrayList<>();

        // --- Run 1: Register agent, set alias, disconnect, shut down Server ---
        SqliteConnectionFactory factory1 = new SqliteConnectionFactory(dbPath);
        MonitorPersistenceService persistence1 = new MonitorPersistenceService(factory1, dbErrors::add);
        CountDownLatch agentRegistered = new CountDownLatch(1);
        DeviceMonitorService service1 = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onEventRecorded(MonitorEvent event) {
                        if (event.eventType() == EventType.DEVICE_REGISTERED) {
                            agentRegistered.countDown();
                        }
                    }
                },
                Clock.systemUTC(),
                Duration.ofSeconds(15),
                Duration.ofSeconds(1),
                persistence1
        );
        service1.initializeFromStorage();
        service1.startTimeoutMonitor();

        TcpServer server1 = new TcpServer(service1);
        server1.start("127.0.0.1", 0);
        int port = server1.getBoundPort();

        CountDownLatch clientConnected = new CountDownLatch(1);
        AgentTcpClient client = new AgentTcpClient("persist-agent-1", new AgentNetworkListener() {
            @Override
            public void onStatusChanged(AgentConnectionStatus status, String detail) {
                if (status == AgentConnectionStatus.CONNECTED) {
                    clientConnected.countDown();
                }
            }
        });

        try {
            client.connect("127.0.0.1", port, Duration.ofSeconds(5));
            assertTrue(clientConnected.await(5, TimeUnit.SECONDS));
            assertTrue(agentRegistered.await(5, TimeUnit.SECONDS));

            service1.updateDeviceAlias("persist-agent-1", "Lab-PC-01");
            client.disconnect();
        } finally {
            client.shutdown();
            service1.stopTimeoutMonitor();
            server1.stop();
            persistence1.flushAndShutdown();
        }
        assertTrue(dbErrors.isEmpty(), "Unexpected DB errors in run 1: " + dbErrors);

        // --- Run 2: New Server instances restore devices and events from the same SQLite DB ---
        SqliteConnectionFactory factory2 = new SqliteConnectionFactory(dbPath);
        MonitorPersistenceService persistence2 = new MonitorPersistenceService(factory2, dbErrors::add);
        List<Device> restoredDevices = new ArrayList<>();
        List<MonitorEvent> restoredEvents = new ArrayList<>();
        DeviceMonitorService service2 = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onStateRestored(
                            List<Device> devices,
                            List<MonitorEvent> events,
                            java.util.Map<String, String> settings
                    ) {
                        restoredDevices.addAll(devices);
                        restoredEvents.addAll(events);
                    }
                },
                Clock.systemUTC(),
                Duration.ofSeconds(15),
                Duration.ofSeconds(1),
                persistence2
        );
        try {
            service2.initializeFromStorage();

            assertEquals(1, restoredDevices.size());
            Device restored = service2.getDevice("persist-agent-1");
            assertNotNull(restored);
            assertEquals("Lab-PC-01", restored.alias());
            assertEquals("127.0.0.1", restored.lastIp());
            assertEquals(DeviceStatus.UNKNOWN, restored.status());
            assertNotNull(restored.lastDisconnect());

            assertTrue(restoredEvents.stream().anyMatch(e -> e.eventType() == EventType.DEVICE_REGISTERED));
            assertTrue(restoredEvents.stream().anyMatch(e -> e.eventType() == EventType.SERVER_STARTED));
            assertTrue(restoredEvents.stream().anyMatch(e -> e.eventType() == EventType.SERVER_STOPPED));

            // Re-registering restored UNKNOWN device transitions it to ONLINE without duplicating row
            service2.onAgentRegistered(new AgentSessionInfo(
                    "persist-agent-1", restored.hostname(), "127.0.0.1", restored.osName(), "1.0.0",
                    DeviceStatus.ONLINE, Instant.now(), Instant.now()
            ), false);
            assertEquals(DeviceStatus.ONLINE, service2.getDevice("persist-agent-1").status());
            assertEquals(1, service2.getDevicesSnapshot().size());
        } finally {
            persistence2.flushAndShutdown();
        }
        assertTrue(dbErrors.isEmpty(), "Unexpected DB errors in run 2: " + dbErrors);
    }
}
