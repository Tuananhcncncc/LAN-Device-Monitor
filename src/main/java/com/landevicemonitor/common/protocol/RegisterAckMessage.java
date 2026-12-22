package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.util.AppConstants;

import java.time.Instant;

/**
 * Server acknowledgment sent in response to a {@link RegisterMessage}.
 */
public record RegisterAckMessage(
        MessageType type,
        int protocolVersion,
        boolean accepted,
        Instant serverTime,
        String message
) implements ProtocolMessage {

    public RegisterAckMessage(boolean accepted, Instant serverTime, String message) {
        this(MessageType.REGISTER_ACK, AppConstants.PROTOCOL_VERSION, accepted, serverTime, message);
    }
}
