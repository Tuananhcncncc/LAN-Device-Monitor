package com.landevicemonitor.server.service;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.common.protocol.HeartbeatMessage;
import com.landevicemonitor.server.network.AgentSessionInfo;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class DeviceMonitorServiceTest {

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
    void transitionsOnlineToOfflineStrictlyPastTimeoutWithoutDuplicateEvents() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T00:00:00Z"));
        List<MonitorEvent> recordedEvents = new ArrayList<>();
        DeviceMonitorService service = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onEventRecorded(MonitorEvent event) {
                        recordedEvents.add(event);
                    }
                },
                clock,
                Duration.ofSeconds(15),
                Duration.ofSeconds(1)
        );

        service.onAgentRegistered(new AgentSessionInfo(
                "agent-1", "PC-01", "192.168.1.10", "Windows 11", "1.0.0",
                DeviceStatus.ONLINE, clock.instant(), clock.instant()
        ), false);

        assertEquals(DeviceStatus.ONLINE, service.getDevice("agent-1").status());
        assertEquals(1, recordedEvents.size());
        assertEquals(EventType.DEVICE_REGISTERED, recordedEvents.get(0).eventType());

        // Heartbeat with skewed agentTime (1 hour in the past) must NOT cause premature timeout
        clock.advance(Duration.ofSeconds(5));
        service.onHeartbeatReceived(
                "agent-1",
                new HeartbeatMessage("agent-1", clock.instant().minus(Duration.ofHours(1)), 12.0, null, null, null),
                clock.instant()
        );
        assertEquals(clock.instant(), service.getDevice("agent-1").lastSeen());
        assertEquals(1, recordedEvents.size()); // Still only DEVICE_REGISTERED

        // Exactly at 15s boundary (now - lastSeen == 15s, NOT > 15s): must stay ONLINE
        clock.advance(Duration.ofSeconds(15));
        service.checkTimeouts();
        assertEquals(DeviceStatus.ONLINE, service.getDevice("agent-1").status());
        assertEquals(1, recordedEvents.size());

        // Strictly past 15s timeout: transitions to OFFLINE and emits DEVICE_OFFLINE once
        clock.advance(Duration.ofMillis(1));
        service.checkTimeouts();
        Device offline = service.getDevice("agent-1");
        assertEquals(DeviceStatus.OFFLINE, offline.status());
        assertNotNull(offline.statusReason());
        assertEquals(2, recordedEvents.size());
        assertEquals(EventType.DEVICE_OFFLINE, recordedEvents.get(1).eventType());

        // Repeated timeout evaluations must NOT emit duplicate DEVICE_OFFLINE events
        clock.advance(Duration.ofSeconds(30));
        service.checkTimeouts();
        service.checkTimeouts();
        assertEquals(2, recordedEvents.size());
    }

    @Test
    void reconnectAfterOfflineTransitionsToOnlineAndEmitsReconnectOnce() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T00:00:00Z"));
        List<MonitorEvent> recordedEvents = new ArrayList<>();
        DeviceMonitorService service = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onEventRecorded(MonitorEvent event) {
                        recordedEvents.add(event);
                    }
                },
                clock,
                Duration.ofSeconds(15),
                Duration.ofSeconds(1)
        );

        service.onAgentRegistered(new AgentSessionInfo(
                "agent-2", "PC-02", "192.168.1.20", "Windows 11", "1.0.0",
                DeviceStatus.ONLINE, clock.instant(), clock.instant()
        ), false);

        clock.advance(Duration.ofSeconds(16));
        service.checkTimeouts();
        assertEquals(DeviceStatus.OFFLINE, service.getDevice("agent-2").status());
        assertEquals(2, recordedEvents.size());
        assertEquals(EventType.DEVICE_OFFLINE, recordedEvents.get(1).eventType());

        // Agent reconnects and re-registers from a new IP
        clock.advance(Duration.ofSeconds(4));
        service.onAgentRegistered(new AgentSessionInfo(
                "agent-2", "PC-02", "192.168.1.21", "Windows 11", "1.0.0",
                DeviceStatus.ONLINE, clock.instant(), clock.instant()
        ), false);

        Device onlineAgain = service.getDevice("agent-2");
        assertEquals(DeviceStatus.ONLINE, onlineAgain.status());
        assertEquals("192.168.1.21", onlineAgain.lastIp());
        assertNull(onlineAgain.statusReason());
        assertEquals(1, service.getDevicesSnapshot().size()); // No duplicate device entry
        assertEquals(3, recordedEvents.size());
        assertEquals(EventType.DEVICE_RECONNECTED, recordedEvents.get(2).eventType());

        // Subsequent heartbeats while ONLINE emit no duplicate reconnect/online events
        clock.advance(Duration.ofSeconds(5));
        service.onHeartbeatReceived(
                "agent-2",
                new HeartbeatMessage("agent-2", clock.instant(), null, null, null, null),
                clock.instant()
        );
        assertEquals(3, recordedEvents.size());
    }

    @Test
    void agentDisconnectUpdatesLastDisconnectAndKeepsDeviceUntilTimeout() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T00:00:00Z"));
        List<MonitorEvent> recordedEvents = new ArrayList<>();
        DeviceMonitorService service = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onEventRecorded(MonitorEvent event) {
                        recordedEvents.add(event);
                    }
                },
                clock,
                Duration.ofSeconds(15),
                Duration.ofSeconds(1)
        );

        service.onAgentRegistered(new AgentSessionInfo(
                "agent-3", "PC-03", "192.168.1.30", "Linux", "1.0.0",
                DeviceStatus.ONLINE, clock.instant(), clock.instant()
        ), false);

        clock.advance(Duration.ofSeconds(2));
        service.onAgentDisconnected("agent-3", "192.168.1.30", "EOF received");

        Device tracked = service.getDevice("agent-3");
        assertNotNull(tracked);
        assertEquals(clock.instant(), tracked.lastDisconnect());
        assertEquals(DeviceStatus.ONLINE, tracked.status());
        assertEquals(EventType.AGENT_DISCONNECTED, recordedEvents.get(1).eventType());

        clock.advance(Duration.ofSeconds(16));
        service.checkTimeouts();
        assertEquals(DeviceStatus.OFFLINE, service.getDevice("agent-3").status());
        assertEquals(EventType.DEVICE_OFFLINE, recordedEvents.get(2).eventType());
    }
}
