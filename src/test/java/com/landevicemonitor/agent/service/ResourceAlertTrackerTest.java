package com.landevicemonitor.agent.service;

import com.landevicemonitor.common.model.ResourceType;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourceAlertTrackerTest {

    @Test
    void doesNotAlertWhenCpuAndRamRemainBelowThreshold() {
        ResourceAlertTracker tracker = new ResourceAlertTracker(40.0, 80.0, 3);
        Instant t = Instant.parse("2026-12-22T10:00:00Z");

        for (int i = 0; i < 5; i++) {
            var outcome = tracker.evaluate("agent-1",
                    new MetricsSnapshot(t.plusSeconds(i * 5L), 30.0, 6_000L, 10_000L, 60.0));
            assertTrue(outcome.newlyTriggered().isEmpty());
            assertTrue(outcome.activeAlerts().isEmpty());
        }
    }

    @Test
    void triggersCpuAlertOnceAfterThreeConsecutiveSamplesSuppressesDuplicatesAndResetsAfterDrop() {
        ResourceAlertTracker tracker = new ResourceAlertTracker(40.0, 80.0, 3);
        Instant t = Instant.parse("2026-12-22T10:00:00Z");

        // Sample 1 & 2 above threshold -> no alert yet
        var s1 = tracker.evaluate("agent-1", new MetricsSnapshot(t, 45.0, null, null, 50.0));
        assertTrue(s1.newlyTriggered().isEmpty());
        var s2 = tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(5), 50.0, null, null, 50.0));
        assertTrue(s2.newlyTriggered().isEmpty());

        // Brief drop below threshold resets counter
        var drop = tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(10), 39.9, null, null, 50.0));
        assertTrue(drop.newlyTriggered().isEmpty());
        assertNull(drop.activeCpuAlert());

        // 3 consecutive samples >= 40% -> alert fires on the 3rd sample
        assertTrue(tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(15), 40.0, null, null, 50.0))
                .newlyTriggered().isEmpty());
        assertTrue(tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(20), 55.5, null, null, 50.0))
                .newlyTriggered().isEmpty());

        var s3 = tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(25), 62.0, null, null, 50.0));
        assertEquals(1, s3.newlyTriggered().size());
        assertEquals(ResourceType.CPU, s3.newlyTriggered().get(0).resourceType());
        assertNotNull(s3.activeCpuAlert());
        assertTrue(s3.activeCpuAlert().message().contains("62%"));
        assertTrue(s3.activeCpuAlert().message().contains("40%"));

        // Sustained high CPU -> active alert stays visible locally, NO duplicate trigger emitted
        var s4 = tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(30), 70.0, null, null, 50.0));
        assertTrue(s4.newlyTriggered().isEmpty());
        assertNotNull(s4.activeCpuAlert());
        assertTrue(s4.activeCpuAlert().message().contains("70%"));

        // Drops back below threshold -> state resets cleanly
        var recovered = tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(35), 35.0, null, null, 50.0));
        assertTrue(recovered.newlyTriggered().isEmpty());
        assertNull(recovered.activeCpuAlert());

        // Exceeds threshold again for 3 consecutive samples -> fires a brand-new alert
        assertTrue(tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(40), 41.0, null, null, 50.0))
                .newlyTriggered().isEmpty());
        assertTrue(tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(45), 42.0, null, null, 50.0))
                .newlyTriggered().isEmpty());
        var secondAlert = tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(50), 48.0, null, null, 50.0));
        assertEquals(1, secondAlert.newlyTriggered().size());
        assertEquals(ResourceType.CPU, secondAlert.newlyTriggered().get(0).resourceType());
    }

    @Test
    void triggersDistinctRamAndCpuAlertsIndependently() {
        ResourceAlertTracker tracker = new ResourceAlertTracker(40.0, 80.0, 3);
        Instant t = Instant.parse("2026-12-22T10:00:00Z");

        // Sample 1-2: both CPU and RAM high
        assertTrue(tracker.evaluate("agent-1", new MetricsSnapshot(t, 45.0, 8_000L, 10_000L, 80.0))
                .newlyTriggered().isEmpty());
        assertTrue(tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(5), 50.0, 8_200L, 10_000L, 82.0))
                .newlyTriggered().isEmpty());

        // Sample 3: emits both CPU and RAM alerts distinctly
        var s3 = tracker.evaluate("agent-1", new MetricsSnapshot(t.plusSeconds(10), 55.0, 8_500L, 10_000L, 85.0));
        assertEquals(2, s3.newlyTriggered().size());
        assertNotNull(s3.activeCpuAlert());
        assertNotNull(s3.activeRamAlert());
        assertEquals(ResourceType.CPU, s3.activeCpuAlert().resourceType());
        assertEquals(ResourceType.RAM, s3.activeRamAlert().resourceType());
        assertEquals(2, s3.activeAlerts().size());
    }
}
