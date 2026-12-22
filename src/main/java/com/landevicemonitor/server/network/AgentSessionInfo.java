package com.landevicemonitor.server.network;

import com.landevicemonitor.common.model.DeviceStatus;

import java.time.Instant;

/**
 * Immutable snapshot of an Agent session observed by the Server network layer.
 */
public record AgentSessionInfo(
        String agentId,
        String hostname,
        String observedIp,
        String osName,
        String agentVersion,
        DeviceStatus status,
        Instant connectedAt,
        Instant lastSeenAt,
        String reportedIp
) {
    public AgentSessionInfo(
            String agentId,
            String hostname,
            String observedIp,
            String osName,
            String agentVersion,
            DeviceStatus status,
            Instant connectedAt,
            Instant lastSeenAt
    ) {
        this(agentId, hostname, observedIp, osName, agentVersion, status, connectedAt, lastSeenAt, null);
    }

    /**
     * Returns the Agent-reported local IPv4 when present, otherwise falls back to the socket peer IP.
     */
    public String effectiveIp() {
        return (reportedIp != null && !reportedIp.isBlank()) ? reportedIp : observedIp;
    }
}
