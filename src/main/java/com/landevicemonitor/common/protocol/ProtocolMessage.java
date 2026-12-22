package com.landevicemonitor.common.protocol;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * Base contract for all JSON newline-delimited protocol frames.
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "type",
        visible = true
)
@JsonSubTypes({
        @JsonSubTypes.Type(value = RegisterMessage.class, name = "REGISTER"),
        @JsonSubTypes.Type(value = RegisterAckMessage.class, name = "REGISTER_ACK"),
        @JsonSubTypes.Type(value = HeartbeatMessage.class, name = "HEARTBEAT"),
        @JsonSubTypes.Type(value = ErrorMessage.class, name = "ERROR"),
        @JsonSubTypes.Type(value = ServerPingMessage.class, name = "SERVER_PING"),
        @JsonSubTypes.Type(value = ChatMessagePacket.class, name = "CHAT_MESSAGE"),
        @JsonSubTypes.Type(value = ChatHistoryRequestMessage.class, name = "CHAT_HISTORY_REQUEST"),
        @JsonSubTypes.Type(value = ChatHistoryMessage.class, name = "CHAT_HISTORY"),
        @JsonSubTypes.Type(value = ChatMessageAckMessage.class, name = "CHAT_MESSAGE_ACK"),
        @JsonSubTypes.Type(value = ResourceAlertMessage.class, name = "RESOURCE_ALERT")
})
public sealed interface ProtocolMessage
        permits RegisterMessage, RegisterAckMessage, HeartbeatMessage, ErrorMessage, ServerPingMessage,
        ChatMessagePacket, ChatHistoryRequestMessage, ChatHistoryMessage, ChatMessageAckMessage,
        ResourceAlertMessage {

    MessageType type();

    int protocolVersion();
}
