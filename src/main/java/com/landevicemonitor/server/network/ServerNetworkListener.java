package com.landevicemonitor.server.network;

import com.landevicemonitor.common.protocol.ChatMessageAckMessage;
import com.landevicemonitor.common.protocol.ChatMessagePacket;
import com.landevicemonitor.common.protocol.HeartbeatMessage;
import com.landevicemonitor.common.protocol.ResourceAlertMessage;

import java.time.Instant;

/**
 * Callback interface for TCP Server lifecycle and Agent session events.
 */
public interface ServerNetworkListener {

    default void onServerStatusChanged(ServerRunStatus status, String message) {
    }

    default void onAgentRegistered(AgentSessionInfo sessionInfo, boolean replacedPreviousSession) {
    }

    default void onHeartbeatReceived(String agentId, HeartbeatMessage heartbeat, Instant serverReceiveTime) {
    }

    default void onAgentDisconnected(String agentId, String observedIp, String reason) {
    }

    default void onConnectionError(String observedIp, String code, String message) {
    }

    default void onChatMessageReceived(String agentId, ChatMessagePacket chatMessage, Instant serverReceiveTime) {
    }

    default void onChatHistoryRequested(String agentId) {
    }

    default void onChatAckReceived(String agentId, ChatMessageAckMessage ack) {
    }

    default void onResourceAlertReceived(String agentId, ResourceAlertMessage alert, Instant serverReceiveTime) {
    }
}
