package com.landevicemonitor.server.service;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class ServerSettingsTest {

    @Test
    void validatesDefaultsAndRejectsInvalidPortsOrTimeouts() {
        ServerSettings defaults = ServerSettings.defaults();
        assertNull(defaults.validate());

        ServerSettings badPort = new ServerSettings("0.0.0.0", 70000, 5, 15, 30, 2);
        assertNotNull(badPort.validate());

        ServerSettings badTimeoutEqual = new ServerSettings("0.0.0.0", 5050, 10, 10, 30, 2);
        assertNotNull(badTimeoutEqual.validate());

        ServerSettings badTimeoutSmaller = new ServerSettings("0.0.0.0", 5050, 10, 5, 30, 2);
        assertNotNull(badTimeoutSmaller.validate());

        ServerSettings badHost = new ServerSettings("   ", 5050, 5, 15, 30, 2);
        assertNotNull(badHost.validate());
    }

    @Test
    void roundTripsMapAndFallsBackWhenPersistedMapIsInvalid() {
        ServerSettings custom = new ServerSettings("192.168.1.10", 6060, 5, 20, 45, 3);
        Map<String, String> asMap = custom.toMap();
        assertEquals(custom, ServerSettings.fromMap(asMap));

        Map<String, String> corrupted = Map.of("server.tcp_port", "invalid", "offline.timeout.seconds", "1");
        assertEquals(ServerSettings.defaults(), ServerSettings.fromMap(corrupted));
    }
}
