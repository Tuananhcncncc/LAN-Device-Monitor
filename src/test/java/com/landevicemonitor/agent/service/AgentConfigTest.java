package com.landevicemonitor.agent.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class AgentConfigTest {

    @Test
    void validatesHostPortAndHeartbeatInterval() {
        assertNull(AgentConfig.withDefaults("agent-1").validate());
        assertNotNull(new AgentConfig("  ", "127.0.0.1", 5050, 5).validate());
        assertNotNull(new AgentConfig("agent-1", "   ", 5050, 5).validate());
        assertNotNull(new AgentConfig("agent-1", "127.0.0.1", 0, 5).validate());
        assertNotNull(new AgentConfig("agent-1", "127.0.0.1", 70000, 5).validate());
        assertNotNull(new AgentConfig("agent-1", "127.0.0.1", 5050, 0).validate());
        assertNotNull(new AgentConfig("agent-1", "127.0.0.1", 5050, 3601).validate());
    }
}
