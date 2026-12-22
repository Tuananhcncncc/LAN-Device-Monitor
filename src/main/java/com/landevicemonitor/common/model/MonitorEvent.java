package com.landevicemonitor.common.model;

import java.time.Instant;

/**
 * Immutable event record emitted by the Server when device or listener state changes.
 */
public record MonitorEvent(
        Long id,
        String agentId,
        String deviceLabel,
        EventType eventType,
        String message,
        Instant eventTime,
        EventSeverity severity
) {
    public MonitorEvent(
            String agentId,
            String deviceLabel,
            EventType eventType,
            String message,
            Instant eventTime,
            EventSeverity severity
    ) {
        this(null, agentId, deviceLabel, eventType, message, eventTime, severity);
    }
}
