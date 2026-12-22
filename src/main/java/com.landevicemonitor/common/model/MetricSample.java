package com.landevicemonitor.common.model;

import java.time.Instant;

/**
 * Immutable CPU/RAM resource sample stored in the {@code metrics} table.
 */
public record MetricSample(
        Long id,
        String agentId,
        Instant sampleTime,
        Double cpuPercent,
        Long ramUsedBytes,
        Long ramTotalBytes,
        Double ramPercent
) {
    public MetricSample(
            String agentId,
            Instant sampleTime,
            Double cpuPercent,
            Long ramUsedBytes,
            Long ramTotalBytes,
            Double ramPercent
    ) {
        this(null, agentId, sampleTime, cpuPercent, ramUsedBytes, ramTotalBytes, ramPercent);
    }
}
