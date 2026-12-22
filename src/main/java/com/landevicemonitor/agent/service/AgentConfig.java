package com.landevicemonitor.agent.service;

import com.landevicemonitor.common.util.AppConstants;

/**
 * Persisted local configuration and stable identity for a Monitoring Agent.
 */
public record AgentConfig(
        String agentId,
        String serverHost,
        int serverPort,
        int heartbeatIntervalSeconds
) {
    public static AgentConfig withDefaults(String agentId) {
        return new AgentConfig(
                agentId,
                AppConstants.DEFAULT_SERVER_HOST,
                AppConstants.DEFAULT_TCP_PORT,
                AppConstants.DEFAULT_HEARTBEAT_INTERVAL_SECONDS
        );
    }

    /**
     * Validates editable connection settings.
     *
     * @return descriptive Vietnamese error message if invalid, or {@code null} when valid
     */
    public String validate() {
        if (agentId == null || agentId.isBlank()) {
            return "Agent ID không hợp lệ.";
        }
        if (serverHost == null || serverHost.isBlank()) {
            return "Địa chỉ Server IP / hostname không được để trống.";
        }
        if (serverPort < 1 || serverPort > 65535) {
            return "Cổng TCP phải nằm trong khoảng 1–65535.";
        }
        if (heartbeatIntervalSeconds < 1 || heartbeatIntervalSeconds > 3600) {
            return "Chu kỳ Heartbeat phải từ 1 đến 3600 giây.";
        }
        return null;
    }
}
