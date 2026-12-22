package com.landevicemonitor.common.model;

import java.time.Instant;

/**
 * Immutable two-way chat message persisted at the Monitoring Server for 48 hours.
 */
public record ChatMessage(
        Long id,
        String messageId,
        String agentId,
        ChatSender sender,
        String content,
        Instant timestamp,
        ChatDeliveryStatus deliveryStatus
) {
    public ChatMessage(
            String messageId,
            String agentId,
            ChatSender sender,
            String content,
            Instant timestamp,
            ChatDeliveryStatus deliveryStatus
    ) {
        this(null, messageId, agentId, sender, content, timestamp, deliveryStatus);
    }

    public ChatMessage withDeliveryStatus(ChatDeliveryStatus newStatus) {
        return new ChatMessage(id, messageId, agentId, sender, content, timestamp, newStatus);
    }
}
