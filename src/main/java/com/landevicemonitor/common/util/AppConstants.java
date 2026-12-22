package com.landevicemonitor.common.util;

/**
 * Shared application and protocol defaults defined by the specification.
 */
public final class AppConstants {

    public static final String APP_NAME = "LAN Device Monitor Pro";
    public static final String APP_VERSION = "1.0.0";
    public static final int PROTOCOL_VERSION = 1;

    public static final String DEFAULT_BIND_HOST = "0.0.0.0";
    public static final String DEFAULT_SERVER_HOST = "127.0.0.1";
    public static final int DEFAULT_TCP_PORT = 5050;

    public static final int DEFAULT_HEARTBEAT_INTERVAL_SECONDS = 5;
    public static final int DEFAULT_OFFLINE_TIMEOUT_SECONDS = 15;
    public static final int DEFAULT_METRIC_PERSIST_INTERVAL_SECONDS = 30;
    public static final int DEFAULT_UI_REFRESH_SECONDS = 2;

    public static final double DEFAULT_CPU_ALERT_THRESHOLD = 40.0;
    public static final double DEFAULT_RAM_ALERT_THRESHOLD = 80.0;
    public static final int DEFAULT_RESOURCE_ALERT_CONSECUTIVE_SAMPLES = 3;

    public static final int CHAT_RETENTION_HOURS = 48;
    public static final int MAX_CHAT_CONTENT_LENGTH = 2000;

    /**
     * Maximum allowed TCP JSON frame size in bytes (16 KB).
     */
    public static final int MAX_FRAME_BYTES = 16 * 1024;

    public static final String THEME_CSS_PATH = "/css/theme.css";

    private AppConstants() {
    }
}
