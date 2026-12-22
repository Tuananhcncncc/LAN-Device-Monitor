package com.landevicemonitor.server.network;

/**
 * Lifecycle state of the Monitoring Server TCP listener.
 */
public enum ServerRunStatus {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR
}
