package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.util.AppConstants;

import java.util.List;

/**
 * Server response returning up to 48 hours of persisted chat messages for a single Agent.
 */
public record ChatHistoryMessage(
        MessageType type,
        int protocolVersion,
        String agentId,
        List<ChatMessage> messages,
        boolean reset
) implements ProtocolMessage {

    public ChatHistoryMessage {
        messages = messages != null ? List.copyOf(messages) : List.of();
    }

    public ChatHistoryMessage(String agentId, List<ChatMessage> messages) {
        this(MessageType.CHAT_HISTORY, AppConstants.PROTOCOL_VERSION, agentId, messages, true);
    }

    public ChatHistoryMessage(String agentId, List<ChatMessage> messages, boolean reset) {
        this(MessageType.CHAT_HISTORY, AppConstants.PROTOCOL_VERSION, agentId, messages, reset);
    }
}
