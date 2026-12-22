package com.landevicemonitor.server.service;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventSeverity;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MetricSample;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.common.protocol.ChatMessageAckMessage;
import com.landevicemonitor.common.protocol.ChatMessagePacket;
import com.landevicemonitor.common.protocol.HeartbeatMessage;
import com.landevicemonitor.common.protocol.ResourceAlertMessage;
import com.landevicemonitor.common.util.AppConstants;
import com.landevicemonitor.common.util.TimeFormatUtils;
import com.landevicemonitor.server.network.AgentSessionInfo;
import com.landevicemonitor.server.network.ServerNetworkListener;
import com.landevicemonitor.server.network.ServerRunStatus;
import com.landevicemonitor.server.repository.DatabaseInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Server-side source of truth for device Online/Offline/Unknown state, timeout detection,
 * and deduplicated event generation.
 */
public final class DeviceMonitorService implements ServerNetworkListener {

    private static final Logger log = LoggerFactory.getLogger(DeviceMonitorService.class);
    private static final int MAX_IN_MEMORY_EVENTS = 500;
    private static final Duration CONNECTION_ERROR_THROTTLE = Duration.ofSeconds(5);

    private final Clock clock;
    private final MonitorEventListener listener;
    private final MonitorPersistenceService persistenceService;
    private final Map<String, Device> devices = new LinkedHashMap<>();
    private final Map<String, Instant> lastMetricPersistedAt = new HashMap<>();
    private final Deque<MonitorEvent> recentEvents = new ConcurrentLinkedDeque<>();
    private final Map<String, Instant> lastConnectionErrors = new ConcurrentHashMap<>();
    private final Object stateLock = new Object();

    private volatile Duration offlineTimeout;
    private volatile Duration metricPersistInterval = Duration.ofSeconds(AppConstants.DEFAULT_METRIC_PERSIST_INTERVAL_SECONDS);
    private volatile ChatService chatService;
    private final Duration checkInterval;

    private ScheduledExecutorService timeoutScheduler;
    private ScheduledFuture<?> timeoutFuture;

    public DeviceMonitorService(MonitorEventListener listener) {
        this(listener, null);
    }

    public DeviceMonitorService(MonitorEventListener listener, MonitorPersistenceService persistenceService) {
        this(
                listener,
                Clock.systemUTC(),
                Duration.ofSeconds(AppConstants.DEFAULT_OFFLINE_TIMEOUT_SECONDS),
                Duration.ofSeconds(1),
                persistenceService
        );
    }

    public DeviceMonitorService(
            MonitorEventListener listener,
            Clock clock,
            Duration offlineTimeout,
            Duration checkInterval
    ) {
        this(listener, clock, offlineTimeout, checkInterval, null);
    }

