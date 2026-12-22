package com.landevicemonitor.server.service;

import com.landevicemonitor.agent.network.AgentConnectionStatus;
import com.landevicemonitor.agent.network.AgentNetworkListener;
import com.landevicemonitor.agent.network.AgentTcpClient;
import com.landevicemonitor.agent.network.ReconnectBackoffPolicy;
import com.landevicemonitor.agent.service.MetricsSnapshot;
import com.landevicemonitor.agent.service.ResourceAlertTracker;
import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.common.model.ResourceType;
import com.landevicemonitor.server.network.TcpServer;
import com.landevicemonitor.server.repository.SqliteConnectionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatAndAlertEndToEndIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void supportsTwoAgentIsolatedChatLongVietnameseMessagesAutoReloadOfflineGuardAndHeartbeats() throws Exception {
        Path dbPath = tempDir.resolve("chat_e2e.db");
        SqliteConnectionFactory factory = new SqliteConnectionFactory(dbPath);
        MonitorPersistenceService persistence = new MonitorPersistenceService(factory, msg -> { });
        ChatService chatService = new ChatService(persistence);

        CountDownLatch agent1ReceivedFromServer = new CountDownLatch(1);
        CountDownLatch serverAckFromAgent1 = new CountDownLatch(1);
        CountDownLatch serverReceivedFromAgent1 = new CountDownLatch(1);
        CountDownLatch serverReceivedLongVietnamese = new CountDownLatch(1);
        CountDownLatch agent1HistoryReloaded = new CountDownLatch(1);

        chatService.addListener(new ChatEventListener() {
            @Override
            public void onChatMessageRecorded(ChatMessage message) {
                if ("chat-agent-1".equals(message.agentId()) && message.sender() == ChatSender.AGENT) {
                    if (message.content().startsWith("Xin chào Server")) {
                        serverReceivedFromAgent1.countDown();
                    }
                    if (message.content().length() > 1000 && message.content().contains("tiếng Việt có dấu")) {
                        serverReceivedLongVietnamese.countDown();
                    }
                }
            }

            @Override
            public void onChatDeliveryUpdated(String agentId, String messageId, ChatDeliveryStatus deliveryStatus) {
                if ("chat-agent-1".equals(agentId) && deliveryStatus == ChatDeliveryStatus.DELIVERED) {
                    serverAckFromAgent1.countDown();
                }
            }
        });

        DeviceMonitorService monitorService = new DeviceMonitorService(
                new MonitorEventListener() { },
                Clock.systemUTC(),
                Duration.ofSeconds(15),
                Duration.ofMillis(100),
                persistence
        );
        monitorService.setChatService(chatService);
        monitorService.initializeFromStorage();
        monitorService.startTimeoutMonitor();

        TcpServer server = new TcpServer(monitorService);
        chatService.setTcpServer(server);
        server.start("127.0.0.1", 0);
        int port = server.getBoundPort();

        List<ChatMessage> agent1Inbox = new CopyOnWriteArrayList<>();
        List<ChatMessage> agent2Inbox = new CopyOnWriteArrayList<>();
        List<ChatMessage> agent1ReconnectedHistory = new CopyOnWriteArrayList<>();
        CountDownLatch agent1Connected = new CountDownLatch(1);
        CountDownLatch agent2Connected = new CountDownLatch(1);
        CountDownLatch agent1ServerSavedAck = new CountDownLatch(1);
        AtomicInteger agent1Heartbeats = new AtomicInteger(0);

        AgentTcpClient agent1 = new AgentTcpClient(
                "chat-agent-1",
                new AgentNetworkListener() {
                    @Override
                    public void onStatusChanged(AgentConnectionStatus status, String detail) {
                        if (status == AgentConnectionStatus.CONNECTED) {
                            agent1Connected.countDown();
                        }
                    }

                    @Override
                    public void onHeartbeatSent(Instant sentTime) {
                        agent1Heartbeats.incrementAndGet();
                    }

                    @Override
                    public void onChatMessageReceived(ChatMessage message) {
                        agent1Inbox.add(message);
                        agent1ReceivedFromServer.countDown();
                    }

                    @Override
                    public void onChatDeliveryUpdated(String messageId, ChatDeliveryStatus deliveryStatus) {
                        if (deliveryStatus == ChatDeliveryStatus.SAVED_AT_SERVER) {
                            agent1ServerSavedAck.countDown();
                        }
                    }
                },
                new ReconnectBackoffPolicy(Duration.ofMillis(100)),
                () -> new MetricsSnapshot(Instant.now(), 20.0, 2_000_000_000L, 8_000_000_000L, 25.0),
                () -> "192.168.61.101"
        );

        AgentTcpClient agent2 = new AgentTcpClient(
                "chat-agent-2",
                new AgentNetworkListener() {
                    @Override
                    public void onStatusChanged(AgentConnectionStatus status, String detail) {
                        if (status == AgentConnectionStatus.CONNECTED) {
                            agent2Connected.countDown();
                        }
                    }

                    @Override
                    public void onChatMessageReceived(ChatMessage message) {
                        agent2Inbox.add(message);
                    }
                },
                new ReconnectBackoffPolicy(Duration.ofMillis(100)),
                () -> new MetricsSnapshot(Instant.now(), 15.0, 2_000_000_000L, 8_000_000_000L, 25.0),
                () -> "192.168.61.102"
        );

        AgentTcpClient agent1Reconnect = null;
        try {
            agent1.connect("127.0.0.1", port, Duration.ofMillis(100));
            agent2.connect("127.0.0.1", port, Duration.ofMillis(100));
            assertTrue(agent1Connected.await(5, TimeUnit.SECONDS));
            assertTrue(agent2Connected.await(5, TimeUnit.SECONDS));

            // 1. Agent 1 sends message to Server -> Server persists & sends SAVED_AT_SERVER ACK
            ChatMessage fromA1 = new ChatMessage(
                    UUID.randomUUID().toString(), "chat-agent-1", ChatSender.AGENT,
                    "Xin chào Server từ PC-01", Instant.now(), ChatDeliveryStatus.PENDING);
            agent1.sendChatMessage(fromA1);
            assertTrue(serverReceivedFromAgent1.await(5, TimeUnit.SECONDS));
            assertTrue(agent1ServerSavedAck.await(5, TimeUnit.SECONDS));

            // 2. Long Vietnamese message (> 1000 chars)
            String longVietnamese = "Kiểm tra tin nhắn dài tiếng Việt có dấu ă â đ ê ô ơ ư: "
                    + "Hệ thống giám sát mạng LAN hoạt động ổn định. ".repeat(25);
            agent1.sendChatMessage(new ChatMessage(
                    UUID.randomUUID().toString(), "chat-agent-1", ChatSender.AGENT,
                    longVietnamese, Instant.now(), ChatDeliveryStatus.PENDING));
            assertTrue(serverReceivedLongVietnamese.await(5, TimeUnit.SECONDS));

            // 3. Server sends consecutive targeted messages to Agent 1 -> ONLY Agent 1 receives; Agent 2 sees nothing
            ChatMessage fromServerToA1 = chatService.sendServerMessage("chat-agent-1", "Phản hồi riêng cho PC-01");
            ChatMessage secondServerToA1 = chatService.sendServerMessage("chat-agent-1", "Tin nhắn thứ 2 liên tiếp tới PC-01");
            assertEquals(ChatDeliveryStatus.SAVED_AT_SERVER, fromServerToA1.deliveryStatus());
            assertTrue(agent1ReceivedFromServer.await(5, TimeUnit.SECONDS));
            assertTrue(serverAckFromAgent1.await(5, TimeUnit.SECONDS));
            Thread.sleep(150);
            assertEquals(2, agent1Inbox.size());
            assertEquals("Phản hồi riêng cho PC-01", agent1Inbox.get(0).content());
            assertEquals("Tin nhắn thứ 2 liên tiếp tới PC-01", agent1Inbox.get(1).content());
            assertTrue(agent2Inbox.isEmpty(), "Agent 2 must never receive Agent 1's private messages");

            // Heartbeats continue smoothly alongside chat traffic
            Thread.sleep(350);
            assertTrue(agent1Heartbeats.get() >= 2, "Heartbeat loop must stay active during chat");

            // 4. Shut down Agent 1 -> offline guard blocks sending while Agent 2 stays unaffected
            agent1.shutdown();
            Thread.sleep(150);
            assertThrows(IllegalStateException.class,
                    () -> chatService.sendServerMessage("chat-agent-1", "Không gửi được khi offline"));

            ChatMessage toA2 = chatService.sendServerMessage("chat-agent-2", "Tin nhắn riêng cho PC-02");
            assertEquals("chat-agent-2", toA2.agentId());
            Thread.sleep(150);
            assertEquals(1, agent2Inbox.size());
            assertEquals("Tin nhắn riêng cho PC-02", agent2Inbox.get(0).content());

            // 5. Reconnect Agent 1 with fresh client -> automatically loads only Agent 1's 48h history
            CountDownLatch reconnected = new CountDownLatch(1);
            agent1Reconnect = new AgentTcpClient(
                    "chat-agent-1",
                    new AgentNetworkListener() {
                        @Override
                        public void onStatusChanged(AgentConnectionStatus status, String detail) {
                            if (status == AgentConnectionStatus.CONNECTED) {
                                reconnected.countDown();
                            }
                        }

                        @Override
                        public void onChatHistoryReceived(List<ChatMessage> messages, boolean reset) {
                            if (reset) {
                                agent1ReconnectedHistory.clear();
                            }
                            agent1ReconnectedHistory.addAll(messages);
                            agent1HistoryReloaded.countDown();
                        }
                    },
                    new ReconnectBackoffPolicy(Duration.ofMillis(100)),
                    () -> new MetricsSnapshot(Instant.now(), 20.0, 2_000_000_000L, 8_000_000_000L, 25.0),
                    () -> "192.168.61.101"
            );
            agent1Reconnect.connect("127.0.0.1", port, Duration.ofSeconds(2));
            assertTrue(reconnected.await(5, TimeUnit.SECONDS));
            assertTrue(agent1HistoryReloaded.await(5, TimeUnit.SECONDS));

            assertEquals(4, agent1ReconnectedHistory.size());
            assertTrue(agent1ReconnectedHistory.stream().allMatch(m -> "chat-agent-1".equals(m.agentId())));
            assertTrue(agent1ReconnectedHistory.stream()
                    .noneMatch(m -> m.content().contains("PC-02")));
            assertTrue(agent1ReconnectedHistory.stream()
                    .anyMatch(m -> m.messageId().equals(fromServerToA1.messageId())
                            && m.deliveryStatus() == ChatDeliveryStatus.DELIVERED));

            // 6. Server restart still preserves SQLite chat history for both Agents
            server.stop();
            monitorService.stopTimeoutMonitor();
            chatService.shutdown();
            persistence.flushAndShutdown();

            MonitorPersistenceService restartedPersistence = new MonitorPersistenceService(factory, msg -> { });
            restartedPersistence.initializeAndRestore(Instant.now(), 100);
            try {
                ChatService restartedChat = new ChatService(restartedPersistence);
                assertEquals(4, restartedChat.getHistoryLast48Hours("chat-agent-1").size());
                assertEquals(1, restartedChat.getHistoryLast48Hours("chat-agent-2").size());
            } finally {
                restartedPersistence.flushAndShutdown();
            }
        } finally {
            agent1.shutdown();
            agent2.shutdown();
            if (agent1Reconnect != null) {
                agent1Reconnect.shutdown();
            }
            server.stop();
            monitorService.stopTimeoutMonitor();
            chatService.shutdown();
            persistence.flushAndShutdown();
        }
    }

    @Test
    void deliversPerAgentCpuAndRamAlertsToServerAndSupportsOfflineLocalAlerts() throws Exception {
        Path dbPath = tempDir.resolve("alerts_e2e.db");
        SqliteConnectionFactory factory = new SqliteConnectionFactory(dbPath);
        MonitorPersistenceService persistence = new MonitorPersistenceService(factory, msg -> { });
        List<MonitorEvent> recordedAlerts = new CopyOnWriteArrayList<>();
        CountDownLatch twoAlertsOnServer = new CountDownLatch(2);

        DeviceMonitorService monitorService = new DeviceMonitorService(
                new MonitorEventListener() {
                    @Override
                    public void onEventRecorded(MonitorEvent event) {
                        if (event.eventType() == EventType.RESOURCE_ALERT) {
                            recordedAlerts.add(event);
                            twoAlertsOnServer.countDown();
                        }
                    }
                },
                Clock.systemUTC(),
                Duration.ofSeconds(15),
                Duration.ofMillis(100),
                persistence
        );
        monitorService.initializeFromStorage();
        monitorService.startTimeoutMonitor();

        TcpServer server = new TcpServer(monitorService);
        server.start("127.0.0.1", 0);
        int port = server.getBoundPort();

        // Agent 1 hits CPU >= 40% across 3 heartbeats
        AtomicReference<Double> a1Cpu = new AtomicReference<>(48.0);
        CountDownLatch a1Connected = new CountDownLatch(1);
        CountDownLatch a1LocalAlert = new CountDownLatch(1);
        AgentTcpClient agent1 = new AgentTcpClient(
                "alert-agent-1",
                new AgentNetworkListener() {
                    @Override
                    public void onStatusChanged(AgentConnectionStatus status, String detail) {
                        if (status == AgentConnectionStatus.CONNECTED) {
                            a1Connected.countDown();
                        }
                    }

                    @Override
                    public void onResourceAlertEvaluated(ResourceAlertTracker.EvaluationOutcome outcome) {
                        if (outcome.activeCpuAlert() != null) {
                            a1LocalAlert.countDown();
                        }
                    }
                },
                new ReconnectBackoffPolicy(Duration.ofMillis(100)),
                () -> new MetricsSnapshot(Instant.now(), a1Cpu.get(), 4_000_000_000L, 16_000_000_000L, 25.0),
                () -> "192.168.61.201"
        );

        // Agent 2 hits RAM >= 80% across 3 heartbeats
        CountDownLatch a2Connected = new CountDownLatch(1);
        CountDownLatch a2LocalAlert = new CountDownLatch(1);
        AgentTcpClient agent2 = new AgentTcpClient(
                "alert-agent-2",
                new AgentNetworkListener() {
                    @Override
                    public void onStatusChanged(AgentConnectionStatus status, String detail) {
                        if (status == AgentConnectionStatus.CONNECTED) {
                            a2Connected.countDown();
                        }
                    }

                    @Override
                    public void onResourceAlertEvaluated(ResourceAlertTracker.EvaluationOutcome outcome) {
                        if (outcome.activeRamAlert() != null) {
                            a2LocalAlert.countDown();
                        }
                    }
                },
                new ReconnectBackoffPolicy(Duration.ofMillis(100)),
                () -> new MetricsSnapshot(Instant.now(), 20.0, 13_400_000_000L, 16_000_000_000L, 83.8),
                () -> "192.168.61.202"
        );

        // Agent 3 is NEVER connected to Server -> local evaluation must still raise local alert cleanly
        List<ResourceAlertTracker.EvaluationOutcome> offlineOutcomes = new CopyOnWriteArrayList<>();
        AgentTcpClient offlineAgent = new AgentTcpClient(
                "offline-alert-agent",
                new AgentNetworkListener() {
                    @Override
                    public void onResourceAlertEvaluated(ResourceAlertTracker.EvaluationOutcome outcome) {
                        offlineOutcomes.add(outcome);
                    }
                }
        );

        try {
            assertFalse(offlineOutcomes.stream().anyMatch(o -> o.activeCpuAlert() != null));
            for (int i = 0; i < 3; i++) {
                offlineAgent.evaluateMetricsForAlerts(
                        new MetricsSnapshot(Instant.now(), 52.0, 1_000L, 10_000L, 10.0));
            }
            assertTrue(offlineOutcomes.get(offlineOutcomes.size() - 1).activeCpuAlert() != null);

            agent1.connect("127.0.0.1", port, Duration.ofMillis(90));
            agent2.connect("127.0.0.1", port, Duration.ofMillis(90));
            assertTrue(a1Connected.await(5, TimeUnit.SECONDS));
            assertTrue(a2Connected.await(5, TimeUnit.SECONDS));

            assertTrue(a1LocalAlert.await(5, TimeUnit.SECONDS));
            assertTrue(a2LocalAlert.await(5, TimeUnit.SECONDS));
            assertTrue(twoAlertsOnServer.await(5, TimeUnit.SECONDS));

            // Allow extra heartbeats while still high -> no duplicate RESOURCE_ALERT spam
            Thread.sleep(350);
            assertEquals(1, recordedAlerts.stream().filter(e -> "alert-agent-1".equals(e.agentId())).count());
            assertEquals(1, recordedAlerts.stream().filter(e -> "alert-agent-2".equals(e.agentId())).count());

            MonitorEvent a1Event = recordedAlerts.stream()
                    .filter(e -> "alert-agent-1".equals(e.agentId())).findFirst().orElseThrow();
            MonitorEvent a2Event = recordedAlerts.stream()
                    .filter(e -> "alert-agent-2".equals(e.agentId())).findFirst().orElseThrow();
            assertTrue(a1Event.message().contains(ResourceType.CPU.getDisplayName()));
            assertTrue(a2Event.message().contains(ResourceType.RAM.getDisplayName()));

            // Verify persisted in SQLite events table
            List<MonitorEvent> persistedEvents = monitorService.queryEvents(
                    null, EventType.RESOURCE_ALERT, null, null, null, 20);
            assertEquals(2, persistedEvents.size());
        } finally {
            offlineAgent.shutdown();
            agent1.shutdown();
            agent2.shutdown();
            server.stop();
            monitorService.stopTimeoutMonitor();
            persistence.flushAndShutdown();
        }
    }
}
