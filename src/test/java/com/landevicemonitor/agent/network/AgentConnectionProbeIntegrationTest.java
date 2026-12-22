package com.landevicemonitor.agent.network;

import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.server.network.TcpServer;
import com.landevicemonitor.server.service.DeviceMonitorService;
import com.landevicemonitor.server.service.MonitorEventListener;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentConnectionProbeIntegrationTest {

    @Test
    void probesServerReachabilityWithoutCreatingPersistentDeviceSession() throws Exception {
        DeviceMonitorService monitorService = new DeviceMonitorService(new MonitorEventListener() { });
        TcpServer server = new TcpServer(monitorService);
        server.start("127.0.0.1", 0);
        int port = server.getBoundPort();

        try {
            AgentTcpClient.ConnectionTestResult reachable = AgentTcpClient.testConnection("127.0.0.1", port);
            assertTrue(reachable.reachable());
            assertTrue(reachable.latencyMs() >= 1L);

            // Give server session thread a brief moment to clean up EOF probe
            Thread.sleep(100);
            assertEquals(0, server.getActiveSessionCount());
            assertTrue(monitorService.getDevicesSnapshot().isEmpty());
            assertTrue(monitorService.getRecentEventsSnapshot().stream()
                    .noneMatch(e -> e.eventType() == EventType.DEVICE_REGISTERED));
        } finally {
            server.stop();
        }
    }

    @Test
    void reportsUnreachablePortAndInvalidInputCleanly() throws Exception {
        int closedPort;
        try (ServerSocket ss = new ServerSocket(0)) {
            closedPort = ss.getLocalPort();
        }

        AgentTcpClient.ConnectionTestResult closedResult = AgentTcpClient.testConnection("127.0.0.1", closedPort);
        assertFalse(closedResult.reachable());
        assertFalse(closedResult.message().isBlank());

        assertFalse(AgentTcpClient.testConnection("", 5050).reachable());
        assertFalse(AgentTcpClient.testConnection("127.0.0.1", 99999).reachable());
    }

    @Test
    void reconnectingWithUpdatedTargetPortAndHeartbeatIntervalWorksCleanly() throws Exception {
        DeviceMonitorService monitorA = new DeviceMonitorService(new MonitorEventListener() { });
        TcpServer serverA = new TcpServer(monitorA);
        serverA.start("127.0.0.1", 0);

        DeviceMonitorService monitorB = new DeviceMonitorService(new MonitorEventListener() { });
        TcpServer serverB = new TcpServer(monitorB);
        serverB.start("127.0.0.1", 0);

        CountDownLatch connectedA = new CountDownLatch(1);
        CountDownLatch connectedB = new CountDownLatch(1);
        CountDownLatch heartbeatsOnB = new CountDownLatch(2);

        AgentTcpClient client = new AgentTcpClient(
                "reconfig-agent-1",
                new AgentNetworkListener() {
                    @Override
                    public void onStatusChanged(AgentConnectionStatus status, String detail) {
                        if (status == AgentConnectionStatus.CONNECTED) {
                            if (detail != null && detail.contains(":" + serverA.getBoundPort())) {
                                connectedA.countDown();
                            } else if (detail != null && detail.contains(":" + serverB.getBoundPort())) {
                                connectedB.countDown();
                            }
                        }
                    }

                    @Override
                    public void onHeartbeatSent(Instant sentTime) {
                        if (monitorB.getDevice("reconfig-agent-1") != null) {
                            heartbeatsOnB.countDown();
                        }
                    }
                },
                new ReconnectBackoffPolicy(Duration.ofMillis(100))
        );

        try {
            client.connect("127.0.0.1", serverA.getBoundPort(), Duration.ofSeconds(5));
            assertTrue(connectedA.await(5, TimeUnit.SECONDS));
            assertEquals(DeviceStatus.ONLINE, monitorA.getDevice("reconfig-agent-1").status());

            client.disconnect();
            assertEquals(AgentConnectionStatus.DISCONNECTED, client.getStatus());

            // Connect with updated port and faster heartbeat interval
            client.connect("127.0.0.1", serverB.getBoundPort(), Duration.ofMillis(100));
            assertTrue(connectedB.await(5, TimeUnit.SECONDS));
            assertTrue(heartbeatsOnB.await(5, TimeUnit.SECONDS));
            assertEquals(DeviceStatus.ONLINE, monitorB.getDevice("reconfig-agent-1").status());
        } finally {
            client.shutdown();
            serverA.stop();
            serverB.stop();
        }
    }
}
