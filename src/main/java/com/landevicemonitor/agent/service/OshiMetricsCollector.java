package com.landevicemonitor.agent.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import oshi.SystemInfo;
import oshi.hardware.CentralProcessor;
import oshi.hardware.GlobalMemory;
import oshi.hardware.HardwareAbstractionLayer;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/**
 * Collects CPU usage (via tick deltas) and RAM usage using OSHI.
 * Never returns synthetic metrics: unavailable values are returned as {@code null}.
 */
public final class OshiMetricsCollector {

    private static final Logger log = LoggerFactory.getLogger(OshiMetricsCollector.class);

    public interface HardwareSource {
        long[] readCpuTicks();

        long readTotalMemoryBytes();

        long readAvailableMemoryBytes();
    }

    private final HardwareSource hardwareSource;
    private final Clock clock;
    private long[] previousCpuTicks;

    public OshiMetricsCollector() {
        this(new DefaultOshiHardwareSource(), Clock.systemUTC());
    }

    public OshiMetricsCollector(HardwareSource hardwareSource, Clock clock) {
        this.hardwareSource = Objects.requireNonNull(hardwareSource, "hardwareSource must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Primes the initial CPU tick baseline so the next {@link #sample()} call can compute a delta.
     */
    public synchronized void warmUp() {
        try {
            long[] ticks = hardwareSource.readCpuTicks();
            if (ticks != null && ticks.length > 0) {
                this.previousCpuTicks = ticks.clone();
            }
        } catch (Throwable ex) {
            log.warn("Failed to prime OSHI CPU ticks: {}", ex.getMessage());
        }
    }

    /**
     * Samples current CPU% (delta since previous tick snapshot) and RAM usage.
     * The very first call without prior {@link #warmUp()} returns {@code cpuPercent = null}.
     */
    public synchronized MetricsSnapshot sample() {
        Instant now = clock.instant();
        Double cpuPercent = sampleCpuPercent();
        RamReading ram = sampleRam();
        return new MetricsSnapshot(
                now,
                cpuPercent,
                ram != null ? ram.usedBytes() : null,
                ram != null ? ram.totalBytes() : null,
                ram != null ? ram.percent() : null
        );
    }

    private Double sampleCpuPercent() {
        try {
            long[] currentTicks = hardwareSource.readCpuTicks();
            if (currentTicks == null || currentTicks.length == 0) {
                return null;
            }
            if (previousCpuTicks == null) {
                previousCpuTicks = currentTicks.clone();
                return null;
            }
            Double computed = calculateCpuPercentFromTicks(previousCpuTicks, currentTicks);
            previousCpuTicks = currentTicks.clone();
            return computed;
        } catch (Throwable ex) {
            log.warn("OSHI CPU read failed; reporting N/A: {}", ex.getMessage());
            return null;
        }
    }

    private RamReading sampleRam() {
        try {
            long total = hardwareSource.readTotalMemoryBytes();
            long available = hardwareSource.readAvailableMemoryBytes();
            return calculateRamReading(total, available);
        } catch (Throwable ex) {
            log.warn("OSHI memory read failed; reporting N/A: {}", ex.getMessage());
            return null;
        }
    }

    /**
     * Computes CPU load percentage [0.0, 100.0] from two OSHI {@link CentralProcessor.TickType} arrays.
     */
    public static Double calculateCpuPercentFromTicks(long[] previousTicks, long[] currentTicks) {
        if (previousTicks == null || currentTicks == null
                || previousTicks.length == 0 || previousTicks.length != currentTicks.length) {
            return null;
        }

        long totalDelta = 0L;
        for (int i = 0; i < currentTicks.length; i++) {
            long diff = currentTicks[i] - previousTicks[i];
            if (diff < 0L) {
                return null;
            }
            totalDelta += diff;
        }
        if (totalDelta <= 0L) {
            return null;
        }

        int idleIdx = CentralProcessor.TickType.IDLE.getIndex();
        int iowaitIdx = CentralProcessor.TickType.IOWAIT.getIndex();

        long idleDelta = 0L;
        if (idleIdx < currentTicks.length) {
            idleDelta += Math.max(0L, currentTicks[idleIdx] - previousTicks[idleIdx]);
        }
        if (iowaitIdx < currentTicks.length) {
            idleDelta += Math.max(0L, currentTicks[iowaitIdx] - previousTicks[iowaitIdx]);
        }

        long busyDelta = totalDelta - idleDelta;
        if (busyDelta < 0L) {
            busyDelta = 0L;
        }
        double percent = ((double) busyDelta / (double) totalDelta) * 100.0;
        if (!Double.isFinite(percent) || percent < 0.0 || percent > 100.0) {
            return null;
        }
        return roundOneDecimal(percent);
    }

    /**
     * Computes RAM used and percentage according to {@code (total - available) / total * 100}.
     */
    public static RamReading calculateRamReading(long totalBytes, long availableBytes) {
        if (totalBytes <= 0L || availableBytes < 0L || availableBytes > totalBytes) {
            return null;
        }
        long usedBytes = totalBytes - availableBytes;
        double percent = ((double) usedBytes / (double) totalBytes) * 100.0;
        if (!Double.isFinite(percent) || percent < 0.0 || percent > 100.0) {
            return null;
        }
        return new RamReading(usedBytes, totalBytes, roundOneDecimal(percent));
    }

    private static double roundOneDecimal(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    public record RamReading(long usedBytes, long totalBytes, double percent) {
    }

    private static final class DefaultOshiHardwareSource implements HardwareSource {
        private final CentralProcessor processor;
        private final GlobalMemory memory;

        DefaultOshiHardwareSource() {
            SystemInfo systemInfo = new SystemInfo();
            HardwareAbstractionLayer hal = systemInfo.getHardware();
            this.processor = hal.getProcessor();
            this.memory = hal.getMemory();
        }

        @Override
        public long[] readCpuTicks() {
            return processor.getSystemCpuLoadTicks();
        }

        @Override
        public long readTotalMemoryBytes() {
            return memory.getTotal();
        }

        @Override
        public long readAvailableMemoryBytes() {
            return memory.getAvailable();
        }
    }
}
