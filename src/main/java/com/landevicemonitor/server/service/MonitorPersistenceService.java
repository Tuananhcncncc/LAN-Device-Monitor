package com.landevicemonitor.server.service;

import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.MetricSample;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.common.util.AppConstants;
import com.landevicemonitor.server.repository.ChatRepository;
import com.landevicemonitor.server.repository.DatabaseException;
import com.landevicemonitor.server.repository.DatabaseInitializer;
import com.landevicemonitor.server.repository.DeviceRepository;
import com.landevicemonitor.server.repository.EventRepository;
import com.landevicemonitor.server.repository.MetricRepository;
import com.landevicemonitor.server.repository.SettingsRepository;
import com.landevicemonitor.server.repository.SqliteConnectionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Serializes all SQLite write operations onto a single writer thread and exposes safe read/transaction APIs.
 */
public final class MonitorPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(MonitorPersistenceService.class);

    public record StartupSnapshot(
            List<Device> devices,
            List<MonitorEvent> recentEvents,
            Map<String, String> settings,
            int normalizedOnlineCount
    ) {
    }

    private final SqliteConnectionFactory connectionFactory;
    private final DatabaseInitializer initializer;
    private final DeviceRepository deviceRepository;
    private final EventRepository eventRepository;
    private final MetricRepository metricRepository;
    private final SettingsRepository settingsRepository;
    private final ChatRepository chatRepository;
    private final Consumer<String> errorCallback;

    private final ExecutorService writeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sqlite-writer");
        t.setDaemon(true);
        return t;
    });

    public MonitorPersistenceService(SqliteConnectionFactory connectionFactory, Consumer<String> errorCallback) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory must not be null");
        this.initializer = new DatabaseInitializer(connectionFactory);
        this.deviceRepository = new DeviceRepository(connectionFactory);
        this.eventRepository = new EventRepository(connectionFactory);
        this.metricRepository = new MetricRepository(connectionFactory);
        this.settingsRepository = new SettingsRepository(connectionFactory);
        this.chatRepository = new ChatRepository(connectionFactory);
        this.errorCallback = errorCallback != null ? errorCallback : msg -> { };
    }

    /**
     * Initializes schema and restores devices, recent events, and settings synchronously on the caller thread
     * (call from a background initialization thread, never from the JavaFX UI thread).
     */
    public StartupSnapshot initializeAndRestore(Instant startupNow, int eventLimit) {
        initializer.initialize();
        Instant chatCutoff = startupNow.minus(Duration.ofHours(AppConstants.CHAT_RETENTION_HOURS));
        int normalizedCount = executeWriteSync(() -> inTransaction(conn -> {
            chatRepository.deleteOlderThan(conn, chatCutoff);
            return deviceRepository.markOnlineDevicesUnknownOnStartup(conn, startupNow);
        }));
        List<Device> devices = deviceRepository.findAll().stream()
                .map(this::enrichWithLatestMetric)
                .toList();
        List<MonitorEvent> events = eventRepository.findRecent(eventLimit);
        Map<String, String> settings = settingsRepository.findAll();
        return new StartupSnapshot(devices, events, settings, normalizedCount);
    }

    private Device enrichWithLatestMetric(Device device) {
        return metricRepository.findLatestByAgent(device.agentId())
                .map(sample -> new Device(
                        device.agentId(),
                        device.hostname(),
                        device.alias(),
                        device.osName(),
                        device.lastIp(),
                        device.status(),
                        device.firstSeen(),
                        device.lastSeen(),
                        device.lastDisconnect(),
                        device.agentVersion(),
                        device.createdAt(),
                        device.updatedAt(),
                        sample.cpuPercent(),
                        sample.ramUsedBytes(),
                        sample.ramTotalBytes(),
                        sample.ramPercent(),
                        sample.sampleTime(),
                        device.statusReason()
                ))
                .orElse(device);
    }

    public Future<?> saveDeviceAndOptionalEventAsync(Device device, MonitorEvent event) {
        Objects.requireNonNull(device, "device must not be null");
        return submitWrite("save device " + device.agentId(), () -> {
            inTransaction(conn -> {
                deviceRepository.upsert(conn, device);
                if (event != null) {
                    eventRepository.insert(conn, event);
                }
                return null;
            });
            return null;
        });
    }

    public Future<?> saveEventAsync(MonitorEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return submitWrite("save event " + event.eventType(), () -> {
            inTransaction(conn -> {
                eventRepository.insert(conn, event);
                return null;
            });
            return null;
        });
    }

    public Future<?> saveMetricSampleAsync(MetricSample sample) {
        Objects.requireNonNull(sample, "sample must not be null");
        return submitWrite("save metric for " + sample.agentId(), () -> {
            inTransaction(conn -> {
                metricRepository.insert(conn, sample);
                return null;
            });
            return null;
        });
    }

    public void updateDeviceAliasSync(String agentId, String alias, Instant updatedAt) {
        executeWriteSync(() -> inTransaction(conn -> {
            deviceRepository.updateAlias(conn, agentId, alias, updatedAt);
            return null;
        }));
    }

    public void saveSettingsSync(Map<String, String> settings, Instant updatedAt) {
        executeWriteSync(() -> inTransaction(conn -> {
            settingsRepository.upsertAll(conn, settings, updatedAt);
            return null;
        }));
    }

    public ChatMessage saveChatMessageSync(ChatMessage message) {
        Objects.requireNonNull(message, "message must not be null");
        return executeWriteSync(() -> inTransaction(conn -> chatRepository.insert(conn, message)));
    }

    public Future<?> updateChatDeliveryStatusAsync(String messageId, ChatDeliveryStatus status) {
        Objects.requireNonNull(messageId, "messageId must not be null");
        return submitWrite("update chat status " + messageId, () -> {
            inTransaction(conn -> {
                chatRepository.updateDeliveryStatus(conn, messageId, status);
                return null;
            });
            return null;
        });
    }

    public void updateChatDeliveryStatusSync(String messageId, ChatDeliveryStatus status) {
        Objects.requireNonNull(messageId, "messageId must not be null");
        executeWriteSync(() -> inTransaction(conn -> {
            chatRepository.updateDeliveryStatus(conn, messageId, status);
            return null;
        }));
    }

    public int purgeExpiredChatMessagesSync(Instant cutoffExclusive) {
        Objects.requireNonNull(cutoffExclusive, "cutoffExclusive must not be null");
        return executeWriteSync(() -> inTransaction(conn -> chatRepository.deleteOlderThan(conn, cutoffExclusive)));
    }

    public ChatRepository getChatRepository() {
        return chatRepository;
    }

    public DeviceRepository getDeviceRepository() {
        return deviceRepository;
    }

    public EventRepository getEventRepository() {
        return eventRepository;
    }

    public MetricRepository getMetricRepository() {
        return metricRepository;
    }

    public SettingsRepository getSettingsRepository() {
        return settingsRepository;
    }

    public SqliteConnectionFactory getConnectionFactory() {
        return connectionFactory;
    }

    /**
     * Waits briefly for pending write tasks to complete and closes the writer executor cleanly.
     */
    public void flushAndShutdown() {
        writeExecutor.shutdown();
        try {
            if (!writeExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                log.warn("SQLite writer did not drain within 5 seconds; forcing shutdown");
                writeExecutor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            writeExecutor.shutdownNow();
        }
    }

    private Future<?> submitWrite(String description, SqlTask<Void> task) {
        if (writeExecutor.isShutdown()) {
            return CompletableFutureStub.completed();
        }
        return writeExecutor.submit(() -> {
            try {
                task.run();
            } catch (Exception ex) {
                String msg = "Lỗi ghi SQLite (" + description + "): " + ex.getMessage();
                log.error(msg, ex);
                errorCallback.accept(msg);
            }
        });
    }

    private <T> T executeWriteSync(SqlTask<T> task) {
        Future<T> future = writeExecutor.submit(task::run);
        try {
            return future.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new DatabaseException("Thao tác ghi SQLite bị gián đoạn", ex);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            String msg = cause != null ? cause.getMessage() : ex.getMessage();
            log.error("SQLite write failure: {}", msg, cause);
            errorCallback.accept("Lỗi ghi SQLite: " + msg);
            if (cause instanceof DatabaseException dbEx) {
                throw dbEx;
            }
            throw new DatabaseException("Lỗi ghi SQLite: " + msg, cause);
        }
    }

    private <T> T inTransaction(ConnectionCallback<T> work) {
        try (Connection conn = connectionFactory.openConnection()) {
            conn.setAutoCommit(false);
            try {
                T result = work.execute(conn);
                conn.commit();
                return result;
            } catch (Exception ex) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    log.error("SQLite rollback failed: {}", rollbackEx.getMessage(), rollbackEx);
                }
                if (ex instanceof SQLException sqlEx) {
                    throw new DatabaseException(sqlEx.getMessage(), sqlEx);
                }
                if (ex instanceof DatabaseException dbEx) {
                    throw dbEx;
                }
                throw new DatabaseException("SQLite transaction error: " + ex.getMessage(), ex);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Không thể mở kết nối SQLite: " + ex.getMessage(), ex);
        }
    }

    @FunctionalInterface
    private interface SqlTask<T> {
        T run();
    }

    @FunctionalInterface
    private interface ConnectionCallback<T> {
        T execute(Connection conn) throws SQLException;
    }

    private static final class CompletableFutureStub {
        private static Future<?> completed() {
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }
    }
}
