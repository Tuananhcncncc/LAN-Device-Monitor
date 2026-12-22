package com.landevicemonitor.server.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Multi-client TCP server accepting Monitoring Agent connections and managing active sessions.
 */
public final class TcpServer {

    private static final Logger log = LoggerFactory.getLogger(TcpServer.class);

    private final ServerNetworkListener listener;
    private final ConcurrentHashMap<String, AgentSession> activeSessions = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger threadCounter = new AtomicInteger(1);

    private volatile ServerRunStatus status = ServerRunStatus.STOPPED;
    private volatile ServerSocket serverSocket;
    private volatile ExecutorService sessionExecutor;
    private volatile Thread acceptorThread;

    public TcpServer(ServerNetworkListener listener) {
        this.listener = Objects.requireNonNull(listener, "listener must not be null");
    }

    /**
     * Starts listening on the given host and port. Passing {@code 0} binds an ephemeral port (useful for tests).
     */
    public synchronized void start(String bindHost, int port) {
        if (running.get()) {
            log.warn("TcpServer is already running on port {}", getBoundPort());
            return;
        }
        if (port < 0 || port > 65535) {
            updateStatus(ServerRunStatus.ERROR, "Cổng TCP không hợp lệ: " + port + " (phải trong 1–65535)");
            return;
        }

        updateStatus(ServerRunStatus.STARTING, "Đang khởi động TCP listener trên " + bindHost + ":" + port + "...");
        try {
            InetAddress bindAddress = (bindHost == null || bindHost.isBlank() || "0.0.0.0".equals(bindHost.trim()))
                    ? InetAddress.getByName("0.0.0.0")
                    : InetAddress.getByName(bindHost.trim());

            ServerSocket socket = new ServerSocket(port, 50, bindAddress);
            socket.setReuseAddress(true);

            this.serverSocket = socket;
            this.sessionExecutor = Executors.newCachedThreadPool(runnable -> {
                Thread t = new Thread(runnable, "agent-session-" + threadCounter.getAndIncrement());
                t.setDaemon(true);
                return t;
            });
            this.running.set(true);

            this.acceptorThread = new Thread(this::acceptLoop, "tcp-server-acceptor");
            this.acceptorThread.setDaemon(true);
            this.acceptorThread.start();

            int actualPort = socket.getLocalPort();
            log.info("TcpServer started on {}:{}", bindAddress.getHostAddress(), actualPort);
            updateStatus(ServerRunStatus.RUNNING, "Đang lắng nghe trên " + bindAddress.getHostAddress() + ":" + actualPort);
        } catch (BindException bindEx) {
            log.error("Port {} is already in use or cannot be bound: {}", port, bindEx.getMessage());
            cleanupResources();
            updateStatus(ServerRunStatus.ERROR,
                    "Cổng " + port + " đang được sử dụng hoặc không thể bind. Hãy đổi cổng khác.");
        } catch (IOException ioEx) {
            log.error("Failed to start TcpServer on {}:{}: {}", bindHost, port, ioEx.getMessage(), ioEx);
            cleanupResources();
            updateStatus(ServerRunStatus.ERROR, "Không thể khởi động Server: " + ioEx.getMessage());
        }
    }

    private void acceptLoop() {
        while (running.get()) {
            ServerSocket currentSocket = this.serverSocket;
            if (currentSocket == null || currentSocket.isClosed()) {
                break;
            }
            try {
                Socket clientSocket = currentSocket.accept();
                AgentSession session = new AgentSession(clientSocket, this, listener);
                ExecutorService executor = this.sessionExecutor;
                if (running.get() && executor != null && !executor.isShutdown()) {
                    executor.submit(session);
                } else {
                    session.close();
                }
            } catch (IOException ex) {
                if (running.get()) {
                    log.warn("Error accepting Agent connection: {}", ex.getMessage());
                    listener.onConnectionError("N/A", "ACCEPT_ERROR", ex.getMessage());
                }
            }
        }
    }

    /**
     * Registers a validated session, closing any previous active session for the same {@code agentId}.
     *
     * @return {@code true} if an existing session was replaced
     */
    boolean registerSession(AgentSession newSession) {
        String id = newSession.getAgentId();
        AgentSession previous = activeSessions.put(id, newSession);
        if (previous != null && previous != newSession) {
            log.warn("Replacing existing active session for agentId={} (oldIp={}, newIp={})",
                    id, previous.getObservedIp(), newSession.getObservedIp());
            previous.close();
            return true;
        }
        return false;
    }

    boolean unregisterSession(String agentId, AgentSession expectedSession) {
        return activeSessions.remove(agentId, expectedSession);
    }

    /**
     * Stops the TCP server, closes all active Agent sessions, and shuts down worker threads.
     */
    public synchronized void stop() {
        if (!running.get() && status == ServerRunStatus.STOPPED) {
            return;
        }
        log.info("Stopping TcpServer...");
        running.set(false);
        cleanupResources();
        updateStatus(ServerRunStatus.STOPPED, "Server đã dừng");
    }

    private void cleanupResources() {
        ServerSocket socket = this.serverSocket;
        this.serverSocket = null;
        if (socket != null && !socket.isClosed()) {
            try {
                socket.close();
            } catch (IOException ex) {
                log.debug("Error closing ServerSocket: {}", ex.getMessage());
            }
        }

        for (AgentSession session : activeSessions.values()) {
            session.close();
        }
        activeSessions.clear();

        ExecutorService executor = this.sessionExecutor;
        this.sessionExecutor = null;
        if (executor != null) {
            executor.shutdownNow();
            try {
                executor.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void updateStatus(ServerRunStatus newStatus, String message) {
        this.status = newStatus;
        listener.onServerStatusChanged(newStatus, message);
    }

    public boolean isRunning() {
        return running.get();
    }

    public ServerRunStatus getStatus() {
        return status;
    }

    public int getBoundPort() {
        ServerSocket socket = this.serverSocket;
        return socket != null ? socket.getLocalPort() : -1;
    }

    public int getActiveSessionCount() {
        return activeSessions.size();
    }

    public List<AgentSessionInfo> getActiveSessionSnapshots() {
        return activeSessions.values().stream()
                .map(AgentSession::toSessionInfo)
                .toList();
    }

    public boolean isAgentConnected(String agentId) {
        if (agentId == null || !running.get()) {
            return false;
        }
        AgentSession session = activeSessions.get(agentId);
        return session != null && session.isActive();
    }

    /**
     * Sends a protocol message over the active TCP session of {@code agentId} using its synchronized frame writer.
     */
    public boolean sendToAgent(String agentId, com.landevicemonitor.common.protocol.ProtocolMessage message) {
        if (agentId == null || message == null || !running.get()) {
            return false;
        }
        AgentSession session = activeSessions.get(agentId);
        if (session == null || !session.isActive()) {
            return false;
        }
        try {
            session.sendMessage(message);
            return true;
        } catch (Exception ex) {
            log.warn("Failed to send {} to agentId={}: {}", message.type(), agentId, ex.getMessage());
            return false;
        }
    }
}
