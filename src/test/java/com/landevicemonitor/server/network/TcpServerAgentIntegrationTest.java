package com.landevicemonitor.server.network;

import com.landevicemonitor.agent.network.AgentConnectionStatus;
import com.landevicemonitor.agent.network.AgentNetworkListener;
import com.landevicemonitor.agent.network.AgentTcpClient;
import com.landevicemonitor.common.protocol.ErrorMessage;
import com.landevicemonitor.common.protocol.HeartbeatMessage;
import com.landevicemonitor.common.protocol.ProtocolCodec;
import com.landevicemonitor.common.protocol.RegisterAckMessage;
import com.landevicemonitor.common.protocol.TcpFrameReader;
import com.landevicemonitor.common.util.AppConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TcpServerAgentIntegrationTest {

    private TcpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    void acceptsMultipleConcurrentAgentsAndReplacesDuplicateAgentId() throws Exception {
        int agentCount = 5;
        CountDownLatch allRegistered = new CountDownLatch(agentCount);
        CountDownLatch duplicateReplaced = new CountDownLatch(1);
        AtomicBoolean sawReplacementFlag = new AtomicBoolean(false);

        server = new TcpServer(new ServerNetworkListener() {
            @Override
            public void onAgentRegistered(AgentSessionInfo sessionInfo, boolean replacedPreviousSession) {
                allRegistered.countDown();
                if (replacedPreviousSession) {
                    sawReplacementFlag.set(true);
                    duplicateReplaced.countDown();
                }
            }
        });
        server.start("127.0.0.1", 0);
        assertEquals(ServerRunStatus.RUNNING, server.getStatus());
        int port = server.getBoundPort();
        assertTrue(port > 0);

        List<AgentTcpClient> clients = new ArrayList<>();
        List<CountDownLatch> ackLatches = new ArrayList<>();
        try {
            for (int i = 0; i < agentCount; i++) {
                CountDownLatch ackLatch = new CountDownLatch(1);
                ackLatches.add(ackLatch);
                AgentTcpClient client = new AgentTcpClient("agent-" + i, new AgentNetworkListener() {
                    @Override
                    public void onRegistered(RegisterAckMessage ack) {
                        if (ack.accepted()) {
                            ackLatch.countDown();
                        }
                    }
                });
                clients.add(client);
                client.connect("127.0.0.1", port);
            }

            assertTrue(allRegistered.await(5, TimeUnit.SECONDS), "All 5 agents must register");
            for (CountDownLatch latch : ackLatches) {
                assertTrue(latch.await(5, TimeUnit.SECONDS), "Each agent must receive REGISTER_ACK");
            }
            assertEquals(agentCount, server.getActiveSessionCount());
            assertTrue(server.getActiveSessionSnapshots().stream()
                    .allMatch(s -> "127.0.0.1".equals(s.observedIp())));

            // Connect a duplicate agentId ("agent-0"): must replace previous session cleanly
            CountDownLatch dupAck = new CountDownLatch(1);
            AgentTcpClient duplicateClient = new AgentTcpClient("agent-0", new AgentNetworkListener() {
                @Override
                public void onRegistered(RegisterAckMessage ack) {
                    if (ack.accepted()) {
                        dupAck.countDown();
                    }
                }
            });
            clients.add(duplicateClient);
            duplicateClient.connect("127.0.0.1", port);

            assertTrue(dupAck.await(5, TimeUnit.SECONDS));
            assertTrue(duplicateReplaced.await(5, TimeUnit.SECONDS));
            assertTrue(sawReplacementFlag.get());
            assertEquals(agentCount, server.getActiveSessionCount());
        } finally {
            for (AgentTcpClient client : clients) {
                client.shutdown();
            }
        }
    }

    @Test
    void rejectsHeartbeatBeforeRegisterAndSurvivesOversizedOrMalformedFrames() throws Exception {
        CountDownLatch errorReported = new CountDownLatch(1);
        server = new TcpServer(new ServerNetworkListener() {
            @Override
            public void onConnectionError(String observedIp, String code, String message) {
                errorReported.countDown();
            }
        });
        server.start("127.0.0.1", 0);
        int port = server.getBoundPort();

        // Client 1 sends HEARTBEAT without REGISTER -> receives ERROR and is closed
        try (Socket raw = new Socket("127.0.0.1", port)) {
            OutputStream out = raw.getOutputStream();
            out.write(ProtocolCodec.encodeFrame(
                    new HeartbeatMessage("unregistered", Instant.now(), 10.0, 100L, 200L, 50.0)));
            out.flush();

            TcpFrameReader reader = new TcpFrameReader(raw.getInputStream());
            ErrorMessage err = assertInstanceOf(ErrorMessage.class, reader.readMessage());
            assertEquals("SESSION_NOT_REGISTERED", err.code());
        }

        // Client 2 sends oversized (>16 KB) frame -> server closes session without crashing
        try (Socket raw = new Socket("127.0.0.1", port)) {
            OutputStream out = raw.getOutputStream();
            byte[] huge = ("{\"type\":\"REGISTER\",\"data\":\"" + "x".repeat(AppConstants.MAX_FRAME_BYTES) + "\"}\n")
                    .getBytes(StandardCharsets.UTF_8);
            out.write(huge);
            out.flush();
            assertTrue(errorReported.await(5, TimeUnit.SECONDS));
        }

        // Server remains healthy and accepts a normal agent afterwards
        CountDownLatch normalConnected = new CountDownLatch(1);
        AgentTcpClient healthy = new AgentTcpClient("healthy-agent", new AgentNetworkListener() {
            @Override
            public void onStatusChanged(AgentConnectionStatus status, String detail) {
                if (status == AgentConnectionStatus.CONNECTED) {
                    normalConnected.countDown();
                }
            }
        });
        try {
            healthy.connect("127.0.0.1", port);
            assertTrue(normalConnected.await(5, TimeUnit.SECONDS));
            assertEquals(1, server.getActiveSessionCount());
        } finally {
            healthy.shutdown();
        }
    }
}
