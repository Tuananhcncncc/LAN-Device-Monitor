package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.util.AppConstants;

import java.time.Instant;

/**
 * Optional server-initiated session probe message.
 */
public record ServerPingMessage(
        MessageType type,
        int protocolVersion,
        Instant serverTime
) implements ProtocolMessage {

    public ServerPingMessage(Instant serverTime) {
        this(MessageType.SERVER_PING, AppConstants.PROTOCOL_VERSION, serverTime);
    }
}
