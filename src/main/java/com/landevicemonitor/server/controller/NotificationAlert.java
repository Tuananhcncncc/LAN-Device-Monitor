package com.landevicemonitor.server.controller;

import com.landevicemonitor.common.model.MonitorEvent;

import java.util.UUID;

/**
 * In-memory UI alert item wrapping a recorded {@link MonitorEvent}.
 * Dismissing a notification removes it only from the UI list, never from SQLite.
 */
public record NotificationAlert(
        String alertId,
        MonitorEvent event
) {
    public NotificationAlert(MonitorEvent event) {
        this(UUID.randomUUID().toString(), event);
    }
}
