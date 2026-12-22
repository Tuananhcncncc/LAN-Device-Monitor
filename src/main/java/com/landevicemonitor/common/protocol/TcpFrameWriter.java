package com.landevicemonitor.common.protocol;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

/**
 * Thread-safe helper for writing length-bounded UTF-8 JSON frames over a TCP stream.
 */
public final class TcpFrameWriter {

    private final OutputStream output;
    private final Object writeLock = new Object();

    public TcpFrameWriter(OutputStream output) {
        this.output = Objects.requireNonNull(output, "output must not be null");
    }

    /**
     * Encodes, validates, and flushes one {@link ProtocolMessage} frame atomically.
     */
    public void writeMessage(ProtocolMessage message) throws IOException, ProtocolException {
        byte[] frameBytes = ProtocolCodec.encodeFrame(message);
        synchronized (writeLock) {
            output.write(frameBytes);
            output.flush();
        }
    }
}
