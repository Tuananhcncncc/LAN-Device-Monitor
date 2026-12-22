package com.landevicemonitor.common.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppConstantsTest {

    @Test
    void defaultTimingAndProtocolConstraintsMatchSpecification() {
        assertEquals(1, AppConstants.PROTOCOL_VERSION);
        assertEquals(5050, AppConstants.DEFAULT_TCP_PORT);
        assertEquals(5, AppConstants.DEFAULT_HEARTBEAT_INTERVAL_SECONDS);
        assertEquals(15, AppConstants.DEFAULT_OFFLINE_TIMEOUT_SECONDS);
        assertTrue(AppConstants.DEFAULT_OFFLINE_TIMEOUT_SECONDS > AppConstants.DEFAULT_HEARTBEAT_INTERVAL_SECONDS);
        assertEquals(30, AppConstants.DEFAULT_METRIC_PERSIST_INTERVAL_SECONDS);
        assertEquals(40.0, AppConstants.DEFAULT_CPU_ALERT_THRESHOLD);
        assertEquals(80.0, AppConstants.DEFAULT_RAM_ALERT_THRESHOLD);
        assertEquals(3, AppConstants.DEFAULT_RESOURCE_ALERT_CONSECUTIVE_SAMPLES);
        assertEquals(48, AppConstants.CHAT_RETENTION_HOURS);
        assertEquals(16 * 1024, AppConstants.MAX_FRAME_BYTES);
    }
}
