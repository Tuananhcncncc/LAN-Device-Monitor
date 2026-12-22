package com.landevicemonitor.server.service;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.server.network.ServerRunStatus;

import java.util.List;
import java.util.Map;

/**
 * Listener notified when monitored device state, listener status, persistence state, or events change.
 */
public interface MonitorEventListener {

    default void onServerStatusChanged(ServerRunStatus status, String message) {
    }

    default void onDeviceUpdated(Device device) {
    }

    default void onEventRecorded(MonitorEvent event) {
    }

    default void onStateRestored(List<Device> devices, List<MonitorEvent> events, Map<String, String> settings) {
    }

    default void onDatabaseError(String message) {
    }
}
