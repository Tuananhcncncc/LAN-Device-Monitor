package com.landevicemonitor.common.protocol;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.landevicemonitor.common.util.AppConstants;

import java.nio.charset.StandardCharsets;

/**
 * Thread-safe Jackson codec for newline-delimited UTF-8 JSON protocol frames.
 */
public final class ProtocolCodec {

    private static final ObjectMapper MAPPER = createObjectMapper();

    private ProtocolCodec() {
    }

    private static ObjectMapper createObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        return mapper;
    }

    /**
     * Serializes and validates a {@link ProtocolMessage} into a UTF-8 JSON frame ending with {@code '\n'}.
     */
    public static byte[] encodeFrame(ProtocolMessage message) throws ProtocolException {
        ProtocolMessage validated = ProtocolValidator.validateAndSanitize(message);
        try {
            String json = MAPPER.writeValueAsString(validated);
            byte[] frameBytes = (json + "\n").getBytes(StandardCharsets.UTF_8);
            if (frameBytes.length > AppConstants.MAX_FRAME_BYTES) {
                throw new ProtocolException(
                        "FRAME_TOO_LARGE",
                        "Encoded frame size (" + frameBytes.length + " bytes) exceeds limit of "
                                + AppConstants.MAX_FRAME_BYTES + " bytes"
                );
            }
            return frameBytes;
        } catch (JsonProcessingException ex) {
            throw new ProtocolException("ENCODING_ERROR", "Failed to serialize message", ex);
        }
    }

    /**
     * Decodes and validates a single JSON line (without trailing newline).
     */
    public static ProtocolMessage decodeLine(String jsonLine) throws ProtocolException {
        if (jsonLine == null || jsonLine.isBlank()) {
            throw new ProtocolException("INVALID_MESSAGE", "Empty JSON frame");
        }
        try {
            JsonNode tree = MAPPER.readTree(jsonLine);
            if (tree == null || !tree.isObject()) {
                throw new ProtocolException("INVALID_JSON", "Frame must be a JSON object");
            }
            JsonNode typeNode = tree.get("type");
            if (typeNode == null || !typeNode.isTextual() || typeNode.asText().isBlank()) {
                throw new ProtocolException("INVALID_MESSAGE", "Missing or invalid message type");
            }
            JsonNode versionNode = tree.get("protocolVersion");
            if (versionNode == null || !versionNode.isIntegralNumber()) {
                throw new ProtocolException("INVALID_MESSAGE", "Missing or invalid protocolVersion");
            }
            ProtocolMessage decoded = MAPPER.treeToValue(tree, ProtocolMessage.class);
            return ProtocolValidator.validateAndSanitize(decoded);
        } catch (ProtocolException ex) {
            throw ex;
        } catch (JsonProcessingException ex) {
            throw new ProtocolException("INVALID_JSON", "Malformed or unsupported JSON frame: " + ex.getOriginalMessage(), ex);
        }
    }
}
