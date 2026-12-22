package com.landevicemonitor.server.controller;

import java.time.Duration;
import java.time.Instant;

/**
 * Standard time-window options shared across Device Detail, Events, and Statistics views.
 */
public enum TimeRangeOption {
    ONE_HOUR("1 giờ", Duration.ofHours(1)),
    TWENTY_FOUR_HOURS("24 giờ", Duration.ofHours(24)),
    SEVEN_DAYS("7 ngày", Duration.ofDays(7)),
    ALL("Tất cả", null);

    private final String label;
    private final Duration duration;

    TimeRangeOption(String label, Duration duration) {
        this.label = label;
        this.duration = duration;
    }

    public Duration getDuration() {
        return duration;
    }

    public Instant computeFrom(Instant now) {
        return duration != null ? now.minus(duration) : Instant.EPOCH;
    }

    @Override
    public String toString() {
        return label;
    }
}
