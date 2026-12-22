package com.landevicemonitor.agent.network;

import com.landevicemonitor.agent.service.MetricsSnapshot;
import com.landevicemonitor.agent.service.ResourceAlertTracker;
import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.common.model.ResourceAlert;
import com.landevicemonitor.common.protocol.ChatHistoryMessage;
import com.landevicemonitor.common.protocol.ChatHistoryRequestMessage;
import com.landevicemonitor.common.protocol.ChatMessageAckMessage;
import com.landevicemonitor.common.protocol.ChatMessagePacket;
import com.landevicemonitor.common.protocol.ErrorMessage;
import com.landevicemonitor.common.protocol.HeartbeatMessage;
import com.landevicemonitor.common.protocol.ProtocolException;
import com.landevicemonitor.common.protocol.ProtocolMessage;
import com.landevicemonitor.common.protocol.RegisterAckMessage;
import com.landevicemonitor.common.protocol.RegisterMessage;
import com.landevicemonitor.common.protocol.ResourceAlertMessage;
import com.landevicemonitor.common.protocol.ServerPingMessage;
import com.landevicemonitor.common.protocol.TcpFrameReader;
import com.landevicemonitor.common.protocol.TcpFrameWriter;
import com.landevicemonitor.common.util.AppConstants;
import com.landevicemonitor.common.util.NetworkUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Manages the Agent's TCP connection, registration handshake, periodic heartbeat sending,
 * and automatic backoff reconnection off the JavaFX Application Thread.
 */
public final class AgentTcpClient {

    private static final Logger log = LoggerFactory.getLogger(AgentTcpClient.class);
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int TEST_CONNECTION_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;

    /**
     * Result of a short-lived TCP reachability test from Agent Settings.
     */
    public record ConnectionTestResult(boolean reachable, long latencyMs, String message) {
    }

