package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.util.AppConstants;
import com.landevicemonitor.common.util.NetworkUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Validates protocol versions, required fields, and metric bounds.
 */
public final class ProtocolValidator {

    private static final Logger log = LoggerFactory.getLogger(ProtocolValidator.class);

    private static final int MAX_AGENT_ID_LEN = 128;
    private static final int MAX_TEXT_LEN = 255;

    private ProtocolValidator() {
    }

    /**
     * Validates a decoded {@link ProtocolMessage} and sanitizes out-of-range heartbeat metrics
     * according to Section 7.4 of the specification.
     *
     * @return the validated message (potentially with invalid metric fields nulled out)
     */
    public static ProtocolMessage validateAndSanitize(ProtocolMessage message) throws ProtocolException {
        if (message == null) {
            throw new ProtocolException("INVALID_MESSAGE", "Message must not be null");
        }
        if (message.type() == null) {
            throw new ProtocolException("INVALID_MESSAGE", "Missing message type");
        }
        if (message.protocolVersion() != AppConstants.PROTOCOL_VERSION) {
            throw new ProtocolException(
                    "UNSUPPORTED_PROTOCOL_VERSION",
                    "Unsupported protocolVersion: " + message.protocolVersion()
            );
        }

        return switch (message) {
            case RegisterMessage reg -> validateAndSanitizeRegister(reg);
            case RegisterAckMessage ack -> {
                validateRegisterAck(ack);
                yield ack;
            }
            case HeartbeatMessage hb -> validateAndSanitizeHeartbeat(hb);
            case ErrorMessage err -> {
                validateError(err);
                yield err;
            }
            case ServerPingMessage ping -> ping;
            case ChatMessagePacket chat -> {
                validateChatMessage(chat);
                yield chat;
            }
            case ChatHistoryRequestMessage req -> {
                validateChatHistoryRequest(req);
                yield req;
            }
            case ChatHistoryMessage history -> {
                validateChatHistory(history);
                yield history;
            }
            case ChatMessageAckMessage ack -> {
                validateChatMessageAck(ack);
                yield ack;
            }
            case ResourceAlertMessage alert -> {
                validateResourceAlert(alert);
                yield alert;
            }
        };
    }

    private static RegisterMessage validateAndSanitizeRegister(RegisterMessage reg) throws ProtocolException {
        requireNonBlank(reg.agentId(), "agentId", MAX_AGENT_ID_LEN);
        requireNonBlank(reg.hostname(), "hostname", MAX_TEXT_LEN);
        if (reg.os() != null && reg.os().length() > MAX_TEXT_LEN) {
            throw new ProtocolException("INVALID_MESSAGE", "os exceeds max length");
        }
        if (reg.agentVersion() != null && reg.agentVersion().length() > 64) {
            throw new ProtocolException("INVALID_MESSAGE", "agentVersion exceeds max length");
        }
        String sanitizedIp = sanitizeOptionalLocalIp(reg.localIp(), reg.agentId());
        return new RegisterMessage(
                reg.type(),
                reg.protocolVersion(),
                reg.agentId(),
                reg.hostname(),
                reg.os(),
                reg.agentVersion(),
                reg.agentTime(),
                sanitizedIp
        );
    }

    private static void validateRegisterAck(RegisterAckMessage ack) throws ProtocolException {
        if (ack.message() != null && ack.message().length() > MAX_TEXT_LEN) {
            throw new ProtocolException("INVALID_MESSAGE", "message exceeds max length");
        }
    }

    private static HeartbeatMessage validateAndSanitizeHeartbeat(HeartbeatMessage hb) throws ProtocolException {
        requireNonBlank(hb.agentId(), "agentId", MAX_AGENT_ID_LEN);

        Double cpu = hb.cpuPercent();
        if (cpu != null && (!Double.isFinite(cpu) || cpu < 0.0 || cpu > 100.0)) {
            log.warn("Discarding invalid cpuPercent={} from agent {}", cpu, hb.agentId());
            cpu = null;
        }

        Long ramTotal = hb.ramTotalBytes();
        Long ramUsed = hb.ramUsedBytes();
        Double ramPercent = hb.ramPercent();

        if (ramTotal != null && ramTotal <= 0L) {
            log.warn("Discarding invalid ramTotalBytes={} from agent {}", ramTotal, hb.agentId());
            ramTotal = null;
            ramUsed = null;
            ramPercent = null;
        }
        if (ramUsed != null && (ramUsed < 0L || (ramTotal != null && ramUsed > ramTotal))) {
            log.warn("Discarding invalid ramUsedBytes={} (total={}) from agent {}",
                    ramUsed, ramTotal, hb.agentId());
            ramUsed = null;
        }
        if (ramPercent != null && (!Double.isFinite(ramPercent) || ramPercent < 0.0 || ramPercent > 100.0)) {
            log.warn("Discarding invalid ramPercent={} from agent {}", ramPercent, hb.agentId());
            ramPercent = null;
        }

        String sanitizedIp = sanitizeOptionalLocalIp(hb.localIp(), hb.agentId());
        return new HeartbeatMessage(
                hb.type(),
                hb.protocolVersion(),
                hb.agentId(),
                hb.agentTime(),
                cpu,
                ramUsed,
                ramTotal,
                ramPercent,
                sanitizedIp
        );
    }

