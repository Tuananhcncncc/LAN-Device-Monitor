package com.landevicemonitor.common.util;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Formats UTC {@link Instant} timestamps into local display strings.
 */
public final class TimeFormatUtils {

    private static final DateTimeFormatter LOCAL_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private TimeFormatUtils() {
    }

    public static String formatLocal(Instant instant) {
        return instant != null ? LOCAL_FORMATTER.format(instant) : "N/A";
    }
}
