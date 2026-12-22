package com.landevicemonitor.common.protocol;

import com.landevicemonitor.common.util.AppConstants;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TcpFrameReaderTest {

    @Test
    void handlesSplitSingleByteReadsAcrossMessageBoundaries() throws Exception {
        byte[] frame1 = ProtocolCodec.encodeFrame(
                new RegisterMessage("agent-split", "Máy-Trạm-01", "Windows 11", "1.0.0", Instant.now()));
        byte[] frame2 = ProtocolCodec.encodeFrame(
                new HeartbeatMessage("agent-split", Instant.now(), 25.5, 4096L, 8192L, 50.0));

        byte[] combined = concat(frame1, frame2);
        InputStream oneByteAtATime = new InputStream() {
            private int idx = 0;

            @Override
            public int read() {
                return idx < combined.length ? (combined[idx++] & 0xFF) : -1;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (idx >= combined.length) {
                    return -1;
                }
                b[off] = combined[idx++];
                return 1;
            }
        };

        TcpFrameReader reader = new TcpFrameReader(oneByteAtATime);
        RegisterMessage msg1 = assertInstanceOf(RegisterMessage.class, reader.readMessage());
        assertEquals("Máy-Trạm-01", msg1.hostname());

        HeartbeatMessage msg2 = assertInstanceOf(HeartbeatMessage.class, reader.readMessage());
        assertEquals(25.5, msg2.cpuPercent());

        assertNull(reader.readMessage());
    }

    @Test
    void handlesCoalescedFramesWithCrLfAndCleanEof() throws Exception {
        String frame1 = "{\"type\":\"ERROR\",\"protocolVersion\":1,\"code\":\"E1\",\"message\":\"First\"}\r\n";
        String frame2 = "{\"type\":\"ERROR\",\"protocolVersion\":1,\"code\":\"E2\",\"message\":\"Second\"}\n";
        ByteArrayInputStream in = new ByteArrayInputStream((frame1 + frame2).getBytes(StandardCharsets.UTF_8));

        TcpFrameReader reader = new TcpFrameReader(in);
        ErrorMessage m1 = assertInstanceOf(ErrorMessage.class, reader.readMessage());
        ErrorMessage m2 = assertInstanceOf(ErrorMessage.class, reader.readMessage());
        assertEquals("E1", m1.code());
        assertEquals("E2", m2.code());
        assertNull(reader.readMessage());
    }

    @Test
    void rejectsOversizedFrameExceeding16Kb() {
        byte[] oversized = new byte[AppConstants.MAX_FRAME_BYTES + 10];
        Arrays.fill(oversized, (byte) 'a');
        oversized[oversized.length - 1] = (byte) '\n';

        TcpFrameReader reader = new TcpFrameReader(new ByteArrayInputStream(oversized));
        ProtocolException ex = assertThrows(ProtocolException.class, reader::readLine);
        assertEquals("FRAME_TOO_LARGE", ex.getCode());
    }

    @Test
    void rejectsTruncatedFrameOnUnexpectedEof() {
        byte[] truncated = "{\"type\":\"REGISTER\"".getBytes(StandardCharsets.UTF_8);
        TcpFrameReader reader = new TcpFrameReader(new ByteArrayInputStream(truncated));
        ProtocolException ex = assertThrows(ProtocolException.class, reader::readLine);
        assertEquals("TRUNCATED_FRAME", ex.getCode());
    }

    private static byte[] concat(byte[] a, byte[] b) throws IOException {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