    private final String agentId;
    private final AgentNetworkListener listener;
    private final ReconnectBackoffPolicy backoffPolicy;
    private final Supplier<MetricsSnapshot> metricsSupplier;
    private final Supplier<String> localIpSupplier;
    private final ResourceAlertTracker resourceAlertTracker;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "agent-tcp-worker");
        t.setDaemon(true);
        return t;
    });

    private final AtomicBoolean manualDisconnect = new AtomicBoolean(false);
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);
    private final AtomicLong connectionGeneration = new AtomicLong(0);

    private volatile AgentConnectionStatus status = AgentConnectionStatus.DISCONNECTED;
    private volatile Socket activeSocket;
    private volatile TcpFrameWriter activeWriter;
    private volatile ScheduledFuture<?> heartbeatFuture;
    private volatile ScheduledFuture<?> reconnectFuture;

    public AgentTcpClient(String agentId, AgentNetworkListener listener) {
        this(agentId, listener, new ReconnectBackoffPolicy(), () -> MetricsSnapshot.empty(Instant.now()));
    }

    public AgentTcpClient(String agentId, AgentNetworkListener listener, ReconnectBackoffPolicy backoffPolicy) {
        this(agentId, listener, backoffPolicy, () -> MetricsSnapshot.empty(Instant.now()));
    }

    public AgentTcpClient(
            String agentId,
            AgentNetworkListener listener,
            ReconnectBackoffPolicy backoffPolicy,
            Supplier<MetricsSnapshot> metricsSupplier
    ) {
        this(agentId, listener, backoffPolicy, metricsSupplier, () -> null);
    }

    public AgentTcpClient(
            String agentId,
            AgentNetworkListener listener,
            ReconnectBackoffPolicy backoffPolicy,
            Supplier<MetricsSnapshot> metricsSupplier,
            Supplier<String> localIpSupplier
    ) {
        this(agentId, listener, backoffPolicy, metricsSupplier, localIpSupplier, new ResourceAlertTracker());
    }

    public AgentTcpClient(
            String agentId,
            AgentNetworkListener listener,
            ReconnectBackoffPolicy backoffPolicy,
            Supplier<MetricsSnapshot> metricsSupplier,
            Supplier<String> localIpSupplier,
            ResourceAlertTracker resourceAlertTracker
    ) {
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("agentId must not be blank");
        }
        this.agentId = agentId;
        this.listener = Objects.requireNonNull(listener, "listener must not be null");
        this.backoffPolicy = Objects.requireNonNull(backoffPolicy, "backoffPolicy must not be null");
        this.metricsSupplier = Objects.requireNonNull(metricsSupplier, "metricsSupplier must not be null");
        this.localIpSupplier = Objects.requireNonNull(localIpSupplier, "localIpSupplier must not be null");
        this.resourceAlertTracker = Objects.requireNonNull(resourceAlertTracker, "resourceAlertTracker must not be null");
    }

    /**
     * Connects using the default heartbeat interval (5 seconds).
     */
    public void connect(String serverHost, int serverPort) {
        connect(serverHost, serverPort, Duration.ofSeconds(AppConstants.DEFAULT_HEARTBEAT_INTERVAL_SECONDS));
    }

    /**
     * Initiates a TCP connection, registration handshake, periodic heartbeat, and auto-reconnect on drop.
     */
    public synchronized void connect(String serverHost, int serverPort, Duration heartbeatInterval) {
        if (shuttingDown.get()) {
            return;
        }
        if (serverHost == null || serverHost.isBlank()) {
            updateStatus(AgentConnectionStatus.ERROR, "Địa chỉ Server không được để trống");
            return;
        }
        if (serverPort < 1 || serverPort > 65535) {
            updateStatus(AgentConnectionStatus.ERROR, "Cổng Server phải nằm trong khoảng 1–65535");
            return;
        }
        if (heartbeatInterval == null || heartbeatInterval.isZero() || heartbeatInterval.isNegative()) {
            updateStatus(AgentConnectionStatus.ERROR, "Chu kỳ heartbeat phải lớn hơn 0");
            return;
        }

        cancelScheduledTasks();
        closeSocketQuietly(this.activeSocket);

        manualDisconnect.set(false);
        long gen = connectionGeneration.incrementAndGet();
        String targetHost = serverHost.trim();

        scheduler.submit(() -> runConnectionAttempt(gen, targetHost, serverPort, heartbeatInterval, 0));
    }

    private void runConnectionAttempt(
            long gen,
            String host,
            int port,
            Duration heartbeatInterval,
            int attemptCount
    ) {
        if (!isCurrentGeneration(gen)) {
            return;
        }

        updateStatus(AgentConnectionStatus.CONNECTING,
                "Đang kết nối tới " + host + ":" + port
                        + (attemptCount > 0 ? " (lần thử lại " + attemptCount + ")..." : "..."));

        Socket clientSocket = new Socket();
        this.activeSocket = clientSocket;
        boolean shouldReconnect = false;
        String failureReason = null;

        try {
            clientSocket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            if (!isCurrentGeneration(gen)) {
                closeSocketQuietly(clientSocket);
                return;
            }
            clientSocket.setSoTimeout(READ_TIMEOUT_MS);

            this.activeWriter = new TcpFrameWriter(clientSocket.getOutputStream());
            TcpFrameReader reader = new TcpFrameReader(clientSocket.getInputStream());

            String reportedIp = resolveReportedIpSafely();
            RegisterMessage register = new RegisterMessage(
                    agentId,
                    NetworkUtils.resolveLocalHostname(),
                    System.getProperty("os.name", "Unknown OS"),
                    AppConstants.APP_VERSION,
                    Instant.now(),
                    reportedIp
            );
            activeWriter.writeMessage(register);
            log.info("Sent REGISTER to {}:{} (agentId={}, localIp={})", host, port, agentId, reportedIp);

            ProtocolMessage initialResponse = reader.readRequiredMessage();
            if (initialResponse instanceof RegisterAckMessage ack) {
                if (!ack.accepted()) {
                    String reason = ack.message() != null ? ack.message() : "Server rejected registration";
                    log.warn("Registration rejected by {}:{}: {}", host, port, reason);
                    updateStatus(AgentConnectionStatus.ERROR, "Server từ chối đăng ký: " + reason);
                    return;
                }
                if (!isCurrentGeneration(gen)) {
                    return;
                }
                attemptCount = 0;
                updateStatus(AgentConnectionStatus.CONNECTED,
                        "Đã kết nối & đang gửi heartbeat tới " + host + ":" + port);
                listener.onRegistered(ack);
                startHeartbeatLoop(gen, clientSocket, heartbeatInterval);
                requestChatHistoryQuietly();
            } else if (initialResponse instanceof ErrorMessage err) {
                log.warn("Server returned ERROR during registration: [{}] {}", err.code(), err.message());
                listener.onServerError(err);
                updateStatus(AgentConnectionStatus.ERROR, "Lỗi đăng ký: " + err.message());
                return;
            } else {
                updateStatus(AgentConnectionStatus.ERROR,
                        "Phản hồi không hợp lệ từ Server: " + initialResponse.type());
                return;
            }

            readLoop(gen, reader);
            if (isCurrentGeneration(gen)) {
                shouldReconnect = true;
                failureReason = "Server đã đóng kết nối";
            }
        } catch (ProtocolException pEx) {
            log.warn("Protocol error from Server {}:{}: [{}] {}", host, port, pEx.getCode(), pEx.getMessage());
            if (isCurrentGeneration(gen)) {
                shouldReconnect = true;
                failureReason = "Lỗi giao thức: " + pEx.getMessage();
            }
        } catch (IOException ioEx) {
            if (isCurrentGeneration(gen)) {
                shouldReconnect = true;
                failureReason = formatFriendlyIoError(host, port, ioEx);
                log.warn("Connection failure to {}:{}: {}", host, port, failureReason);
            }
        } finally {
            stopHeartbeatLoop();
            closeSocketQuietly(clientSocket);
            if (this.activeSocket == clientSocket) {
                this.activeSocket = null;
                this.activeWriter = null;
            }
        }

        if (shouldReconnect && isCurrentGeneration(gen)) {
            int nextAttempt = attemptCount + 1;
            Duration delay = backoffPolicy.delayForAttempt(nextAttempt);
            updateStatus(AgentConnectionStatus.RECONNECTING,
                    "Mất kết nối (" + failureReason + "). Thử kết nối lại sau "
                            + formatDelay(delay) + " (lần " + nextAttempt + ")...");
            log.warn("Scheduling reconnect attempt #{} in {} ms for {}:{}",
                    nextAttempt, delay.toMillis(), host, port);

            reconnectFuture = scheduler.schedule(
                    () -> runConnectionAttempt(gen, host, port, heartbeatInterval, nextAttempt),
                    delay.toMillis(),
                    TimeUnit.MILLISECONDS
            );
        }
    }

    private void startHeartbeatLoop(long gen, Socket boundSocket, Duration interval) {
        stopHeartbeatLoop();
        long periodMs = Math.max(50L, interval.toMillis());
        heartbeatFuture = scheduler.scheduleAtFixedRate(() -> {
            if (!isCurrentGeneration(gen) || boundSocket.isClosed()) {
                return;
            }
            try {
                Instant now = Instant.now();
                MetricsSnapshot metrics = sampleMetricsSafely(now);
                String reportedIp = resolveReportedIpSafely();
                HeartbeatMessage hb = new HeartbeatMessage(
                        agentId,
                        now,
                        metrics.cpuPercent(),
                        metrics.ramUsedBytes(),
                        metrics.ramTotalBytes(),
                        metrics.ramPercent(),
                        reportedIp
                );
                sendMessage(hb);
                listener.onHeartbeatSent(now);
                listener.onMetricsSampled(metrics);
                evaluateMetricsForAlerts(metrics);
                log.debug("Sent HEARTBEAT for agentId={} cpu={} ram={} at {}",
                        agentId, metrics.cpuPercent(), metrics.ramPercent(), now);
            } catch (IOException | ProtocolException ex) {
                log.warn("Failed to send HEARTBEAT: {}", ex.getMessage());
                closeSocketQuietly(boundSocket);
            }
        }, periodMs, periodMs, TimeUnit.MILLISECONDS);
    }

    private void readLoop(long gen, TcpFrameReader reader) throws IOException, ProtocolException {
        while (isCurrentGeneration(gen)) {
            try {
                ProtocolMessage incoming = reader.readMessage();
                if (incoming == null) {
                    break;
                }
                if (incoming instanceof ErrorMessage err) {
                    log.warn("Server sent ERROR: [{}] {}", err.code(), err.message());
                    listener.onServerError(err);
                } else if (incoming instanceof ServerPingMessage ping) {
                    log.debug("Received SERVER_PING at {}", ping.serverTime());
                } else if (incoming instanceof ChatMessagePacket chat) {
                    handleIncomingChatPacket(chat);
                } else if (incoming instanceof ChatHistoryMessage history) {
                    handleIncomingChatHistory(history);
                } else if (incoming instanceof ChatMessageAckMessage ack) {
                    if (agentId.equals(ack.agentId())) {
                        listener.onChatDeliveryUpdated(ack.messageId(), ack.deliveryStatus());
                    }
                } else {
                    log.debug("Received {} from Server", incoming.type());
                }
            } catch (SocketTimeoutException timeoutEx) {
                // Periodic wakeup to inspect cancellation/generation state
            }
        }
    }

    /**
     * Sends a protocol message over the active session.
     */
    public void sendMessage(ProtocolMessage message) throws IOException, ProtocolException {
        TcpFrameWriter writer = this.activeWriter;
        if (writer == null || status != AgentConnectionStatus.CONNECTED) {
            throw new IOException("Agent is not connected");
        }
        writer.writeMessage(message);
    }

    /**
     * Disconnects cleanly and cancels any scheduled heartbeat or reconnect attempts.
     */
    public synchronized void disconnect() {
        manualDisconnect.set(true);
        connectionGeneration.incrementAndGet();
        cancelScheduledTasks();
        closeSocketQuietly(this.activeSocket);
        this.activeSocket = null;
        this.activeWriter = null;
        updateStatus(AgentConnectionStatus.DISCONNECTED, "Đã ngắt kết nối");
    }

    /**
     * Permanently shuts down the client and all background schedulers.
     */
    public synchronized void shutdown() {
        shuttingDown.set(true);
        disconnect();
        scheduler.shutdownNow();
        try {
            scheduler.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    public AgentConnectionStatus getStatus() {
        return status;
    }

    /**
     * Sends a free-text chat message over the existing TCP connection.
     */
    public void sendChatMessage(ChatMessage chatMessage) throws IOException, ProtocolException {
        Objects.requireNonNull(chatMessage, "chatMessage must not be null");
        if (!agentId.equals(chatMessage.agentId())) {
            throw new IllegalArgumentException("chatMessage.agentId must match this Agent");
        }
        sendMessage(new ChatMessagePacket(
                chatMessage.messageId(),
                chatMessage.agentId(),
                chatMessage.sender(),
                chatMessage.content(),
                chatMessage.timestamp()
        ));
    }

    /**
     * Requests the last 48 hours of chat history from the Server.
     */
    public boolean requestChatHistory() {
        return requestChatHistoryQuietly();
    }

    /**
     * Evaluates CPU/RAM thresholds (3 consecutive samples), notifies local UI listeners even if offline,
     * and forwards newly triggered alerts to the Server when connected.
     */
    public ResourceAlertTracker.EvaluationOutcome evaluateMetricsForAlerts(MetricsSnapshot metrics) {
        ResourceAlertTracker.EvaluationOutcome outcome = resourceAlertTracker.evaluate(agentId, metrics);
        listener.onResourceAlertEvaluated(outcome);
        if (!outcome.newlyTriggered().isEmpty() && status == AgentConnectionStatus.CONNECTED) {
            for (ResourceAlert alert : outcome.newlyTriggered()) {
                try {
                    sendMessage(new ResourceAlertMessage(alert));
                    log.warn("Sent RESOURCE_ALERT to Server: {} ({})",
                            alert.resourceType(), alert.message());
                } catch (IOException | ProtocolException ex) {
                    log.warn("Failed to send RESOURCE_ALERT to Server (local alert kept): {}", ex.getMessage());
                }
            }
        }
        return outcome;
    }

    private boolean requestChatHistoryQuietly() {
        try {
            if (status == AgentConnectionStatus.CONNECTED) {
                sendMessage(new ChatHistoryRequestMessage(agentId, Instant.now()));
                return true;
            }
        } catch (IOException | ProtocolException ex) {
            log.debug("Could not send CHAT_HISTORY_REQUEST: {}", ex.getMessage());
        }
        return false;
    }

    private void handleIncomingChatPacket(ChatMessagePacket chat) {
        if (!agentId.equals(chat.agentId())) {
            log.warn("Ignoring CHAT_MESSAGE meant for another agentId={}", chat.agentId());
            return;
        }
        ChatMessage model = new ChatMessage(
                chat.messageId(),
                chat.agentId(),
                chat.sender(),
                chat.content(),
                chat.timestamp(),
                ChatDeliveryStatus.DELIVERED
        );
        listener.onChatMessageReceived(model);
        if (chat.sender() == ChatSender.SERVER) {
            try {
                sendMessage(new ChatMessageAckMessage(
                        chat.messageId(),
                        agentId,
                        ChatDeliveryStatus.DELIVERED,
                        Instant.now(),
                        "Delivered to Agent"
                ));
            } catch (IOException | ProtocolException ex) {
                log.debug("Failed to send CHAT_MESSAGE_ACK to Server: {}", ex.getMessage());
            }
        }
    }

    private void handleIncomingChatHistory(ChatHistoryMessage history) {
        if (!agentId.equals(history.agentId())) {
            log.warn("Ignoring CHAT_HISTORY meant for another agentId={}", history.agentId());
            return;
        }
        List<ChatMessage> filtered = history.messages().stream()
                .filter(m -> agentId.equals(m.agentId()))
                .toList();
        listener.onChatHistoryReceived(filtered, history.reset());
    }

    /**
     * Performs a short-lived TCP connect/close probe without registering a long-lived session on the Server.
     */
    public static ConnectionTestResult testConnection(String host, int port) {
        if (host == null || host.isBlank()) {
            return new ConnectionTestResult(false, 0L, "Địa chỉ Server không được để trống.");
        }
        if (port < 1 || port > 65535) {
            return new ConnectionTestResult(false, 0L, "Cổng TCP phải nằm trong khoảng 1–65535.");
        }
        String trimmedHost = host.trim();
        long startNanos = System.nanoTime();
        try (Socket probe = new Socket()) {
            probe.connect(new InetSocketAddress(trimmedHost, port), TEST_CONNECTION_TIMEOUT_MS);
            long latencyMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
            return new ConnectionTestResult(
                    true,
                    latencyMs,
                    "Kết nối TCP thành công tới " + trimmedHost + ":" + port + " (" + latencyMs + " ms)."
            );
        } catch (IOException ex) {
            long latencyMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
            return new ConnectionTestResult(false, latencyMs, formatFriendlyIoError(trimmedHost, port, ex));
        }
    }

    private static String formatFriendlyIoError(String host, int port, IOException ex) {
        if (ex instanceof UnknownHostException) {
            return "Không phân giải được địa chỉ Server: " + host;
        }
        if (ex instanceof ConnectException) {
            return "Server tại " + host + ":" + port + " chưa mở cổng hoặc bị Firewall chặn.";
        }
        if (ex instanceof SocketTimeoutException) {
            return "Hết thời gian chờ kết nối tới " + host + ":" + port + ".";
        }
        return ex.getMessage() != null ? ex.getMessage() : "Lỗi kết nối mạng";
    }

    private boolean isCurrentGeneration(long gen) {
        return gen == connectionGeneration.get() && !manualDisconnect.get() && !shuttingDown.get();
    }

    private void stopHeartbeatLoop() {
        ScheduledFuture<?> future = this.heartbeatFuture;
        this.heartbeatFuture = null;
        if (future != null) {
            future.cancel(false);
        }
    }

    private void cancelScheduledTasks() {
        stopHeartbeatLoop();
        ScheduledFuture<?> rFuture = this.reconnectFuture;
        this.reconnectFuture = null;
        if (rFuture != null) {
            rFuture.cancel(false);
        }
    }

    private void updateStatus(AgentConnectionStatus newStatus, String detail) {
        this.status = newStatus;
        listener.onStatusChanged(newStatus, detail);
    }

    private MetricsSnapshot sampleMetricsSafely(Instant fallbackTime) {
        try {
            MetricsSnapshot snapshot = metricsSupplier.get();
            return snapshot != null ? snapshot : MetricsSnapshot.empty(fallbackTime);
        } catch (Throwable ex) {
            log.warn("Metrics supplier failed; sending null metrics in heartbeat: {}", ex.getMessage());
            return MetricsSnapshot.empty(fallbackTime);
        }
    }

    private String resolveReportedIpSafely() {
        try {
            String candidate = localIpSupplier.get();
            if (NetworkUtils.isValidSelectableIpv4(candidate)) {
                return candidate.trim();
            }
        } catch (Throwable ex) {
            log.debug("Local IP supplier failed: {}", ex.getMessage());
        }
        return null;
    }

    private static String formatDelay(Duration delay) {
        long ms = delay.toMillis();
        if (ms >= 1000 && ms % 1000 == 0) {
            return (ms / 1000) + "s";
        }
        return ms + "ms";
    }

    private static void closeSocketQuietly(Socket s) {
        if (s != null && !s.isClosed()) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }
}
