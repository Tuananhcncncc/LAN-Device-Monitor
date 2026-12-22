package com.landevicemonitor.agent.service;

import java.time.Instant;

/**
 * Immutable snapshot of Agent CPU and memory metrics sampled at a point in time.
 * Individual fields are {@code null} when hardware counters are unavailable.
 */
public record MetricsSnapshot(
        Instant sampledAt,
        Double cpuPercent,
        Long ramUsedBytes,
        Long ramTotalBytes,
        Double ramPercent
) {
    public static MetricsSnapshot empty(Instant sampledAt) {
        return new MetricsSnapshot(sampledAt, null, null, null, null);
    }
}
