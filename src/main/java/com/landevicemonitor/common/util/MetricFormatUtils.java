package com.landevicemonitor.common.util;

import java.util.Locale;

/**
 * Formats CPU percentages and byte counts for UI presentation, returning {@code N/A} for missing metrics.
 */
public final class MetricFormatUtils {

    private static final double KB = 1024.0;
    private static final double MB = KB * 1024.0;
    private static final double GB = MB * 1024.0;

    private MetricFormatUtils() {
    }

    public static String formatPercent(Double percent) {
        if (percent == null || !Double.isFinite(percent)) {
            return "N/A";
        }
        return String.format(Locale.US, "%.1f%%", percent);
    }

    public static String formatBytes(Long bytes) {
        if (bytes == null || bytes < 0L) {
            return "N/A";
        }
        if (bytes >= GB) {
            return String.format(Locale.US, "%.2f GB", bytes / GB);
        }
        if (bytes >= MB) {
            return String.format(Locale.US, "%.1f MB", bytes / MB);
        }
        if (bytes >= KB) {
            return String.format(Locale.US, "%.1f KB", bytes / KB);
        }
        return bytes + " B";
    }

    public static String formatRamSummary(Long usedBytes, Long totalBytes, Double ramPercent) {
        if (ramPercent == null && (usedBytes == null || totalBytes == null)) {
            return "N/A";
        }
        if (usedBytes != null && totalBytes != null) {
            return formatPercent(ramPercent) + " (" + formatBytes(usedBytes) + " / " + formatBytes(totalBytes) + ")";
        }
        return formatPercent(ramPercent);
    }
}
