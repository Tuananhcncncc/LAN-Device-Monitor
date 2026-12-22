package com.landevicemonitor.server.network;

import com.landevicemonitor.agent.network.AgentConnectionStatus;
import com.landevicemonitor.agent.network.AgentNetworkListener;
import com.landevicemonitor.agent.network.AgentTcpClient;
import com.landevicemonitor.agent.network.ReconnectBackoffPolicy;
import com.landevicemonitor.agent.service.MetricsSnapshot;
import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.server.service.DeviceMonitorService;
import com.landevicemonitor.server.service.MonitorEventListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentIpConsistencyIntegrationTest {

    private TcpServer server;
    private DeviceMonitorService monitorService;
    private AgentTcpClient client;

    @AfterEach
    void tearDown() {
        if (client != null) {
            client.shutdown();
        }
        if (monitorService != null) {
            monitorService.stopTimeoutMonitor();
        }
        if (server != null) {
            server.stop();
        }
    }

    @Test
    void selectedAgentIpv4IsUsedConsistentlyInRegisterHeartbeatAndServerDeviceRecord() throws Exception {
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch updatedToSecondIp = new CountDownLatch(1);

        monitorService = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onEventRecorded(MonitorEvent event) {
                        if (event.eventType() == EventType.DEVICE_REGISTERED) {
                            registered.countDown();
                        }
                    }

                    @Override
                    public void onDeviceUpdated(Device device) {
                        if ("10.20.30.40".equals(device.lastIp())) {
                            updatedToSecondIp.countDown();
                        }
                    }
                },
                Clock.systemUTC(),
                Duration.ofSeconds(15),
                Duration.ofMillis(200)
        );
        monitorService.startTimeoutMonitor();

        server = new TcpServer(monitorService);
        server.start("127.0.0.1", 0);
        int port = server.getBoundPort();

        AtomicReference<String> selectedAgentIp = new AtomicReference<>("192.168.61.198");
        CountDownLatch connected = new CountDownLatch(1);
        CountDownLatch heartbeatSent = new CountDownLatch(1);

        client = new AgentTcpClient(
                "ip-consistent-agent",
                new AgentNetworkListener() {
                    @Override
                    public void onStatusChanged(AgentConnectionStatus status, String detail) {
                        if (status == AgentConnectionStatus.CONNECTED) {
                            connected.countDown();
                        }
                    }

                    @Override
                    public void onHeartbeatSent(Instant sentTime) {
                        heartbeatSent.countDown();
                    }
                },
                new ReconnectBackoffPolicy(),
                () -> new MetricsSnapshot(Instant.now(), 12.5, 4_000_000_000L, 16_000_000_000L, 25.0),
                selectedAgentIp::get
        );

        client.connect("127.0.0.1", port, Duration.ofMillis(120));

        assertTrue(connected.await(5, TimeUnit.SECONDS));
        assertTrue(registered.await(5, TimeUnit.SECONDS));
        assertTrue(heartbeatSent.await(5, TimeUnit.SECONDS));

        Device device = monitorService.getDevice("ip-consistent-agent");
        assertNotNull(device);
        assertEquals("192.168.61.198", device.lastIp());

        // Switching selected adapter IP propagates on subsequent HEARTBEAT without changing Server Host/IP
        selectedAgentIp.set("10.20.30.40");
        assertTrue(updatedToSecondIp.await(5, TimeUnit.SECONDS));
        assertEquals("10.20.30.40", monitorService.getDevice("ip-consistent-agent").lastIp());
    }
}
