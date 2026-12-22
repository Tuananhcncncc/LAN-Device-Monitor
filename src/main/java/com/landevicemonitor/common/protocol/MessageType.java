package com.landevicemonitor.common.protocol;

/**
 * Supported TCP JSON message types between Monitoring Agent and Monitoring Server.
 */
public enum MessageType {
    REGISTER,
    REGISTER_ACK,
    HEARTBEAT,
    ERROR,
    SERVER_PING,
    CHAT_MESSAGE,
    CHAT_HISTORY_REQUEST,
    CHAT_HISTORY,
    CHAT_MESSAGE_ACK,
    RESOURCE_ALERT
}
