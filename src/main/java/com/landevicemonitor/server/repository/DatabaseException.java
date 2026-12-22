package com.landevicemonitor.server.repository;

/**
 * Unchecked wrapper for SQLite persistence failures so callers can log and surface DB errors explicitly.
 */
public class DatabaseException extends RuntimeException {

    public DatabaseException(String message, Throwable cause) {
        super(message, cause);
    }

    public DatabaseException(String message) {
        super(message);
    }
}
