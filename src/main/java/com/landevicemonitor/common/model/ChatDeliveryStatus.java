package com.landevicemonitor.common.model;

/**
 * Tracks persistence and peer delivery state of a chat message.
 */
public enum ChatDeliveryStatus {
    PENDING("Đang gửi..."),
    SAVED_AT_SERVER("Đã lưu tại Server"),
    DELIVERED("Đã gửi đến Agent"),
    FAILED("Gửi thất bại");

    private final String displayText;

    ChatDeliveryStatus(String displayText) {
        this.displayText = displayText;
    }

    public String getDisplayText() {
        return displayText;
    }
}
