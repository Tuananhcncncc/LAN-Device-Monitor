package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.common.util.AppConstants;

import java.time.Instant;

/**
 * Two-way free-text chat message sent between Monitoring Agent and Monitoring Server.
 */
public record ChatMessagePacket(
        MessageType type,
        int protocolVersion,
        String messageId,
        String agentId,
        ChatSender sender,
        String content,
        Instant timestamp
) implements ProtocolMessage {

    public ChatMessagePacket(
            String messageId,
            String agentId,
            ChatSender sender,
            String content,
            Instant timestamp
    ) {
        this(MessageType.CHAT_MESSAGE, AppConstants.PROTOCOL_VERSION, messageId, agentId, sender, content, timestamp);
    }
}
