package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.util.AppConstants;

import java.time.Instant;

/**
 * Periodic liveness and optional resource metric message sent by an Agent.
 * Metric fields may be {@code null} when unavailable.
 */
public record HeartbeatMessage(
        MessageType type,
        int protocolVersion,
        String agentId,
        Instant agentTime,
        Double cpuPercent,
        Long ramUsedBytes,
        Long ramTotalBytes,
        Double ramPercent,
        String localIp
) implements ProtocolMessage {

    public HeartbeatMessage(
            String agentId,
            Instant agentTime,
            Double cpuPercent,
            Long ramUsedBytes,
            Long ramTotalBytes,
            Double ramPercent
    ) {
        this(MessageType.HEARTBEAT, AppConstants.PROTOCOL_VERSION, agentId, agentTime,
                cpuPercent, ramUsedBytes, ramTotalBytes, ramPercent, null);
    }

    public HeartbeatMessage(
            String agentId,
            Instant agentTime,
            Double cpuPercent,
            Long ramUsedBytes,
            Long ramTotalBytes,
            Double ramPercent,
            String localIp
    ) {
        this(MessageType.HEARTBEAT, AppConstants.PROTOCOL_VERSION, agentId, agentTime,
                cpuPercent, ramUsedBytes, ramTotalBytes, ramPercent, localIp);
    }
}
