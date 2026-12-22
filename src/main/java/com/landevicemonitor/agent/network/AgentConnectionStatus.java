package com.landevicemonitor.agent.network;

/**
 * Connection lifecycle states for the Monitoring Agent (Section 10.3).
 */
public enum AgentConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}
