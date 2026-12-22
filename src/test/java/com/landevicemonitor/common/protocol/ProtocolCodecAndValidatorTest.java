package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.common.model.ResourceAlert;
import com.landevicemonitor.common.model.ResourceType;
import com.landevicemonitor.common.util.AppConstants;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolCodecAndValidatorTest {

    @Test
    void roundTripRegisterAndAckMessages() throws Exception {
        Instant now = Instant.parse("2026-11-30T10:00:00Z");
        RegisterMessage register = new RegisterMessage("agent-1", "PC-LAB-01", "Windows 11", "1.0.0", now);

        byte[] encoded = ProtocolCodec.encodeFrame(register);
        assertEquals((byte) '\n', encoded[encoded.length - 1]);

        String line = new String(encoded, 0, encoded.length - 1, StandardCharsets.UTF_8);
        ProtocolMessage decoded = ProtocolCodec.decodeLine(line);
        RegisterMessage regDecoded = assertInstanceOf(RegisterMessage.class, decoded);
        assertEquals("agent-1", regDecoded.agentId());
        assertEquals("PC-LAB-01", regDecoded.hostname());
        assertEquals(now, regDecoded.agentTime());

        RegisterAckMessage ack = new RegisterAckMessage(true, now, "Registered");
        byte[] ackBytes = ProtocolCodec.encodeFrame(ack);
        ProtocolMessage ackDecoded = ProtocolCodec.decodeLine(
                new String(ackBytes, 0, ackBytes.length - 1, StandardCharsets.UTF_8));
        RegisterAckMessage typedAck = assertInstanceOf(RegisterAckMessage.class, ackDecoded);
        assertTrue(typedAck.accepted());
        assertEquals("Registered", typedAck.message());
    }

    @Test
    void sanitizesInvalidMetricsWhileKeepingHeartbeatValid() throws Exception {
        String raw = "{\"type\":\"HEARTBEAT\",\"protocolVersion\":1,\"agentId\":\"a-1\","
                + "\"agentTime\":\"2026-11-30T10:00:05Z\",\"cpuPercent\":145.0,"
                + "\"ramUsedBytes\":9000,\"ramTotalBytes\":8000,\"ramPercent\":-5.0}";

        ProtocolMessage decoded = ProtocolCodec.decodeLine(raw);
        HeartbeatMessage hb = assertInstanceOf(HeartbeatMessage.class, decoded);
        assertEquals("a-1", hb.agentId());
        assertNull(hb.cpuPercent());
        assertNull(hb.ramUsedBytes());
        assertEquals(8000L, hb.ramTotalBytes());
        assertNull(hb.ramPercent());
    }

    @Test
    void rejectsInvalidJsonUnsupportedVersionAndMissingFields() {
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decodeLine("{not-json"));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decodeLine(
                "{\"type\":\"UNKNOWN_TYPE\",\"protocolVersion\":1}"));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decodeLine(
                "{\"type\":\"REGISTER\",\"protocolVersion\":99,\"agentId\":\"a\",\"hostname\":\"h\"}"));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decodeLine(
                "{\"type\":\"REGISTER\",\"protocolVersion\":1,\"agentId\":\"   \",\"hostname\":\"h\"}"));
    }

    @Test
    void rejectsEncodingFrameOver16KbLimit() {
        String hugeHostname = "x".repeat(AppConstants.MAX_FRAME_BYTES);
        RegisterMessage oversized = new RegisterMessage("a-1", hugeHostname, "Windows", "1.0.0", Instant.now());
        ProtocolException ex = assertThrows(ProtocolException.class, () -> ProtocolCodec.encodeFrame(oversized));
        assertEquals("INVALID_MESSAGE", ex.getCode());
    }

    @Test
    void roundTripHeartbeatWithValidAndNullMetricsMatchesProtocolSchema() throws Exception {
        Instant now = Instant.parse("2026-12-01T04:00:00Z");
        HeartbeatMessage withMetrics = new HeartbeatMessage(
                "agent-m1", now, 18.4, 8589934592L, 17179869184L, 50.0);

        byte[] encoded = ProtocolCodec.encodeFrame(withMetrics);
        String json = new String(encoded, 0, encoded.length - 1, StandardCharsets.UTF_8);
        assertTrue(json.contains("\"type\":\"HEARTBEAT\""));
        assertTrue(json.contains("\"protocolVersion\":1"));
        assertTrue(json.contains("\"cpuPercent\":18.4"));
        assertTrue(json.contains("\"ramPercent\":50.0"));

        HeartbeatMessage decoded = assertInstanceOf(HeartbeatMessage.class, ProtocolCodec.decodeLine(json));
        assertEquals(18.4, decoded.cpuPercent());
        assertEquals(8589934592L, decoded.ramUsedBytes());
        assertEquals(17179869184L, decoded.ramTotalBytes());
        assertEquals(50.0, decoded.ramPercent());

        HeartbeatMessage withoutMetrics = new HeartbeatMessage("agent-m2", now, null, null, null, null);
        byte[] nullEncoded = ProtocolCodec.encodeFrame(withoutMetrics);
        String nullJson = new String(nullEncoded, 0, nullEncoded.length - 1, StandardCharsets.UTF_8);
        HeartbeatMessage nullDecoded = assertInstanceOf(HeartbeatMessage.class, ProtocolCodec.decodeLine(nullJson));
        assertNull(nullDecoded.cpuPercent());
        assertNull(nullDecoded.ramUsedBytes());
        assertNull(nullDecoded.ramTotalBytes());
        assertNull(nullDecoded.ramPercent());
    }

    @Test
    void roundTripChatAndResourceAlertProtocolFrames() throws Exception {
        Instant now = Instant.parse("2026-12-22T09:30:00Z");

        ChatMessagePacket chat = new ChatMessagePacket(
                "msg-vn-1", "agent-vn", ChatSender.AGENT,
                "Xin chào Server — kiểm tra tiếng Việt có dấu\nDòng thứ hai", now);
        byte[] chatBytes = ProtocolCodec.encodeFrame(chat);
        String chatJson = new String(chatBytes, 0, chatBytes.length - 1, StandardCharsets.UTF_8);
        ChatMessagePacket chatDecoded = assertInstanceOf(ChatMessagePacket.class, ProtocolCodec.decodeLine(chatJson));
        assertEquals("msg-vn-1", chatDecoded.messageId());
        assertEquals(ChatSender.AGENT, chatDecoded.sender());
        assertEquals(chat.content(), chatDecoded.content());

        ChatHistoryRequestMessage req = new ChatHistoryRequestMessage("agent-vn", now);
        byte[] reqBytes = ProtocolCodec.encodeFrame(req);
        ChatHistoryRequestMessage reqDecoded = assertInstanceOf(ChatHistoryRequestMessage.class,
                ProtocolCodec.decodeLine(new String(reqBytes, 0, reqBytes.length - 1, StandardCharsets.UTF_8)));
        assertEquals("agent-vn", reqDecoded.agentId());

        ChatHistoryMessage hist = new ChatHistoryMessage("agent-vn", List.of(
                new ChatMessage("m1", "agent-vn", ChatSender.SERVER, "Chào bạn", now, ChatDeliveryStatus.DELIVERED)
        ), true);
        byte[] histBytes = ProtocolCodec.encodeFrame(hist);
        ChatHistoryMessage histDecoded = assertInstanceOf(ChatHistoryMessage.class,
                ProtocolCodec.decodeLine(new String(histBytes, 0, histBytes.length - 1, StandardCharsets.UTF_8)));
        assertEquals(1, histDecoded.messages().size());
        assertEquals("Chào bạn", histDecoded.messages().get(0).content());

        ChatMessageAckMessage ack = new ChatMessageAckMessage(
                "msg-vn-1", "agent-vn", ChatDeliveryStatus.SAVED_AT_SERVER, now, "Saved");
        byte[] ackBytes = ProtocolCodec.encodeFrame(ack);
        ChatMessageAckMessage ackDecoded = assertInstanceOf(ChatMessageAckMessage.class,
                ProtocolCodec.decodeLine(new String(ackBytes, 0, ackBytes.length - 1, StandardCharsets.UTF_8)));
        assertEquals(ChatDeliveryStatus.SAVED_AT_SERVER, ackDecoded.deliveryStatus());

        ResourceAlertMessage alert = new ResourceAlertMessage(new ResourceAlert(
                "alert-1", "agent-vn", ResourceType.CPU, 48.4, 40.0, 3, now,
                "Cảnh báo: CPU đang sử dụng 48.4%, vượt ngưỡng cho phép 40%."
        ));
        byte[] alertBytes = ProtocolCodec.encodeFrame(alert);
        ResourceAlertMessage alertDecoded = assertInstanceOf(ResourceAlertMessage.class,
                ProtocolCodec.decodeLine(new String(alertBytes, 0, alertBytes.length - 1, StandardCharsets.UTF_8)));
        assertEquals(ResourceType.CPU, alertDecoded.resourceType());
        assertEquals(48.4, alertDecoded.currentValue());

        // Reject blank chat content
        assertThrows(ProtocolException.class, () -> ProtocolCodec.encodeFrame(
                new ChatMessagePacket("m-bad", "agent-vn", ChatSender.SERVER, "   ", now)));
    }
}
