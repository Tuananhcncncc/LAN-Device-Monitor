package com.landevicemonitor.agent.service;

import com.landevicemonitor.common.model.ResourceAlert;
import com.landevicemonitor.common.model.ResourceType;
import com.landevicemonitor.common.util.AppConstants;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Evaluates consecutive CPU and RAM samples against configured thresholds (default 40% CPU, 80% RAM, 3 samples).
 * Emits at most one alert per sustained threshold breach and resets cleanly once usage drops below threshold.
 */
public final class ResourceAlertTracker {

    /**
     * Result of evaluating a single {@link MetricsSnapshot}.
     */
    public record EvaluationOutcome(
            List<ResourceAlert> newlyTriggered,
            ResourceAlert activeCpuAlert,
            ResourceAlert activeRamAlert
    ) {
        public EvaluationOutcome {
            newlyTriggered = newlyTriggered != null ? List.copyOf(newlyTriggered) : List.of();
        }

        public List<ResourceAlert> activeAlerts() {
            List<ResourceAlert> active = new ArrayList<>(2);
            if (activeCpuAlert != null) {
                active.add(activeCpuAlert);
            }
            if (activeRamAlert != null) {
                active.add(activeRamAlert);
            }
            return active;
        }
    }

    private static final class ResourceState {
        private final ResourceType type;
        private final double threshold;
        private int consecutiveAbove = 0;
        private boolean alertActive = false;
        private ResourceAlert latestAlert = null;

        private ResourceState(ResourceType type, double threshold) {
            this.type = type;
            this.threshold = threshold;
        }
    }

    private final int requiredConsecutiveSamples;
    private final ResourceState cpuState;
    private final ResourceState ramState;

    public ResourceAlertTracker() {
        this(
                AppConstants.DEFAULT_CPU_ALERT_THRESHOLD,
                AppConstants.DEFAULT_RAM_ALERT_THRESHOLD,
                AppConstants.DEFAULT_RESOURCE_ALERT_CONSECUTIVE_SAMPLES
        );
    }

    public ResourceAlertTracker(double cpuThreshold, double ramThreshold, int requiredConsecutiveSamples) {
        if (!Double.isFinite(cpuThreshold) || cpuThreshold <= 0.0 || cpuThreshold > 100.0) {
            throw new IllegalArgumentException("cpuThreshold must be in (0, 100]");
        }
        if (!Double.isFinite(ramThreshold) || ramThreshold <= 0.0 || ramThreshold > 100.0) {
            throw new IllegalArgumentException("ramThreshold must be in (0, 100]");
        }
        if (requiredConsecutiveSamples < 1) {
            throw new IllegalArgumentException("requiredConsecutiveSamples must be >= 1");
        }
        this.requiredConsecutiveSamples = requiredConsecutiveSamples;
        this.cpuState = new ResourceState(ResourceType.CPU, cpuThreshold);
        this.ramState = new ResourceState(ResourceType.RAM, ramThreshold);
    }

    public synchronized EvaluationOutcome evaluate(String agentId, MetricsSnapshot snapshot) {
        Objects.requireNonNull(agentId, "agentId must not be null");
        if (snapshot == null) {
            return new EvaluationOutcome(List.of(), cpuState.latestAlert, ramState.latestAlert);
        }
        Instant sampleTime = snapshot.sampledAt() != null ? snapshot.sampledAt() : Instant.now();
        List<ResourceAlert> newlyTriggered = new ArrayList<>(2);

        ResourceAlert cpuNew = updateResource(cpuState, agentId, snapshot.cpuPercent(), sampleTime);
        if (cpuNew != null) {
            newlyTriggered.add(cpuNew);
        }
        ResourceAlert ramNew = updateResource(ramState, agentId, snapshot.ramPercent(), sampleTime);
        if (ramNew != null) {
            newlyTriggered.add(ramNew);
        }

        return new EvaluationOutcome(
                newlyTriggered,
                cpuState.alertActive ? cpuState.latestAlert : null,
                ramState.alertActive ? ramState.latestAlert : null
        );
    }

    private ResourceAlert updateResource(
            ResourceState state,
            String agentId,
            Double value,
            Instant sampleTime
    ) {
        if (value == null || !Double.isFinite(value) || value < state.threshold) {
            state.consecutiveAbove = 0;
            state.alertActive = false;
            state.latestAlert = null;
            return null;
        }

        state.consecutiveAbove++;
        String formattedMessage = formatAlertMessage(state.type, value, state.threshold);

        if (!state.alertActive && state.consecutiveAbove >= requiredConsecutiveSamples) {
            state.alertActive = true;
            ResourceAlert triggered = new ResourceAlert(
                    UUID.randomUUID().toString(),
                    agentId,
                    state.type,
                    value,
                    state.threshold,
                    state.consecutiveAbove,
                    sampleTime,
                    formattedMessage
            );
            state.latestAlert = triggered;
            return triggered;
        }

        if (state.alertActive && state.latestAlert != null) {
            // Update local UI reading while high, without re-sending duplicate alert to Server.
            state.latestAlert = new ResourceAlert(
                    state.latestAlert.alertId(),
                    agentId,
                    state.type,
                    value,
                    state.threshold,
                    state.consecutiveAbove,
                    sampleTime,
                    formattedMessage
            );
        }
        return null;
    }

    public static String formatAlertMessage(ResourceType type, double currentValue, double thresholdValue) {
        String currentText = formatPercentNumber(currentValue);
        String thresholdText = formatPercentNumber(thresholdValue);
        return "Cảnh báo: " + type.getDisplayName() + " đang sử dụng " + currentText
                + ", vượt ngưỡng cho phép " + thresholdText + ".";
    }

    private static String formatPercentNumber(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.05) {
            return String.format(Locale.US, "%.0f%%", value);
        }
        return String.format(Locale.US, "%.1f%%", value);
    }
}
