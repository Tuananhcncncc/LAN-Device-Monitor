package com.landevicemonitor.common.model;

/**
 * Event types defined in Section 5.5 of the specification.
 */
public enum EventType {
    DEVICE_REGISTERED,
    DEVICE_ONLINE,
    DEVICE_OFFLINE,
    DEVICE_RECONNECTED,
    AGENT_DISCONNECTED,
    SERVER_STARTED,
    SERVER_STOPPED,
    CONNECTION_ERROR,
    RESOURCE_ALERT
}
