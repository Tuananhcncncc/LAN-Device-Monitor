package com.landevicemonitor.server.service;

import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.common.protocol.ChatHistoryMessage;
import com.landevicemonitor.common.protocol.ChatMessageAckMessage;
import com.landevicemonitor.common.protocol.ChatMessagePacket;
import com.landevicemonitor.common.protocol.ProtocolCodec;
import com.landevicemonitor.common.protocol.ProtocolException;
import com.landevicemonitor.common.util.AppConstants;
import com.landevicemonitor.server.network.TcpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Coordinates per-Agent two-way chat, SQLite 48-hour retention, delivery acknowledgements,
 * and periodic cleanup on the Monitoring Server.
 */
public final class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final Duration RETENTION_WINDOW = Duration.ofHours(AppConstants.CHAT_RETENTION_HOURS);
    private static final Duration CLEANUP_INTERVAL = Duration.ofHours(1);
    private static final int SAFE_HISTORY_BATCH_BYTES = 12 * 1024;

    private final MonitorPersistenceService persistenceService;
    private final Clock clock;
    private final List<ChatEventListener> listeners = new CopyOnWriteArrayList<>();

    private final ExecutorService chatWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "server-chat-worker");
        t.setDaemon(true);
        return t;
    });

    private volatile TcpServer tcpServer;
    private ScheduledExecutorService cleanupScheduler;
    private ScheduledFuture<?> cleanupFuture;

    public ChatService(MonitorPersistenceService persistenceService) {
        this(persistenceService, Clock.systemUTC());
    }

    public ChatService(MonitorPersistenceService persistenceService, Clock clock) {
        this.persistenceService = Objects.requireNonNull(persistenceService, "persistenceService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public void setTcpServer(TcpServer tcpServer) {
        this.tcpServer = tcpServer;
    }

    public void addListener(ChatEventListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeListener(ChatEventListener listener) {
        listeners.remove(listener);
    }

    public synchronized void startCleanupScheduler() {
        if (cleanupScheduler != null && !cleanupScheduler.isShutdown()) {
            return;
        }
        cleanupScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "server-chat-cleanup");
            t.setDaemon(true);
            return t;
        });
        cleanupFuture = cleanupScheduler.scheduleWithFixedDelay(
                this::safePurgeExpired,
                CLEANUP_INTERVAL.toMinutes(),
                CLEANUP_INTERVAL.toMinutes(),
                TimeUnit.MINUTES
        );
        log.info("Chat 48-hour retention cleanup scheduler started (interval={}m)", CLEANUP_INTERVAL.toMinutes());
    }

    public synchronized void shutdown() {
        if (cleanupFuture != null) {
            cleanupFuture.cancel(false);
            cleanupFuture = null;
        }
        if (cleanupScheduler != null) {
            cleanupScheduler.shutdownNow();
            cleanupScheduler = null;
        }
        chatWorker.shutdownNow();
    }

    private void safePurgeExpired() {
        try {
            int deleted = purgeExpiredMessages();
            if (deleted > 0) {
                log.info("Purged {} expired chat message(s) older than {} hours",
                        deleted, AppConstants.CHAT_RETENTION_HOURS);
            }
        } catch (Exception ex) {
            log.warn("Failed periodic chat retention purge: {}", ex.getMessage());
        }
    }

    /**
     * Deletes chat messages older than 48 hours from SQLite.
     */
    public int purgeExpiredMessages() {
        Instant cutoff = clock.instant().minus(RETENTION_WINDOW);
        return persistenceService.purgeExpiredChatMessagesSync(cutoff);
    }

    /**
     * Returns chat history from the last 48 hours strictly scoped to {@code agentId}, ordered ascending.
     */
    public List<ChatMessage> getHistoryLast48Hours(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return List.of();
        }
        Instant cutoff = clock.instant().minus(RETENTION_WINDOW);
        return persistenceService.getChatRepository().findByAgentSince(agentId, cutoff);
    }

    /**
     * Sends a Server chat message to a specific connected Agent, distinguishing Server SQLite save from Agent delivery.
     */
    public ChatMessage sendServerMessage(String agentId, String rawContent) {
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("Chưa chọn Agent để gửi tin nhắn.");
        }
        String content = validateAndTrimContent(rawContent);

        TcpServer server = this.tcpServer;
        if (server == null || !server.isRunning() || !server.isAgentConnected(agentId)) {
            throw new IllegalStateException("Agent đang Offline hoặc mất kết nối TCP — không thể gửi tin nhắn mới.");
        }

        Instant now = clock.instant();
        String messageId = UUID.randomUUID().toString();
        ChatMessage saved = persistenceService.saveChatMessageSync(new ChatMessage(
                messageId,
                agentId,
                ChatSender.SERVER,
                content,
                now,
                ChatDeliveryStatus.SAVED_AT_SERVER
        ));
        notifyMessageRecorded(saved);

        ChatMessagePacket packet = new ChatMessagePacket(
                saved.messageId(),
                saved.agentId(),
                ChatSender.SERVER,
                saved.content(),
                saved.timestamp()
        );
        boolean sent = server.sendToAgent(agentId, packet);
        if (!sent) {
            persistenceService.updateChatDeliveryStatusSync(saved.messageId(), ChatDeliveryStatus.FAILED);
            notifyDeliveryUpdated(agentId, saved.messageId(), ChatDeliveryStatus.FAILED);
            throw new IllegalStateException("Tin nhắn đã được lưu tại Server nhưng gửi tới Agent thất bại (mất kết nối).");
        }
        return saved;
    }

    /**
     * Handles an incoming {@link ChatMessagePacket} sent by an Agent, saves it to SQLite, and returns an ACK.
     */
    public void handleIncomingAgentMessage(String sessionAgentId, ChatMessagePacket packet, Instant serverReceiveTime) {
        if (chatWorker.isShutdown()) {
            return;
        }
        chatWorker.submit(() -> {
            try {
                Instant timestamp = serverReceiveTime != null ? serverReceiveTime : clock.instant();
                ChatMessage toStore = new ChatMessage(
                        packet.messageId(),
                        sessionAgentId,
                        ChatSender.AGENT,
                        packet.content().trim(),
                        timestamp,
                        ChatDeliveryStatus.SAVED_AT_SERVER
                );
                ChatMessage saved = persistenceService.saveChatMessageSync(toStore);
                notifyMessageRecorded(saved);

                TcpServer server = this.tcpServer;
                if (server != null) {
                    server.sendToAgent(sessionAgentId, new ChatMessageAckMessage(
                            saved.messageId(),
                            sessionAgentId,
                            ChatDeliveryStatus.SAVED_AT_SERVER,
                            clock.instant(),
                            "Saved at Server"
                    ));
                }
            } catch (Exception ex) {
                log.error("Failed to process incoming chat message from agentId={}: {}",
                        sessionAgentId, ex.getMessage(), ex);
            }
        });
    }

    /**
     * Handles an Agent's automatic {@code CHAT_HISTORY_REQUEST}, returning only that Agent's last 48h history.
     */
    public void handleHistoryRequest(String sessionAgentId) {
        if (chatWorker.isShutdown()) {
            return;
        }
        chatWorker.submit(() -> {
            try {
                List<ChatMessage> history = getHistoryLast48Hours(sessionAgentId);
                sendChunkedHistory(sessionAgentId, history);
            } catch (Exception ex) {
                log.error("Failed to send chat history to agentId={}: {}",
                        sessionAgentId, ex.getMessage(), ex);
            }
        });
    }

    /**
     * Updates a Server-originated chat message when the Agent confirms receipt via {@code CHAT_MESSAGE_ACK}.
     */
    public void handleAgentAck(String sessionAgentId, ChatMessageAckMessage ack) {
        if (!Objects.equals(sessionAgentId, ack.agentId())) {
            return;
        }
        persistenceService.updateChatDeliveryStatusAsync(ack.messageId(), ack.deliveryStatus());
        notifyDeliveryUpdated(sessionAgentId, ack.messageId(), ack.deliveryStatus());
    }

    private void sendChunkedHistory(String agentId, List<ChatMessage> allMessages) {
        TcpServer server = this.tcpServer;
        if (server == null || !server.isAgentConnected(agentId)) {
            return;
        }
        if (allMessages.isEmpty()) {
            server.sendToAgent(agentId, new ChatHistoryMessage(agentId, List.of(), true));
            return;
        }

        List<ChatMessage> batch = new ArrayList<>();
        boolean isFirstBatch = true;
        for (ChatMessage msg : allMessages) {
            batch.add(msg);
            if (estimateFrameSize(agentId, batch, isFirstBatch) > SAFE_HISTORY_BATCH_BYTES) {
                if (batch.size() == 1) {
                    server.sendToAgent(agentId, new ChatHistoryMessage(agentId, batch, isFirstBatch));
                    batch = new ArrayList<>();
                    isFirstBatch = false;
                } else {
                    ChatMessage overflow = batch.remove(batch.size() - 1);
                    server.sendToAgent(agentId, new ChatHistoryMessage(agentId, batch, isFirstBatch));
                    isFirstBatch = false;
                    batch = new ArrayList<>();
                    batch.add(overflow);
                }
            }
        }
        if (!batch.isEmpty()) {
            server.sendToAgent(agentId, new ChatHistoryMessage(agentId, batch, isFirstBatch));
        }
    }

    private static int estimateFrameSize(String agentId, List<ChatMessage> batch, boolean reset) {
        try {
            return ProtocolCodec.encodeFrame(new ChatHistoryMessage(agentId, batch, reset)).length;
        } catch (ProtocolException ex) {
            return AppConstants.MAX_FRAME_BYTES + 1;
        }
    }

    private static String validateAndTrimContent(String rawContent) {
        if (rawContent == null || rawContent.isBlank()) {
            throw new IllegalArgumentException("Nội dung tin nhắn không được để trống.");
        }
        String trimmed = rawContent.trim();
        if (trimmed.length() > AppConstants.MAX_CHAT_CONTENT_LENGTH) {
            throw new IllegalArgumentException("Tin nhắn vượt quá giới hạn "
                    + AppConstants.MAX_CHAT_CONTENT_LENGTH + " ký tự.");
        }
        return trimmed;
    }

    private void notifyMessageRecorded(ChatMessage message) {
        for (ChatEventListener listener : listeners) {
            listener.onChatMessageRecorded(message);
        }
    }

    private void notifyDeliveryUpdated(String agentId, String messageId, ChatDeliveryStatus status) {
        for (ChatEventListener listener : listeners) {
            listener.onChatDeliveryUpdated(agentId, messageId, status);
        }
    }
}
