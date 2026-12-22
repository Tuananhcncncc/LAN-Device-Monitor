package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.util.AppConstants;

import java.time.Instant;

/**
 * Agent registration message sent upon TCP connection or reconnect.
 */
public record RegisterMessage(
        MessageType type,
        int protocolVersion,
        String agentId,
        String hostname,
        String os,
        String agentVersion,
        Instant agentTime,
        String localIp
) implements ProtocolMessage {

    public RegisterMessage(String agentId, String hostname, String os, String agentVersion, Instant agentTime) {
        this(MessageType.REGISTER, AppConstants.PROTOCOL_VERSION, agentId, hostname, os, agentVersion, agentTime, null);
    }

    public RegisterMessage(
            String agentId,
            String hostname,
            String os,
            String agentVersion,
            Instant agentTime,
            String localIp
    ) {
        this(MessageType.REGISTER, AppConstants.PROTOCOL_VERSION, agentId, hostname, os, agentVersion, agentTime, localIp);
    }
}
