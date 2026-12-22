package com.landevicemonitor.agent.service;

import org.junit.jupiter.api.Test;
import oshi.hardware.CentralProcessor.TickType;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OshiMetricsCollectorTest {

    @Test
    void calculatesCpuDeltaFromTicksAndValidatesEdgeCases() {
        long[] t0 = new long[TickType.values().length];
        long[] t1 = new long[TickType.values().length];
        t0[TickType.USER.getIndex()] = 100;
        t0[TickType.SYSTEM.getIndex()] = 50;
        t0[TickType.IDLE.getIndex()] = 850;

        t1[TickType.USER.getIndex()] = 130;   // +30 busy
        t1[TickType.SYSTEM.getIndex()] = 70;  // +20 busy
        t1[TickType.IDLE.getIndex()] = 1000;  // +150 idle => total=200, busy=50 => 25.0%

        assertEquals(25.0, OshiMetricsCollector.calculateCpuPercentFromTicks(t0, t1));
        assertNull(OshiMetricsCollector.calculateCpuPercentFromTicks(t0, t0)); // zero delta
        assertNull(OshiMetricsCollector.calculateCpuPercentFromTicks(t1, t0)); // counter regression
        assertNull(OshiMetricsCollector.calculateCpuPercentFromTicks(null, t1));
    }

    @Test
    void calculatesRamUsageAndHandlesInvalidMemoryValues() {
        OshiMetricsCollector.RamReading ram = OshiMetricsCollector.calculateRamReading(
                16L * 1024 * 1024 * 1024,
                4L * 1024 * 1024 * 1024
        );
        assertNotNull(ram);
        assertEquals(12L * 1024 * 1024 * 1024, ram.usedBytes());
        assertEquals(75.0, ram.percent());

        assertNull(OshiMetricsCollector.calculateRamReading(0L, 0L));
        assertNull(OshiMetricsCollector.calculateRamReading(1000L, -1L));
        assertNull(OshiMetricsCollector.calculateRamReading(1000L, 1200L));
    }

    @Test
    void returnsNullCpuOnFirstColdReadAndHandlesHardwareFailuresGracefully() {
        AtomicReference<long[]> ticks = new AtomicReference<>(new long[]{10, 0, 10, 80, 0, 0, 0, 0});
        OshiMetricsCollector.HardwareSource stubSource = new OshiMetricsCollector.HardwareSource() {
            @Override
            public long[] readCpuTicks() {
                return ticks.get();
            }

            @Override
            public long readTotalMemoryBytes() {
                return 8000L;
            }

            @Override
            public long readAvailableMemoryBytes() {
                return 2000L;
            }
        };

        OshiMetricsCollector collector = new OshiMetricsCollector(
                stubSource,
                Clock.fixed(Instant.parse("2026-12-01T02:00:00Z"), ZoneOffset.UTC)
        );

        MetricsSnapshot first = collector.sample();
        assertNull(first.cpuPercent());
        assertEquals(75.0, first.ramPercent());

        ticks.set(new long[]{30, 0, 20, 150, 0, 0, 0, 0}); // +30 busy, +70 idle => 30%
        MetricsSnapshot second = collector.sample();
        assertEquals(30.0, second.cpuPercent());
        assertEquals(6000L, second.ramUsedBytes());

        OshiMetricsCollector failingCollector = new OshiMetricsCollector(
                new OshiMetricsCollector.HardwareSource() {
                    @Override
                    public long[] readCpuTicks() {
                        throw new IllegalStateException("CPU counter unavailable");
                    }

                    @Override
                    public long readTotalMemoryBytes() {
                        throw new IllegalStateException("Memory counter unavailable");
                    }

                    @Override
                    public long readAvailableMemoryBytes() {
                        throw new IllegalStateException("Memory counter unavailable");
                    }
                },
                Clock.systemUTC()
        );

        MetricsSnapshot fallback = failingCollector.sample();
        assertNull(fallback.cpuPercent());
        assertNull(fallback.ramUsedBytes());
        assertNull(fallback.ramTotalBytes());
        assertNull(fallback.ramPercent());
    }

    @Test
    void readsRealHostMetricsViaOshiOnWindows() throws Exception {
        OshiMetricsCollector live = new OshiMetricsCollector();
        live.warmUp();
        Thread.sleep(150);
        MetricsSnapshot snapshot = live.sample();

        assertNotNull(snapshot.sampledAt());
        assertNotNull(snapshot.ramTotalBytes());
        assertTrue(snapshot.ramTotalBytes() > 0L);
        assertNotNull(snapshot.ramPercent());
        assertTrue(snapshot.ramPercent() >= 0.0 && snapshot.ramPercent() <= 100.0);
        if (snapshot.cpuPercent() != null) {
            assertTrue(snapshot.cpuPercent() >= 0.0 && snapshot.cpuPercent() <= 100.0);
        }
    }
}
