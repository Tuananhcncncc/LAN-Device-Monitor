package com.landevicemonitor.agent.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class AgentConfigStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void createsStableAgentIdAndPersistsUpdatedTargetSettings() throws Exception {
        Path configFile = tempDir.resolve("agent.properties");
        AgentConfigStore store = new AgentConfigStore(configFile);

        AgentConfig first = store.loadOrCreate();
        assertNotNull(first.agentId());
        assertFalse(first.agentId().isBlank());

        store.save(new AgentConfig(first.agentId(), "192.168.1.50", 6060, 10));

        AgentConfig reloaded = store.loadOrCreate();
        assertEquals(first.agentId(), reloaded.agentId());
        assertEquals("192.168.1.50", reloaded.serverHost());
        assertEquals(6060, reloaded.serverPort());
        assertEquals(10, reloaded.heartbeatIntervalSeconds());
    }
}
