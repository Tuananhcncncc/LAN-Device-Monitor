package com.landevicemonitor.agent.service;

import com.landevicemonitor.common.util.AppConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;

/**
 * Loads and persists Agent configuration and stable {@code agentId} in the user data directory.
 */
public final class AgentConfigStore {

    private static final Logger log = LoggerFactory.getLogger(AgentConfigStore.class);

    private static final String KEY_AGENT_ID = "agent.id";
    private static final String KEY_SERVER_HOST = "server.host";
    private static final String KEY_SERVER_PORT = "server.port";
    private static final String KEY_HEARTBEAT_INTERVAL = "heartbeat.interval.seconds";

    private final Path configFile;

    public AgentConfigStore() {
        this(defaultConfigPath());
    }

    public AgentConfigStore(Path configFile) {
        this.configFile = Objects.requireNonNull(configFile, "configFile must not be null");
    }

    public static Path defaultConfigPath() {
        return Path.of(System.getProperty("user.home"), ".lan-device-monitor-pro", "agent.properties");
    }

    /**
     * Loads the saved configuration or initializes a new persistent {@code agentId} on first run.
     */
    public synchronized AgentConfig loadOrCreate() throws IOException {
        Properties props = new Properties();
        boolean needsSave = false;

        if (Files.exists(configFile)) {
            try (InputStream in = Files.newInputStream(configFile)) {
                props.load(in);
            }
        } else {
            needsSave = true;
        }

        String agentId = props.getProperty(KEY_AGENT_ID);
        if (agentId == null || agentId.isBlank()) {
            agentId = UUID.randomUUID().toString();
            needsSave = true;
            log.info("Generated new persistent agentId={} at {}", agentId, configFile);
        } else {
            agentId = agentId.trim();
        }

        String serverHost = props.getProperty(KEY_SERVER_HOST, AppConstants.DEFAULT_SERVER_HOST).trim();
        if (serverHost.isEmpty()) {
            serverHost = AppConstants.DEFAULT_SERVER_HOST;
            needsSave = true;
        }

        int serverPort = parseIntOrDefault(
                props.getProperty(KEY_SERVER_PORT),
                AppConstants.DEFAULT_TCP_PORT,
                1,
                65535
        );
        int heartbeatInterval = parseIntOrDefault(
                props.getProperty(KEY_HEARTBEAT_INTERVAL),
                AppConstants.DEFAULT_HEARTBEAT_INTERVAL_SECONDS,
                1,
                3600
        );

        AgentConfig config = new AgentConfig(agentId, serverHost, serverPort, heartbeatInterval);
        if (needsSave) {
            save(config);
        }
        return config;
    }

    public synchronized void save(AgentConfig config) throws IOException {
        Objects.requireNonNull(config, "config must not be null");
        Path parent = configFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        Properties props = new Properties();
        props.setProperty(KEY_AGENT_ID, config.agentId());
        props.setProperty(KEY_SERVER_HOST, config.serverHost());
        props.setProperty(KEY_SERVER_PORT, String.valueOf(config.serverPort()));
        props.setProperty(KEY_HEARTBEAT_INTERVAL, String.valueOf(config.heartbeatIntervalSeconds()));

        try (OutputStream out = Files.newOutputStream(configFile)) {
            props.store(out, "LAN Device Monitor Pro - Agent Configuration");
        }
    }

    public Path getConfigFile() {
        return configFile;
    }

    private static int parseIntOrDefault(String raw, int defaultVal, int min, int max) {
        if (raw == null || raw.isBlank()) {
            return defaultVal;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            return (parsed >= min && parsed <= max) ? parsed : defaultVal;
        } catch (NumberFormatException ex) {
            return defaultVal;
        }
    }
}
