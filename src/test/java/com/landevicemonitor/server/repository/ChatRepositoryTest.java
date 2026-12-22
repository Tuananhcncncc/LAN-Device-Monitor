package com.landevicemonitor.server.repository;

import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.server.service.ChatService;
import com.landevicemonitor.server.service.MonitorPersistenceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatRepositoryTest {

    @TempDir
    Path tempDir;

    @Test
    void enforces48HourRetentionOnQueryStartupAndExplicitPurgeAndIsolatesAgents() throws Exception {
        Path dbPath = tempDir.resolve("chat_retention.db");
        Instant now = Instant.parse("2026-12-22T12:00:00Z");
        Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);

        SqliteConnectionFactory factory = new SqliteConnectionFactory(dbPath);
        MonitorPersistenceService persistence = new MonitorPersistenceService(factory, msg -> { });
        persistence.initializeAndRestore(now, 50);

        ChatService chatService = new ChatService(persistence, fixedClock);
        try {
            Instant olderThan48h = now.minus(Duration.ofHours(48)).minusSeconds(5);
            Instant within48hA1 = now.minus(Duration.ofHours(2));
            Instant newerA1 = now.minus(Duration.ofMinutes(10));
            Instant within48hA2 = now.minus(Duration.ofMinutes(5));

            persistence.saveChatMessageSync(new ChatMessage(
                    "msg-old", "agent-1", ChatSender.AGENT, "Tin cũ hơn 48 giờ",
                    olderThan48h, ChatDeliveryStatus.SAVED_AT_SERVER));
            persistence.saveChatMessageSync(new ChatMessage(
                    "msg-a1-1", "agent-1", ChatSender.AGENT, "Xin chào từ agent 1",
                    within48hA1, ChatDeliveryStatus.SAVED_AT_SERVER));
            persistence.saveChatMessageSync(new ChatMessage(
                    "msg-a1-2", "agent-1", ChatSender.SERVER, "Server đã nhận được",
                    newerA1, ChatDeliveryStatus.DELIVERED));
            persistence.saveChatMessageSync(new ChatMessage(
                    "msg-a2-1", "agent-2", ChatSender.AGENT, "Tin nhắn riêng của agent 2",
                    within48hA2, ChatDeliveryStatus.SAVED_AT_SERVER));

            // Query enforces 48h window AND strict per-agent isolation even before cleanup runs
            List<ChatMessage> historyA1 = chatService.getHistoryLast48Hours("agent-1");
            assertEquals(2, historyA1.size());
            assertEquals("msg-a1-1", historyA1.get(0).messageId());
            assertEquals("msg-a1-2", historyA1.get(1).messageId());

            List<ChatMessage> historyA2 = chatService.getHistoryLast48Hours("agent-2");
            assertEquals(1, historyA2.size());
            assertEquals("msg-a2-1", historyA2.get(0).messageId());

            // Explicit purge deletes expired rows while keeping valid 48h rows
            int purged = chatService.purgeExpiredMessages();
            assertEquals(1, purged);
            assertEquals(0, chatService.purgeExpiredMessages());

            // All rows within 48h remain after simulated Server restart
            persistence.flushAndShutdown();
            MonitorPersistenceService restarted = new MonitorPersistenceService(factory, msg -> { });
            restarted.initializeAndRestore(now, 50);
            try {
                ChatService restartedChat = new ChatService(restarted, fixedClock);
                List<ChatMessage> restoredA1 = restartedChat.getHistoryLast48Hours("agent-1");
                assertEquals(2, restoredA1.size());
                assertTrue(restoredA1.stream().noneMatch(m -> "msg-old".equals(m.messageId())));
                assertEquals(1, restartedChat.getHistoryLast48Hours("agent-2").size());
            } finally {
                restarted.flushAndShutdown();
            }
        } finally {
            chatService.shutdown();
            persistence.flushAndShutdown();
        }
    }
}
