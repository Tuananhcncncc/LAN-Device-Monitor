package com.landevicemonitor.common.protocol;

/**
 * Checked exception raised when a TCP frame violates framing, JSON, or schema rules.
 */
public class ProtocolException extends Exception {

    private final String code;

    public ProtocolException(String code, String message) {
        super(message);
        this.code = code;
    }

    public ProtocolException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
