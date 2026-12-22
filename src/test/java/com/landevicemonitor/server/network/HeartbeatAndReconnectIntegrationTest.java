package com.landevicemonitor.server.network;

import com.landevicemonitor.agent.network.AgentConnectionStatus;
import com.landevicemonitor.agent.network.AgentNetworkListener;
import com.landevicemonitor.agent.network.AgentTcpClient;
import com.landevicemonitor.agent.network.ReconnectBackoffPolicy;
import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.server.service.DeviceMonitorService;
import com.landevicemonitor.server.service.MonitorEventListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeartbeatAndReconnectIntegrationTest {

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
    void manualDisconnectStopsHeartbeatAndTriggersOfflineAfterTimeout() throws Exception {
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch heartbeats = new CountDownLatch(2);
        CountDownLatch disconnectedEvent = new CountDownLatch(1);
        CountDownLatch offlineEvent = new CountDownLatch(1);
        List<MonitorEvent> events = new CopyOnWriteArrayList<>();

        monitorService = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onEventRecorded(MonitorEvent event) {
                        events.add(event);
                        if (event.eventType() == EventType.DEVICE_REGISTERED) {
                            registered.countDown();
                        } else if (event.eventType() == EventType.AGENT_DISCONNECTED) {
                            disconnectedEvent.countDown();
                        } else if (event.eventType() == EventType.DEVICE_OFFLINE) {
                            offlineEvent.countDown();
                        }
                    }
                },
                Clock.systemUTC(),
                Duration.ofMillis(450),
                Duration.ofMillis(80)
        );
        monitorService.startTimeoutMonitor();

        server = new TcpServer(monitorService);
        server.start("127.0.0.1", 0);
        int port = server.getBoundPort();

        AtomicInteger sentHeartbeats = new AtomicInteger(0);
        client = new AgentTcpClient("hb-agent-1", new AgentNetworkListener() {
            @Override
            public void onHeartbeatSent(Instant sentTime) {
                sentHeartbeats.incrementAndGet();
                heartbeats.countDown();
            }
        });
        client.connect("127.0.0.1", port, Duration.ofMillis(100));

        assertTrue(registered.await(5, TimeUnit.SECONDS));
        assertTrue(heartbeats.await(5, TimeUnit.SECONDS));
        assertEquals(DeviceStatus.ONLINE, monitorService.getDevice("hb-agent-1").status());

        // Intentional Exit/Disconnect: must NOT auto-reconnect, and Server transitions to OFFLINE after timeout
        client.disconnect();
        assertEquals(AgentConnectionStatus.DISCONNECTED, client.getStatus());
        assertTrue(disconnectedEvent.await(5, TimeUnit.SECONDS));
        assertTrue(offlineEvent.await(5, TimeUnit.SECONDS));

        Device tracked = monitorService.getDevice("hb-agent-1");
        assertEquals(DeviceStatus.OFFLINE, tracked.status());
        long offlineCount = events.stream().filter(e -> e.eventType() == EventType.DEVICE_OFFLINE).count();
        assertEquals(1, offlineCount);
    }

    @Test
    void agentReconnectsWithBackoffWhenServerRestarts() throws Exception {
        CountDownLatch firstConnect = new CountDownLatch(1);
        CountDownLatch enteredReconnecting = new CountDownLatch(1);
        CountDownLatch reconnectedOnAgent = new CountDownLatch(1);
        CountDownLatch offlineOnServer = new CountDownLatch(1);
        CountDownLatch reconnectedOnServer = new CountDownLatch(1);

        monitorService = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onEventRecorded(MonitorEvent event) {
                        if (event.eventType() == EventType.DEVICE_OFFLINE) {
                            offlineOnServer.countDown();
                        } else if (event.eventType() == EventType.DEVICE_RECONNECTED) {
                            reconnectedOnServer.countDown();
                        }
                    }
                },
                Clock.systemUTC(),
                Duration.ofMillis(350),
                Duration.ofMillis(60)
        );
        monitorService.startTimeoutMonitor();

        server = new TcpServer(monitorService);
        server.start("127.0.0.1", 0);
        int port = server.getBoundPort();

        AtomicInteger connectCount = new AtomicInteger(0);
        client = new AgentTcpClient(
                "reconnect-agent-1",
                new AgentNetworkListener() {
                    @Override
                    public void onStatusChanged(AgentConnectionStatus status, String detail) {
                        if (status == AgentConnectionStatus.CONNECTED) {
                            int count = connectCount.incrementAndGet();
                            if (count == 1) {
                                firstConnect.countDown();
                            } else if (count >= 2) {
                                reconnectedOnAgent.countDown();
                            }
                        } else if (status == AgentConnectionStatus.RECONNECTING) {
                            enteredReconnecting.countDown();
                        }
                    }
                },
                new ReconnectBackoffPolicy(Duration.ofMillis(120), Duration.ofMillis(200))
        );
        client.connect("127.0.0.1", port, Duration.ofMillis(100));
        assertTrue(firstConnect.await(5, TimeUnit.SECONDS));

        // Simulate Server abrupt stop / restart
        server.stop();
        assertTrue(enteredReconnecting.await(5, TimeUnit.SECONDS));
        assertTrue(offlineOnServer.await(5, TimeUnit.SECONDS));

        // Restart Server on the same port; Agent must reconnect automatically
        server.start("127.0.0.1", port);
        assertTrue(reconnectedOnAgent.await(5, TimeUnit.SECONDS));
        assertTrue(reconnectedOnServer.await(5, TimeUnit.SECONDS));

        assertEquals(1, monitorService.getDevicesSnapshot().size());
        assertEquals(DeviceStatus.ONLINE, monitorService.getDevice("reconnect-agent-1").status());
    }
}
