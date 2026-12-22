package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.util.AppConstants;

import java.time.Instant;

/**
 * Sent automatically by an Agent after registration to load its last 48 hours of chat history.
 */
public record ChatHistoryRequestMessage(
        MessageType type,
        int protocolVersion,
        String agentId,
        Instant requestedAt
) implements ProtocolMessage {

    public ChatHistoryRequestMessage(String agentId, Instant requestedAt) {
        this(MessageType.CHAT_HISTORY_REQUEST, AppConstants.PROTOCOL_VERSION, agentId, requestedAt);
    }
}
