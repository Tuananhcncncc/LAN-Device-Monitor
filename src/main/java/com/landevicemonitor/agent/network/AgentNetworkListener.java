package com.landevicemonitor.agent.network;

import com.landevicemonitor.agent.service.MetricsSnapshot;
import com.landevicemonitor.agent.service.ResourceAlertTracker;
import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.protocol.ErrorMessage;
import com.landevicemonitor.common.protocol.RegisterAckMessage;

import java.time.Instant;
import java.util.List;

/**
 * Callback interface for Agent TCP connection, registration, heartbeat, metrics, chat, and alert events.
 */
public interface AgentNetworkListener {

    default void onStatusChanged(AgentConnectionStatus status, String detail) {
    }

    default void onRegistered(RegisterAckMessage ack) {
    }

    default void onHeartbeatSent(Instant sentTime) {
    }

    default void onMetricsSampled(MetricsSnapshot snapshot) {
    }

    default void onServerError(ErrorMessage error) {
    }

    default void onChatMessageReceived(ChatMessage message) {
    }

    default void onChatHistoryReceived(List<ChatMessage> messages, boolean reset) {
    }

    default void onChatDeliveryUpdated(String messageId, ChatDeliveryStatus deliveryStatus) {
    }

    default void onResourceAlertEvaluated(ResourceAlertTracker.EvaluationOutcome outcome) {
    }
}
