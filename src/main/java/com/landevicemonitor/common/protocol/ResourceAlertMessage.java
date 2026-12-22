package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.model.ResourceAlert;
import com.landevicemonitor.common.model.ResourceType;
import com.landevicemonitor.common.util.AppConstants;

import java.time.Instant;

/**
 * Alert sent by an Agent when CPU or RAM remains at or above threshold for 3 consecutive samples.
 */
public record ResourceAlertMessage(
        MessageType type,
        int protocolVersion,
        String alertId,
        String agentId,
        ResourceType resourceType,
        double currentValue,
        double thresholdValue,
        int consecutiveSamples,
        Instant triggeredAt,
        String message
) implements ProtocolMessage {

    public ResourceAlertMessage(ResourceAlert alert) {
        this(
                MessageType.RESOURCE_ALERT,
                AppConstants.PROTOCOL_VERSION,
                alert.alertId(),
                alert.agentId(),
                alert.resourceType(),
                alert.currentValue(),
                alert.thresholdValue(),
                alert.consecutiveSamples(),
                alert.triggeredAt(),
                alert.message()
        );
    }
}
