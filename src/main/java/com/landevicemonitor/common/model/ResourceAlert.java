package com.landevicemonitor.common.model;

import java.time.Instant;

/**
 * Represents a CPU or RAM threshold alert evaluated by a Monitoring Agent.
 */
public record ResourceAlert(
        String alertId,
        String agentId,
        ResourceType resourceType,
        double currentValue,
        double thresholdValue,
        int consecutiveSamples,
        Instant triggeredAt,
        String message
) {
}
