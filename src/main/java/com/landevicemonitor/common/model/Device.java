package com.landevicemonitor.common.model;

import java.time.Instant;

/**
 * Represents a monitored Agent device tracked by the Monitoring Server.
 */
public record Device(
        String agentId,
        String hostname,
        String alias,
        String osName,
        String lastIp,
        DeviceStatus status,
        Instant firstSeen,
        Instant lastSeen,
        Instant lastDisconnect,
        String agentVersion,
        Instant createdAt,
        Instant updatedAt,
        Double latestCpuPercent,
        Long latestRamUsedBytes,
        Long latestRamTotalBytes,
        Double latestRamPercent,
        Instant lastMetricTime,
        String statusReason
) {
    public String displayName() {
        return (alias != null && !alias.isBlank()) ? alias : hostname;
    }
}
