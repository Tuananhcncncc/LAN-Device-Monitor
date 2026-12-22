package com.landevicemonitor.server.service;

import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;

/**
 * Listener notified when two-way chat messages arrive or change delivery status on the Server.
 */
public interface ChatEventListener {

    default void onChatMessageRecorded(ChatMessage message) {
    }

    default void onChatDeliveryUpdated(String agentId, String messageId, ChatDeliveryStatus deliveryStatus) {
    }
}
