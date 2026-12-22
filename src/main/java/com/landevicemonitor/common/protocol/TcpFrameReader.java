package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.util.AppConstants;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Accumulates TCP stream bytes into UTF-8 newline-delimited frames, safely handling
 * split reads, coalesced frames, and strict maximum frame size enforcement.
 */
public final class TcpFrameReader {

    private final InputStream input;
    private final int maxFrameBytes;
    private final byte[] readBuffer = new byte[4096];
    private final ByteArrayOutputStream lineBuffer = new ByteArrayOutputStream(512);
    private int bufferPos = 0;
    private int bufferLimit = 0;

    public TcpFrameReader(InputStream input) {
        this(input, AppConstants.MAX_FRAME_BYTES);
    }

    public TcpFrameReader(InputStream input, int maxFrameBytes) {
        this.input = Objects.requireNonNull(input, "input must not be null");
        if (maxFrameBytes <= 0) {
            throw new IllegalArgumentException("maxFrameBytes must be positive");
        }
        this.maxFrameBytes = maxFrameBytes;
    }

    /**
     * Reads the next LF-terminated UTF-8 frame.
     *
     * @return the decoded line (without LF or optional preceding CR), or {@code null} on clean EOF
     * @throws ProtocolException if a frame exceeds {@code maxFrameBytes} or EOF occurs mid-frame
     * @throws IOException       on underlying I/O failure or socket timeout
     */
    public String readLine() throws IOException, ProtocolException {
        lineBuffer.reset();

        while (true) {
            if (bufferPos >= bufferLimit) {
                int read = input.read(readBuffer);
                if (read == -1) {
                    if (lineBuffer.size() == 0) {
                        return null;
                    }
                    throw new ProtocolException(
                            "TRUNCATED_FRAME",
                            "Stream ended unexpectedly mid-frame (" + lineBuffer.size() + " trailing bytes)"
                    );
                }
                bufferPos = 0;
                bufferLimit = read;
            }

            int newlineIdx = -1;
            for (int i = bufferPos; i < bufferLimit; i++) {
                if (readBuffer[i] == (byte) '\n') {
                    newlineIdx = i;
                    break;
                }
            }

            if (newlineIdx >= 0) {
                int chunkLength = newlineIdx - bufferPos;
                // Count the terminating '\n' byte against maxFrameBytes
                if (lineBuffer.size() + chunkLength + 1 > maxFrameBytes) {
                    throw new ProtocolException(
                            "FRAME_TOO_LARGE",
                            "Incoming frame exceeds limit of " + maxFrameBytes + " bytes"
                    );
                }
                if (chunkLength > 0) {
                    lineBuffer.write(readBuffer, bufferPos, chunkLength);
                }
                bufferPos = newlineIdx + 1;

                byte[] raw = lineBuffer.toByteArray();
                int end = raw.length;
                if (end > 0 && raw[end - 1] == (byte) '\r') {
                    end--;
                }
                return new String(raw, 0, end, StandardCharsets.UTF_8);
            }

            int chunkLength = bufferLimit - bufferPos;
            if (lineBuffer.size() + chunkLength >= maxFrameBytes) {
                throw new ProtocolException(
                        "FRAME_TOO_LARGE",
                        "Incoming frame exceeds limit of " + maxFrameBytes + " bytes"
                );
            }
            lineBuffer.write(readBuffer, bufferPos, chunkLength);
            bufferPos = bufferLimit;
        }
    }

    /**
     * Convenience method reading a frame and decoding it via {@link ProtocolCodec}.
     *
     * @return decoded message, or {@code null} on clean EOF
     */
    public ProtocolMessage readMessage() throws IOException, ProtocolException {
        String line = readLine();
        if (line == null) {
            return null;
        }
        return ProtocolCodec.decodeLine(line);
    }

    /**
     * Reads a frame and throws {@link EOFException} if EOF is reached before any message arrives.
     */
    public ProtocolMessage readRequiredMessage() throws IOException, ProtocolException {
        ProtocolMessage msg = readMessage();
        if (msg == null) {
            throw new EOFException("Connection closed before receiving expected protocol frame");
        }
        return msg;
    }
}
