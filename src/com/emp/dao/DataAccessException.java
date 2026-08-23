package com.emp.dao;

/**
 * Thrown when the storage layer cannot read or write employee records.
 *
 * <p>Unchecked on purpose. A dead database connection or a broken driver is not
 * something the calling code can recover from statement by statement, so it
 * travels up to the single handler in {@code ConsoleApp} that reports it. This
 * also keeps {@link java.sql.SQLException} - a checked exception full of
 * vendor-specific detail - from leaking into the service and UI layers.</p>
 */
public class DataAccessException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DataAccessException(String message) {
        super(message);
    }

    public DataAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