    private static String sanitizeOptionalLocalIp(String localIp, String agentId) throws ProtocolException {
        if (localIp == null || localIp.isBlank()) {
            return null;
        }
        String trimmed = localIp.trim();
        if (trimmed.length() > 64) {
            throw new ProtocolException("INVALID_MESSAGE", "localIp exceeds max length");
        }
        if (!NetworkUtils.isValidSelectableIpv4(trimmed)) {
            log.warn("Discarding invalid or non-routable localIp={} from agent {}", trimmed, agentId);
            return null;
        }
        return trimmed;
    }

    private static void validateError(ErrorMessage err) throws ProtocolException {
        requireNonBlank(err.code(), "code", 64);
    }

    private static void validateChatMessage(ChatMessagePacket chat) throws ProtocolException {
        requireNonBlank(chat.messageId(), "messageId", MAX_AGENT_ID_LEN);
        requireNonBlank(chat.agentId(), "agentId", MAX_AGENT_ID_LEN);
        if (chat.sender() == null) {
            throw new ProtocolException("INVALID_MESSAGE", "Missing required field: sender");
        }
        requireNonBlank(chat.content(), "content", AppConstants.MAX_CHAT_CONTENT_LENGTH);
        if (chat.timestamp() == null) {
            throw new ProtocolException("INVALID_MESSAGE", "Missing required field: timestamp");
        }
    }

    private static void validateChatHistoryRequest(ChatHistoryRequestMessage req) throws ProtocolException {
        requireNonBlank(req.agentId(), "agentId", MAX_AGENT_ID_LEN);
    }

    private static void validateChatHistory(ChatHistoryMessage history) throws ProtocolException {
        requireNonBlank(history.agentId(), "agentId", MAX_AGENT_ID_LEN);
        for (ChatMessage msg : history.messages()) {
            if (msg == null) {
                throw new ProtocolException("INVALID_MESSAGE", "Chat history item must not be null");
            }
            requireNonBlank(msg.messageId(), "messageId", MAX_AGENT_ID_LEN);
            requireNonBlank(msg.agentId(), "agentId", MAX_AGENT_ID_LEN);
            if (!history.agentId().equals(msg.agentId())) {
                throw new ProtocolException("AGENT_ID_MISMATCH", "History item agentId does not match container agentId");
            }
            if (msg.sender() == null || msg.timestamp() == null) {
                throw new ProtocolException("INVALID_MESSAGE", "Chat history item missing sender or timestamp");
            }
            requireNonBlank(msg.content(), "content", AppConstants.MAX_CHAT_CONTENT_LENGTH);
        }
    }

    private static void validateChatMessageAck(ChatMessageAckMessage ack) throws ProtocolException {
        requireNonBlank(ack.messageId(), "messageId", MAX_AGENT_ID_LEN);
        requireNonBlank(ack.agentId(), "agentId", MAX_AGENT_ID_LEN);
        if (ack.deliveryStatus() == null || ack.ackTime() == null) {
            throw new ProtocolException("INVALID_MESSAGE", "Chat ACK missing deliveryStatus or ackTime");
        }
    }

    private static void validateResourceAlert(ResourceAlertMessage alert) throws ProtocolException {
        requireNonBlank(alert.alertId(), "alertId", MAX_AGENT_ID_LEN);
        requireNonBlank(alert.agentId(), "agentId", MAX_AGENT_ID_LEN);
        if (alert.resourceType() == null || alert.triggeredAt() == null) {
            throw new ProtocolException("INVALID_MESSAGE", "Resource alert missing resourceType or triggeredAt");
        }
        if (!Double.isFinite(alert.currentValue()) || alert.currentValue() < 0.0 || alert.currentValue() > 100.0) {
            throw new ProtocolException("INVALID_MESSAGE", "Resource alert currentValue out of bounds");
        }
        if (!Double.isFinite(alert.thresholdValue()) || alert.thresholdValue() <= 0.0 || alert.thresholdValue() > 100.0) {
            throw new ProtocolException("INVALID_MESSAGE", "Resource alert thresholdValue out of bounds");
        }
        if (alert.consecutiveSamples() < 1) {
            throw new ProtocolException("INVALID_MESSAGE", "Resource alert consecutiveSamples must be >= 1");
        }
        if (alert.message() != null && alert.message().length() > MAX_TEXT_LEN) {
            throw new ProtocolException("INVALID_MESSAGE", "Resource alert message exceeds max length");
        }
    }

    private static void requireNonBlank(String value, String fieldName, int maxLength) throws ProtocolException {
        if (value == null || value.isBlank()) {
            throw new ProtocolException("INVALID_MESSAGE", "Missing required field: " + fieldName);
        }
        if (value.length() > maxLength) {
            throw new ProtocolException("INVALID_MESSAGE", "Field exceeds max length: " + fieldName);
        }
    }
}
