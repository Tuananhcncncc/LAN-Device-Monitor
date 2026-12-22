package com.landevicemonitor.server.service;

import com.landevicemonitor.common.util.AppConstants;
import com.landevicemonitor.server.repository.DatabaseInitializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Validated Server configuration persisted in the {@code settings} SQLite table.
 */
public record ServerSettings(
        String bindHost,
        int tcpPort,
        int heartbeatIntervalSeconds,
        int offlineTimeoutSeconds,
        int metricPersistIntervalSeconds,
        int uiRefreshSeconds
) {

    public static ServerSettings defaults() {
        return new ServerSettings(
                AppConstants.DEFAULT_BIND_HOST,
                AppConstants.DEFAULT_TCP_PORT,
                AppConstants.DEFAULT_HEARTBEAT_INTERVAL_SECONDS,
                AppConstants.DEFAULT_OFFLINE_TIMEOUT_SECONDS,
                AppConstants.DEFAULT_METRIC_PERSIST_INTERVAL_SECONDS,
                AppConstants.DEFAULT_UI_REFRESH_SECONDS
        );
    }

    public static ServerSettings fromMap(Map<String, String> map) {
        ServerSettings def = defaults();
        if (map == null || map.isEmpty()) {
            return def;
        }
        String host = map.getOrDefault(DatabaseInitializer.KEY_BIND_HOST, def.bindHost()).trim();
        if (host.isEmpty()) {
            host = def.bindHost();
        }
        int port = parseIntOrDefault(map.get(DatabaseInitializer.KEY_TCP_PORT), def.tcpPort());
        int hb = parseIntOrDefault(map.get(DatabaseInitializer.KEY_HEARTBEAT_INTERVAL), def.heartbeatIntervalSeconds());
        int timeout = parseIntOrDefault(map.get(DatabaseInitializer.KEY_OFFLINE_TIMEOUT), def.offlineTimeoutSeconds());
        int persist = parseIntOrDefault(map.get(DatabaseInitializer.KEY_METRIC_PERSIST_INTERVAL), def.metricPersistIntervalSeconds());
        int refresh = parseIntOrDefault(map.get(DatabaseInitializer.KEY_UI_REFRESH_INTERVAL), def.uiRefreshSeconds());

        ServerSettings candidate = new ServerSettings(host, port, hb, timeout, persist, refresh);
        return candidate.validate() == null ? candidate : def;
    }

    public Map<String, String> toMap() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(DatabaseInitializer.KEY_BIND_HOST, bindHost);
        map.put(DatabaseInitializer.KEY_TCP_PORT, String.valueOf(tcpPort));
        map.put(DatabaseInitializer.KEY_HEARTBEAT_INTERVAL, String.valueOf(heartbeatIntervalSeconds));
        map.put(DatabaseInitializer.KEY_OFFLINE_TIMEOUT, String.valueOf(offlineTimeoutSeconds));
        map.put(DatabaseInitializer.KEY_METRIC_PERSIST_INTERVAL, String.valueOf(metricPersistIntervalSeconds));
        map.put(DatabaseInitializer.KEY_UI_REFRESH_INTERVAL, String.valueOf(uiRefreshSeconds));
        return map;
    }

    /**
     * Validates all setting fields against Section 5.9 rules.
     *
     * @return a descriptive Vietnamese error message if invalid, or {@code null} when valid
     */
    public String validate() {
        if (bindHost == null || bindHost.isBlank()) {
            return "Bind host không được để trống (ví dụ 0.0.0.0 hoặc IP LAN).";
        }
        if (tcpPort < 1 || tcpPort > 65535) {
            return "Cổng TCP phải nằm trong khoảng 1–65535.";
        }
        if (heartbeatIntervalSeconds < 1 || heartbeatIntervalSeconds > 3600) {
            return "Chu kỳ Heartbeat phải từ 1 đến 3600 giây.";
        }
        if (offlineTimeoutSeconds <= heartbeatIntervalSeconds) {
            return "Offline timeout (" + offlineTimeoutSeconds + "s) phải lớn hơn Heartbeat interval ("
                    + heartbeatIntervalSeconds + "s). Khuyến nghị ít nhất 2–3 lần chu kỳ heartbeat.";
        }
        if (metricPersistIntervalSeconds < 1 || metricPersistIntervalSeconds > 3600) {
            return "Chu kỳ lưu Metric phải từ 1 đến 3600 giây.";
        }
        if (uiRefreshSeconds < 1 || uiRefreshSeconds > 300) {
            return "Chu kỳ làm mới giao diện phải từ 1 đến 300 giây.";
        }
        return null;
    }

    private static int parseIntOrDefault(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
