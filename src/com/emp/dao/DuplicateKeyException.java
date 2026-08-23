package com.emp.dao;

/**
 * Raised when the database rejects a write because it would duplicate a unique
 * key, in practice always {@code employee.emp_code}.
 *
 * <p>The service layer checks for duplicates before it writes, but that check
 * and the write are not atomic, so the database constraint remains the real
 * guarantee. This exception is how the DAO reports that the constraint fired,
 * translated from the two very different signals SQLite and MySQL send (see
 * {@link com.emp.db.Dialect#isUniqueViolation}).</p>
 */
public class DuplicateKeyException extends DataAccessException {

    private static final long serialVersionUID = 1L;

    private final String field;
    private final String value;

    public DuplicateKeyException(String field, String value, Throwable cause) {
        super("An employee with " + field + " '" + value + "' already exists.", cause);
        this.field = field;
        this.value = value;
    }

    /** @return the logical field that collided, for example {@code "empCode"}. */
    public String getField() {
        return field;
    }

    /** @return the value that was rejected. */
    public String getValue() {
        return value;
    }
}