    public DeviceMonitorService(
            MonitorEventListener listener,
            Clock clock,
            Duration offlineTimeout,
            Duration checkInterval,
            MonitorPersistenceService persistenceService
    ) {
        this.listener = Objects.requireNonNull(listener, "listener must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.offlineTimeout = validateTimeout(offlineTimeout);
        this.checkInterval = Objects.requireNonNull(checkInterval, "checkInterval must not be null");
        this.persistenceService = persistenceService;
        if (checkInterval.isZero() || checkInterval.isNegative()) {
            throw new IllegalArgumentException("checkInterval must be positive");
        }
    }

    /**
     * Initializes SQLite schema and restores persisted devices, recent events, and settings.
     * Must be executed on a background thread, not on the JavaFX Application Thread.
     */
    public void initializeFromStorage() {
        if (persistenceService == null) {
            return;
        }
        MonitorPersistenceService.StartupSnapshot snapshot =
                persistenceService.initializeAndRestore(clock.instant(), MAX_IN_MEMORY_EVENTS);

        synchronized (stateLock) {
            devices.clear();
            for (Device d : snapshot.devices()) {
                devices.put(d.agentId(), d);
            }
            recentEvents.clear();
            recentEvents.addAll(snapshot.recentEvents());

            String savedTimeout = snapshot.settings().get(DatabaseInitializer.KEY_OFFLINE_TIMEOUT);
            if (savedTimeout != null && !savedTimeout.isBlank()) {
                try {
                    long timeoutSec = Long.parseLong(savedTimeout.trim());
                    if (timeoutSec > 0) {
                        this.offlineTimeout = Duration.ofSeconds(timeoutSec);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            String savedMetricPersist = snapshot.settings().get(DatabaseInitializer.KEY_METRIC_PERSIST_INTERVAL);
            if (savedMetricPersist != null && !savedMetricPersist.isBlank()) {
                try {
                    long persistSec = Long.parseLong(savedMetricPersist.trim());
                    if (persistSec > 0) {
                        this.metricPersistInterval = Duration.ofSeconds(persistSec);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }

        log.info("Restored {} devices and {} recent events from SQLite (normalized {} previously ONLINE devices)",
                snapshot.devices().size(), snapshot.recentEvents().size(), snapshot.normalizedOnlineCount());
        listener.onStateRestored(snapshot.devices(), snapshot.recentEvents(), snapshot.settings());
    }

    private static Duration validateTimeout(Duration timeout) {
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("offlineTimeout must be positive");
        }
        return timeout;
    }

    public void setOfflineTimeout(Duration offlineTimeout) {
        this.offlineTimeout = validateTimeout(offlineTimeout);
    }

    public Duration getOfflineTimeout() {
        return offlineTimeout;
    }

    public void setMetricPersistInterval(Duration metricPersistInterval) {
        this.metricPersistInterval = validateTimeout(metricPersistInterval);
    }

    public Duration getMetricPersistInterval() {
        return metricPersistInterval;
    }

    public void setChatService(ChatService chatService) {
        this.chatService = chatService;
    }

    /**
     * Starts the background scheduler checking heartbeat timeouts.
     */
    public synchronized void startTimeoutMonitor() {
        if (timeoutScheduler != null && !timeoutScheduler.isShutdown()) {
            return;
        }
        timeoutScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "server-timeout-monitor");
            t.setDaemon(true);
            return t;
        });
        long periodMs = Math.max(50L, checkInterval.toMillis());
        timeoutFuture = timeoutScheduler.scheduleWithFixedDelay(
                this::safeCheckTimeouts,
                periodMs,
                periodMs,
                TimeUnit.MILLISECONDS
        );
        log.info("Timeout monitor started (offlineTimeout={}s, checkInterval={}ms)",
                offlineTimeout.toSeconds(), periodMs);
    }

    /**
     * Stops the background timeout scheduler cleanly.
     */
    public synchronized void stopTimeoutMonitor() {
        if (timeoutFuture != null) {
            timeoutFuture.cancel(false);
            timeoutFuture = null;
        }
        if (timeoutScheduler != null) {
            timeoutScheduler.shutdownNow();
            try {
                timeoutScheduler.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            timeoutScheduler = null;
        }
    }

    private void safeCheckTimeouts() {
        try {
            checkTimeouts();
        } catch (Exception ex) {
            log.error("Unexpected error in timeout monitor: {}", ex.getMessage(), ex);
        }
    }

    /**
     * Evaluates all known devices against {@code now - lastSeen > offlineTimeout}.
     * Emits {@link EventType#DEVICE_OFFLINE} once per transition to OFFLINE.
     */
    public void checkTimeouts() {
        List<Device> updatedDevices = new ArrayList<>();
        List<MonitorEvent> emittedEvents = new ArrayList<>();
        Duration timeout = this.offlineTimeout;

        synchronized (stateLock) {
            Instant now = clock.instant();
            long timeoutMs = timeout.toMillis();

            for (Map.Entry<String, Device> entry : devices.entrySet()) {
                Device current = entry.getValue();
                if (current.status() == DeviceStatus.OFFLINE || current.lastSeen() == null) {
                    continue;
                }
                long elapsedMs = Duration.between(current.lastSeen(), now).toMillis();
                if (elapsedMs > timeoutMs) {
                    String reason = "Không nhận heartbeat quá thời hạn (" + timeout.toSeconds() + "s)";
                    Device offlineDevice = new Device(
                            current.agentId(),
                            current.hostname(),
                            current.alias(),
                            current.osName(),
                            current.lastIp(),
                            DeviceStatus.OFFLINE,
                            current.firstSeen(),
                            current.lastSeen(),
                            current.lastDisconnect() != null ? current.lastDisconnect() : now,
                            current.agentVersion(),
                            current.createdAt(),
                            now,
                            current.latestCpuPercent(),
                            current.latestRamUsedBytes(),
                            current.latestRamTotalBytes(),
                            current.latestRamPercent(),
                            current.lastMetricTime(),
                            reason
                    );
                    entry.setValue(offlineDevice);
                    updatedDevices.add(offlineDevice);

                    MonitorEvent offlineEvent = new MonitorEvent(
                            current.agentId(),
                            current.displayName(),
                            EventType.DEVICE_OFFLINE,
                            reason + " [IP: " + safeIp(current.lastIp()) + "]",
                            now,
                            EventSeverity.WARNING
                    );
                    recordEventInternal(offlineEvent);
                    emittedEvents.add(offlineEvent);
                    persistDeviceAndOptionalEvent(offlineDevice, offlineEvent);
                    log.warn("Device transitioned to OFFLINE: agentId={} hostname={} elapsedMs={}",
                            current.agentId(), current.hostname(), elapsedMs);
                }
            }
        }

        notifyListeners(updatedDevices, emittedEvents);
    }

    @Override
    public void onServerStatusChanged(ServerRunStatus status, String message) {
        listener.onServerStatusChanged(status, message);

        Instant now = clock.instant();
        MonitorEvent serverEvent = switch (status) {
            case RUNNING -> new MonitorEvent(null, "Server", EventType.SERVER_STARTED, message, now, EventSeverity.INFO);
            case STOPPED -> new MonitorEvent(null, "Server", EventType.SERVER_STOPPED, message, now, EventSeverity.INFO);
            case ERROR -> new MonitorEvent(null, "Server", EventType.CONNECTION_ERROR, message, now, EventSeverity.ERROR);
            case STARTING -> null;
        };

        if (serverEvent != null) {
            synchronized (stateLock) {
                recordEventInternal(serverEvent);
                persistEventOnly(serverEvent);
            }
            listener.onEventRecorded(serverEvent);
        }
    }

    @Override
    public void onAgentRegistered(AgentSessionInfo sessionInfo, boolean replacedPreviousSession) {
        Device updated;
        MonitorEvent emitted = null;

        synchronized (stateLock) {
            Instant now = clock.instant();
            Device existing = devices.get(sessionInfo.agentId());

            if (existing == null) {
                updated = new Device(
                        sessionInfo.agentId(),
                        sessionInfo.hostname(),
                        null,
                        sessionInfo.osName(),
                        sessionInfo.effectiveIp(),
                        DeviceStatus.ONLINE,
                        now,
                        now,
                        null,
                        sessionInfo.agentVersion(),
                        now,
                        now,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null
                );
                emitted = new MonitorEvent(
                        updated.agentId(),
                        updated.displayName(),
                        EventType.DEVICE_REGISTERED,
                        "Thiết bị đăng ký lần đầu từ IP " + safeIp(updated.lastIp()),
                        now,
                        EventSeverity.INFO
                );
            } else {
                DeviceStatus previousStatus = existing.status();
                updated = new Device(
                        existing.agentId(),
                        sessionInfo.hostname(),
                        existing.alias(),
                        sessionInfo.osName(),
                        sessionInfo.effectiveIp(),
                        DeviceStatus.ONLINE,
                        existing.firstSeen(),
                        now,
                        existing.lastDisconnect(),
                        sessionInfo.agentVersion(),
                        existing.createdAt(),
                        now,
                        existing.latestCpuPercent(),
                        existing.latestRamUsedBytes(),
                        existing.latestRamTotalBytes(),
                        existing.latestRamPercent(),
                        existing.lastMetricTime(),
                        null
                );

                if (previousStatus == DeviceStatus.OFFLINE) {
                    emitted = new MonitorEvent(
                            updated.agentId(),
                            updated.displayName(),
                            EventType.DEVICE_RECONNECTED,
                            "Thiết bị kết nối trở lại (Online) từ IP " + safeIp(updated.lastIp()),
                            now,
                            EventSeverity.INFO
                    );
                } else if (previousStatus == DeviceStatus.UNKNOWN) {
                    emitted = new MonitorEvent(
                            updated.agentId(),
                            updated.displayName(),
                            EventType.DEVICE_ONLINE,
                            "Thiết bị đã Online từ IP " + safeIp(updated.lastIp()),
                            now,
                            EventSeverity.INFO
                    );
                }
            }

            devices.put(updated.agentId(), updated);
            if (emitted != null) {
                recordEventInternal(emitted);
            }
            persistDeviceAndOptionalEvent(updated, emitted);
        }

        listener.onDeviceUpdated(updated);
        if (emitted != null) {
            listener.onEventRecorded(emitted);
        }
    }

    @Override
    public void onHeartbeatReceived(String agentId, HeartbeatMessage heartbeat, Instant serverReceiveTime) {
        Device updated;
        MonitorEvent emitted = null;

        synchronized (stateLock) {
            Device existing = devices.get(agentId);
            if (existing == null) {
                log.warn("Ignoring heartbeat for unknown unregistered agentId={}", agentId);
                return;
            }

            // Always use server receive clock, never trust agentTime for timeout calculation.
            Instant now = clock.instant();
            DeviceStatus previousStatus = existing.status();

            Instant metricTime = (heartbeat.cpuPercent() != null || heartbeat.ramPercent() != null)
                    ? now
                    : existing.lastMetricTime();

            String updatedIp = (heartbeat.localIp() != null && !heartbeat.localIp().isBlank())
                    ? heartbeat.localIp().trim()
                    : existing.lastIp();

            updated = new Device(
                    existing.agentId(),
                    existing.hostname(),
                    existing.alias(),
                    existing.osName(),
                    updatedIp,
                    DeviceStatus.ONLINE,
                    existing.firstSeen(),
                    now,
                    existing.lastDisconnect(),
                    existing.agentVersion(),
                    existing.createdAt(),
                    now,
                    heartbeat.cpuPercent(),
                    heartbeat.ramUsedBytes(),
                    heartbeat.ramTotalBytes(),
                    heartbeat.ramPercent(),
                    metricTime,
                    null
            );

            devices.put(agentId, updated);

            if (previousStatus == DeviceStatus.OFFLINE) {
                emitted = new MonitorEvent(
                        updated.agentId(),
                        updated.displayName(),
                        EventType.DEVICE_RECONNECTED,
                        "Thiết bị nhận heartbeat trở lại (Online)",
                        now,
                        EventSeverity.INFO
                );
                recordEventInternal(emitted);
            } else if (previousStatus == DeviceStatus.UNKNOWN) {
                emitted = new MonitorEvent(
                        updated.agentId(),
                        updated.displayName(),
                        EventType.DEVICE_ONLINE,
                        "Thiết bị chuyển trạng thái Online",
                        now,
                        EventSeverity.INFO
                );
                recordEventInternal(emitted);
            }
            persistDeviceAndOptionalEvent(updated, emitted);
            persistMetricIfDue(agentId, heartbeat, now);
        }

        listener.onDeviceUpdated(updated);
        if (emitted != null) {
            listener.onEventRecorded(emitted);
        }
    }

    @Override
    public void onAgentDisconnected(String agentId, String observedIp, String reason) {
        Device updated = null;
        MonitorEvent emitted = null;

        synchronized (stateLock) {
            Instant now = clock.instant();
            Device existing = devices.get(agentId);
            if (existing != null) {
                updated = new Device(
                        existing.agentId(),
                        existing.hostname(),
                        existing.alias(),
                        existing.osName(),
                        existing.lastIp(),
                        existing.status(),
                        existing.firstSeen(),
                        existing.lastSeen(),
                        now,
                        existing.agentVersion(),
                        existing.createdAt(),
                        now,
                        existing.latestCpuPercent(),
                        existing.latestRamUsedBytes(),
                        existing.latestRamTotalBytes(),
                        existing.latestRamPercent(),
                        existing.lastMetricTime(),
                        existing.statusReason()
                );
                devices.put(agentId, updated);

                emitted = new MonitorEvent(
                        existing.agentId(),
                        existing.displayName(),
                        EventType.AGENT_DISCONNECTED,
                        "Session TCP đóng (" + safeIp(observedIp) + "): " + reason,
                        now,
                        EventSeverity.INFO
                );
                recordEventInternal(emitted);
                persistDeviceAndOptionalEvent(updated, emitted);
            }
        }

        if (updated != null) {
            listener.onDeviceUpdated(updated);
        }
        if (emitted != null) {
            listener.onEventRecorded(emitted);
        }
    }

    @Override
    public void onConnectionError(String observedIp, String code, String message) {
        Instant now = clock.instant();
        String throttleKey = safeIp(observedIp) + "|" + code;
        Instant lastSeenErr = lastConnectionErrors.get(throttleKey);
        if (lastSeenErr != null && Duration.between(lastSeenErr, now).compareTo(CONNECTION_ERROR_THROTTLE) < 0) {
            return;
        }
        lastConnectionErrors.put(throttleKey, now);

        MonitorEvent event = new MonitorEvent(
                null,
                safeIp(observedIp),
                EventType.CONNECTION_ERROR,
                "[" + code + "] " + message,
                now,
                EventSeverity.WARNING
        );
        synchronized (stateLock) {
            recordEventInternal(event);
            persistEventOnly(event);
        }
        listener.onEventRecorded(event);
    }

    @Override
    public void onChatMessageReceived(String agentId, ChatMessagePacket chatMessage, Instant serverReceiveTime) {
        ChatService service = this.chatService;
        if (service != null) {
            service.handleIncomingAgentMessage(agentId, chatMessage, serverReceiveTime);
        }
    }

    @Override
    public void onChatHistoryRequested(String agentId) {
        ChatService service = this.chatService;
        if (service != null) {
            service.handleHistoryRequest(agentId);
        }
    }

    @Override
    public void onChatAckReceived(String agentId, ChatMessageAckMessage ack) {
        ChatService service = this.chatService;
        if (service != null) {
            service.handleAgentAck(agentId, ack);
        }
    }

    @Override
    public void onResourceAlertReceived(String agentId, ResourceAlertMessage alert, Instant serverReceiveTime) {
        Instant eventTime = serverReceiveTime != null ? serverReceiveTime : clock.instant();
        MonitorEvent alertEvent;
        synchronized (stateLock) {
            Device device = devices.get(agentId);
            String deviceLabel = device != null ? device.displayName() : agentId;
            String hostname = device != null ? device.hostname() : agentId;
            String text = alert.message() != null && !alert.message().isBlank()
                    ? alert.message()
                    : String.format(java.util.Locale.US, "Cảnh báo %s đạt %.1f%% (ngưỡng %.0f%%)",
                            alert.resourceType().getDisplayName(), alert.currentValue(), alert.thresholdValue());
            String fullMessage = text + " [Host: " + hostname
                    + " | Thời điểm: " + TimeFormatUtils.formatLocal(eventTime) + "]";

            alertEvent = new MonitorEvent(
                    agentId,
                    deviceLabel,
                    EventType.RESOURCE_ALERT,
                    fullMessage,
                    eventTime,
                    EventSeverity.WARNING
            );
            recordEventInternal(alertEvent);
            persistEventOnly(alertEvent);
        }
        listener.onEventRecorded(alertEvent);
    }

    /**
     * Updates a device's local display alias without altering its {@code agentId}.
     */
    public void updateDeviceAlias(String agentId, String newAlias) {
        Device updated = null;
        Instant now = clock.instant();
        String normalizedAlias = (newAlias != null && !newAlias.isBlank()) ? newAlias.trim() : null;

        if (persistenceService != null) {
            persistenceService.updateDeviceAliasSync(agentId, normalizedAlias, now);
        }

        synchronized (stateLock) {
            Device existing = devices.get(agentId);
            if (existing != null) {
                updated = new Device(
                        existing.agentId(),
                        existing.hostname(),
                        normalizedAlias,
                        existing.osName(),
                        existing.lastIp(),
                        existing.status(),
                        existing.firstSeen(),
                        existing.lastSeen(),
                        existing.lastDisconnect(),
                        existing.agentVersion(),
                        existing.createdAt(),
                        now,
                        existing.latestCpuPercent(),
                        existing.latestRamUsedBytes(),
                        existing.latestRamTotalBytes(),
                        existing.latestRamPercent(),
                        existing.lastMetricTime(),
                        existing.statusReason()
                );
                devices.put(agentId, updated);
            }
        }

        if (updated != null) {
            listener.onDeviceUpdated(updated);
        }
    }

    public List<Device> getDevicesSnapshot() {
        synchronized (stateLock) {
            return devices.values().stream()
                    .sorted(Comparator.comparing(Device::hostname, String.CASE_INSENSITIVE_ORDER))
                    .toList();
        }
    }

    public Device getDevice(String agentId) {
        synchronized (stateLock) {
            return devices.get(agentId);
        }
    }

    public List<MonitorEvent> getRecentEventsSnapshot() {
        return List.copyOf(recentEvents);
    }

    public List<MonitorEvent> queryEvents(
            String keyword,
            EventType eventType,
            EventSeverity severity,
            Instant fromInclusive,
            Instant toInclusive,
            int limit
    ) {
        if (persistenceService != null) {
            return persistenceService.getEventRepository()
                    .findFiltered(keyword, eventType, severity, fromInclusive, toInclusive, limit);
        }
        return recentEvents.stream()
                .filter(e -> eventType == null || e.eventType() == eventType)
                .filter(e -> severity == null || e.severity() == severity)
                .filter(e -> fromInclusive == null || !e.eventTime().isBefore(fromInclusive))
                .filter(e -> toInclusive == null || !e.eventTime().isAfter(toInclusive))
                .filter(e -> keyword == null || keyword.isBlank()
                        || (e.deviceLabel() != null && e.deviceLabel().toLowerCase().contains(keyword.toLowerCase()))
                        || (e.agentId() != null && e.agentId().toLowerCase().contains(keyword.toLowerCase())))
                .limit(Math.max(1, limit))
                .toList();
    }

    public List<MetricSample> queryMetrics(String agentId, Instant fromInclusive, Instant toInclusive) {
        if (persistenceService == null) {
            return List.of();
        }
        if (agentId == null || agentId.isBlank()) {
            return persistenceService.getMetricRepository().findByTimeRange(fromInclusive, toInclusive);
        }
        return persistenceService.getMetricRepository().findByAgentAndTimeRange(agentId, fromInclusive, toInclusive);
    }

    public ServerSettings loadSettings() {
        if (persistenceService == null) {
            return ServerSettings.defaults();
        }
        return ServerSettings.fromMap(persistenceService.getSettingsRepository().findAll());
    }

    public void saveSettings(ServerSettings settings) {
        Objects.requireNonNull(settings, "settings must not be null");
        String validationError = settings.validate();
        if (validationError != null) {
            throw new IllegalArgumentException(validationError);
        }
        if (persistenceService != null) {
            persistenceService.saveSettingsSync(settings.toMap(), clock.instant());
        }
        setOfflineTimeout(Duration.ofSeconds(settings.offlineTimeoutSeconds()));
        setMetricPersistInterval(Duration.ofSeconds(settings.metricPersistIntervalSeconds()));
    }

    private void recordEventInternal(MonitorEvent event) {
        recentEvents.addFirst(event);
        while (recentEvents.size() > MAX_IN_MEMORY_EVENTS) {
            recentEvents.removeLast();
        }
    }

    private void notifyListeners(List<Device> updatedDevices, List<MonitorEvent> emittedEvents) {
        for (Device d : updatedDevices) {
            listener.onDeviceUpdated(d);
        }
        for (MonitorEvent e : emittedEvents) {
            listener.onEventRecorded(e);
        }
    }

    private void persistDeviceAndOptionalEvent(Device device, MonitorEvent event) {
        if (persistenceService != null) {
            persistenceService.saveDeviceAndOptionalEventAsync(device, event);
        }
    }

    private void persistEventOnly(MonitorEvent event) {
        if (persistenceService != null) {
            persistenceService.saveEventAsync(event);
        }
    }

    private void persistMetricIfDue(String agentId, HeartbeatMessage hb, Instant now) {
        if (persistenceService == null) {
            return;
        }
        boolean hasValidMetric = hb.cpuPercent() != null
                || hb.ramPercent() != null
                || (hb.ramUsedBytes() != null && hb.ramTotalBytes() != null);
        if (!hasValidMetric) {
            return;
        }
        Instant lastPersisted = lastMetricPersistedAt.get(agentId);
        if (lastPersisted != null && Duration.between(lastPersisted, now).compareTo(metricPersistInterval) < 0) {
            return;
        }
        lastMetricPersistedAt.put(agentId, now);
        persistenceService.saveMetricSampleAsync(new MetricSample(
                agentId,
                now,
                hb.cpuPercent(),
                hb.ramUsedBytes(),
                hb.ramTotalBytes(),
                hb.ramPercent()
        ));
    }

    private static String safeIp(String ip) {
        return (ip != null && !ip.isBlank()) ? ip : "N/A";
    }
}
