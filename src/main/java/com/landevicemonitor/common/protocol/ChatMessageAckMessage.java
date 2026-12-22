package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.util.AppConstants;

import java.time.Instant;

/**
 * Acknowledgement confirming chat persistence at Server or delivery to Agent.
 */
public record ChatMessageAckMessage(
        MessageType type,
        int protocolVersion,
        String messageId,
        String agentId,
        ChatDeliveryStatus deliveryStatus,
        Instant ackTime,
        String info
) implements ProtocolMessage {

    public ChatMessageAckMessage(
            String messageId,
            String agentId,
            ChatDeliveryStatus deliveryStatus,
            Instant ackTime,
            String info
    ) {
        this(MessageType.CHAT_MESSAGE_ACK, AppConstants.PROTOCOL_VERSION,
                messageId, agentId, deliveryStatus, ackTime, info);
    }
}
