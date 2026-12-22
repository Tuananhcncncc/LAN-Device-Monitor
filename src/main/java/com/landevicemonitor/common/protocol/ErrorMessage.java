package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.util.AppConstants;

/**
 * Bidirectional protocol error notification frame.
 */
public record ErrorMessage(
        MessageType type,
        int protocolVersion,
        String code,
        String message
) implements ProtocolMessage {

    public ErrorMessage(String code, String message) {
        this(MessageType.ERROR, AppConstants.PROTOCOL_VERSION, code, message);
    }
}
