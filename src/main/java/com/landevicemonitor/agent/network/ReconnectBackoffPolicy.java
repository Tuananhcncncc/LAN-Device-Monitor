package com.landevicemonitor.agent.network;

import java.time.Duration;

/**
 * Reconnect backoff schedule specified in Section 5.2: 3s, 5s, 10s, 15s, capped at 30s.
 */
public final class ReconnectBackoffPolicy {

    private static final int[] DEFAULT_DELAYS_SECONDS = {3, 5, 10, 15, 30};
    private final Duration[] delays;

    public ReconnectBackoffPolicy() {
        this.delays = new Duration[DEFAULT_DELAYS_SECONDS.length];
        for (int i = 0; i < DEFAULT_DELAYS_SECONDS.length; i++) {
            this.delays[i] = Duration.ofSeconds(DEFAULT_DELAYS_SECONDS[i]);
        }
    }

    public ReconnectBackoffPolicy(Duration... customDelays) {
        if (customDelays == null || customDelays.length == 0) {
            throw new IllegalArgumentException("customDelays must not be empty");
        }
        for (Duration d : customDelays) {
            if (d == null || d.isZero() || d.isNegative()) {
                throw new IllegalArgumentException("All backoff delays must be positive");
            }
        }
        this.delays = customDelays.clone();
    }

    /**
     * Returns the delay for the given 1-based reconnect attempt number.
     */
    public Duration delayForAttempt(int attemptNumber) {
        if (attemptNumber <= 1) {
            return delays[0];
        }
        int index = Math.min(attemptNumber - 1, delays.length - 1);
        return delays[index];
    }
}
