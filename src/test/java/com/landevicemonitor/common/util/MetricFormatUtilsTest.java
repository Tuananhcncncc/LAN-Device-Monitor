package com.landevicemonitor.common.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MetricFormatUtilsTest {

    @Test
    void formatsMissingAndValidMetricsCorrectly() {
        assertEquals("N/A", MetricFormatUtils.formatPercent(null));
        assertEquals("N/A", MetricFormatUtils.formatPercent(Double.NaN));
        assertEquals("18.4%", MetricFormatUtils.formatPercent(18.4));

        assertEquals("N/A", MetricFormatUtils.formatBytes(null));
        assertEquals("512 B", MetricFormatUtils.formatBytes(512L));
        assertEquals("1.50 GB", MetricFormatUtils.formatBytes((long) (1.5 * 1024 * 1024 * 1024)));

        assertEquals("N/A", MetricFormatUtils.formatRamSummary(null, null, null));
        assertEquals("50.0% (8.00 GB / 16.00 GB)",
                MetricFormatUtils.formatRamSummary(8L * 1024 * 1024 * 1024, 16L * 1024 * 1024 * 1024, 50.0));
    }
}
