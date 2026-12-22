package com.landevicemonitor.server.network;

import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.common.model.DeviceStatus;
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
import com.landevicemonitor.common.protocol.TcpFrameReader;
import com.landevicemonitor.common.protocol.TcpFrameWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Handles a single Agent TCP connection on the Server side.
 */
public final class AgentSession implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(AgentSession.class);
    private static final int SOCKET_READ_TIMEOUT_MS = 5000;
    private static final int MAX_CONSECUTIVE_PROTOCOL_ERRORS = 5;

    private final Socket socket;
    private final String observedIp;
    private final TcpServer server;
    private final ServerNetworkListener listener;
    private final TcpFrameWriter frameWriter;
    private final AtomicBoolean active = new AtomicBoolean(true);

    private volatile String agentId;
    private volatile String hostname;
    private volatile String osName;
    private volatile String agentVersion;
    private volatile String reportedIp;
    private volatile Instant connectedAt;
    private volatile Instant lastSeenAt;

    public AgentSession(Socket socket, TcpServer server, ServerNetworkListener listener) throws IOException {
        this.socket = socket;
        this.server = server;
        this.listener = listener;
        this.observedIp = extractPeerIp(socket.getRemoteSocketAddress());
        this.socket.setSoTimeout(SOCKET_READ_TIMEOUT_MS);
        this.frameWriter = new TcpFrameWriter(socket.getOutputStream());
    }

    @Override
    public void run() {
        String disconnectReason = "Connection closed";
        int consecutiveErrors = 0;

        try {
            TcpFrameReader reader = new TcpFrameReader(socket.getInputStream());
            while (active.get() && server.isRunning() && !socket.isClosed()) {
                try {
                    ProtocolMessage message = reader.readMessage();
                    if (message == null) {
                        disconnectReason = "EOF received";
                        break;
                    }
                    consecutiveErrors = 0;
                    handleMessage(message);
                } catch (SocketTimeoutException timeoutEx) {
                    // Periodic wake-up so shutdown state is checked promptly without busy waiting.
                } catch (ProtocolException pEx) {
                    consecutiveErrors++;
                    log.warn("Protocol error from {} (agentId={}): [{}] {}",
                            observedIp, agentId, pEx.getCode(), pEx.getMessage());
                    listener.onConnectionError(observedIp, pEx.getCode(), pEx.getMessage());

                    boolean fatal = "FRAME_TOO_LARGE".equals(pEx.getCode())
                            || "TRUNCATED_FRAME".equals(pEx.getCode())
                            || agentId == null
                            || consecutiveErrors >= MAX_CONSECUTIVE_PROTOCOL_ERRORS;

                    if (!"TRUNCATED_FRAME".equals(pEx.getCode())) {
                        sendErrorQuietly(pEx.getCode(), pEx.getMessage());
                    }
                    if (fatal) {
                        disconnectReason = "Protocol error: " + pEx.getCode();
                        break;
                    }
                }
            }
        } catch (IOException ioEx) {
            if (active.get() && server.isRunning()) {
                log.info("Socket closed/error for {} (agentId={}): {}", observedIp, agentId, ioEx.getMessage());
                disconnectReason = ioEx.getMessage() != null ? ioEx.getMessage() : "I/O error";
            }
        } finally {
            closeSession(disconnectReason);
        }
    }

    private void handleMessage(ProtocolMessage message) throws IOException, ProtocolException {
        Instant serverNow = Instant.now();

        if (message instanceof RegisterMessage reg) {
            handleRegister(reg, serverNow);
            return;
        }

        if (agentId == null) {
            log.warn("Rejected {} before REGISTER from {}", message.type(), observedIp);
            sendErrorQuietly("SESSION_NOT_REGISTERED", "REGISTER must be sent before " + message.type());
            close();
            return;
        }

        if (message instanceof HeartbeatMessage hb) {
            if (!agentId.equals(hb.agentId())) {
                log.warn("Heartbeat agentId mismatch from {}: expected {}, got {}",
                        observedIp, agentId, hb.agentId());
                sendErrorQuietly("AGENT_ID_MISMATCH", "Heartbeat agentId does not match registered session");
                return;
            }
            if (hb.localIp() != null && !hb.localIp().isBlank()) {
                this.reportedIp = hb.localIp().trim();
            }
            this.lastSeenAt = serverNow;
            listener.onHeartbeatReceived(agentId, hb, serverNow);
        } else if (message instanceof ChatMessagePacket chat) {
            if (!agentId.equals(chat.agentId())) {
                log.warn("Chat agentId mismatch from {}: expected {}, got {}",
                        observedIp, agentId, chat.agentId());
                sendErrorQuietly("AGENT_ID_MISMATCH", "Chat agentId does not match registered session");
                return;
            }
            if (chat.sender() != ChatSender.AGENT) {
                sendErrorQuietly("INVALID_SENDER", "Agent must send CHAT_MESSAGE with sender=AGENT");
                return;
            }
            listener.onChatMessageReceived(agentId, chat, serverNow);
        } else if (message instanceof ChatHistoryRequestMessage req) {
            if (!agentId.equals(req.agentId())) {
                sendErrorQuietly("AGENT_ID_MISMATCH", "Chat history agentId does not match registered session");
                return;
            }
            listener.onChatHistoryRequested(agentId);
        } else if (message instanceof ChatMessageAckMessage ack) {
            if (!agentId.equals(ack.agentId())) {
                sendErrorQuietly("AGENT_ID_MISMATCH", "Chat ACK agentId does not match registered session");
                return;
            }
            listener.onChatAckReceived(agentId, ack);
        } else if (message instanceof ResourceAlertMessage alert) {
            if (!agentId.equals(alert.agentId())) {
                sendErrorQuietly("AGENT_ID_MISMATCH", "Resource alert agentId does not match registered session");
                return;
            }
            listener.onResourceAlertReceived(agentId, alert, serverNow);
        } else if (message instanceof ErrorMessage err) {
            log.warn("Received ERROR from agent {} ({}): [{}] {}",
                    agentId, observedIp, err.code(), err.message());
            listener.onConnectionError(observedIp, err.code(), err.message());
        } else {
            log.warn("Unexpected message type {} from agent {} ({})", message.type(), agentId, observedIp);
            sendErrorQuietly("UNSUPPORTED_MESSAGE", "Unsupported message from Agent: " + message.type());
        }
    }

    private void handleRegister(RegisterMessage reg, Instant serverNow) throws IOException, ProtocolException {
        if (this.agentId != null && !this.agentId.equals(reg.agentId())) {
            log.warn("Agent {} tried to re-register as {} on same socket {}", this.agentId, reg.agentId(), observedIp);
            sendErrorQuietly("AGENT_ID_MISMATCH", "Cannot change agentId within an active session");
            return;
        }

        this.agentId = reg.agentId();
        this.hostname = reg.hostname();
        this.osName = reg.os();
        this.agentVersion = reg.agentVersion();
        this.reportedIp = (reg.localIp() != null && !reg.localIp().isBlank()) ? reg.localIp().trim() : null;
        if (this.connectedAt == null) {
            this.connectedAt = serverNow;
        }
        this.lastSeenAt = serverNow;

        boolean replacedPrevious = server.registerSession(this);
        frameWriter.writeMessage(new RegisterAckMessage(true, serverNow, "Registered"));

        log.info("Registered agentId={} hostname={} ip={} reportedIp={} os={}",
                agentId, hostname, observedIp, reportedIp, osName);
        listener.onAgentRegistered(toSessionInfo(), replacedPrevious);
    }

    public void sendMessage(ProtocolMessage message) throws IOException, ProtocolException {
        if (!active.get() || socket.isClosed()) {
            throw new IOException("Session is closed");
        }
        frameWriter.writeMessage(message);
    }

    private void sendErrorQuietly(String code, String message) {
        try {
            if (!socket.isClosed()) {
                frameWriter.writeMessage(new ErrorMessage(code, message));
            }
        } catch (Exception ex) {
            log.debug("Failed to send ERROR frame to {}: {}", observedIp, ex.getMessage());
        }
    }

    public void close() {
        active.set(false);
        try {
            if (!socket.isClosed()) {
                socket.close();
            }
        } catch (IOException ex) {
            log.debug("Error closing socket for {}: {}", observedIp, ex.getMessage());
        }
    }

    private void closeSession(String reason) {
        boolean firstClose = active.compareAndSet(true, false);
        try {
            if (!socket.isClosed()) {
                socket.close();
            }
        } catch (IOException ex) {
            log.debug("Error closing socket for {}: {}", observedIp, ex.getMessage());
        }
        String registeredId = this.agentId;
        if (registeredId != null) {
            boolean removed = server.unregisterSession(registeredId, this);
            if (removed && firstClose) {
                log.info("Agent disconnected: agentId={} ip={} reason={}", registeredId, observedIp, reason);
                listener.onAgentDisconnected(registeredId, observedIp, reason);
            }
        }
    }

    public AgentSessionInfo toSessionInfo() {
        return new AgentSessionInfo(
                agentId,
                hostname,
                observedIp,
                osName,
                agentVersion,
                DeviceStatus.ONLINE,
                connectedAt,
                lastSeenAt,
                reportedIp
        );
    }

    public String getAgentId() {
        return agentId;
    }

    public String getObservedIp() {
        return observedIp;
    }

    public boolean isActive() {
        return active.get() && !socket.isClosed();
    }

    private static String extractPeerIp(SocketAddress remoteAddress) {
        if (remoteAddress instanceof InetSocketAddress inet && inet.getAddress() != null) {
            return inet.getAddress().getHostAddress();
        }
        return remoteAddress != null ? remoteAddress.toString() : "UNKNOWN";
    }
}
