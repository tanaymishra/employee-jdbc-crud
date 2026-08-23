package com.emp.service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Raised when an employee record fails business validation.
 *
 * <p>Carries a field-keyed map (for example {@code "email" -> "Email looks
 * invalid."}) rather than a single string, so the console can list every
 * problem in one pass. Telling a user about one mistake at a time, making them
 * resubmit, and then telling them about the next is the single most annoying
 * thing a form can do.</p>
 *
 * <p>Checked on purpose: every caller has to decide how to surface the
 * problem, and "invalid input" is a perfectly ordinary outcome rather than a
 * bug.</p>
 */
public class ValidationException extends Exception {

    private static final long serialVersionUID = 1L;

    private final Map<String, String> errors;

    public ValidationException(Map<String, String> errors) {
        super(buildMessage(errors));
        this.errors = Collections.unmodifiableMap(new LinkedHashMap<String, String>(errors));
    }

    public ValidationException(String field, String message) {
        this(single(field, message));
    }

    /** @return field name to message, in the order the fields are entered. */
    public Map<String, String> getErrors() {
        return errors;
    }

    /** @return how many separate problems were found. */
    public int getErrorCount() {
        return errors.size();
    }

    private static Map<String, String> single(String field, String message) {
        Map<String, String> map = new LinkedHashMap<String, String>();
        map.put(field, message);
        return map;
    }

    private static String buildMessage(Map<String, String> errors) {
        StringBuilder sb = new StringBuilder();
        for (String message : errors.values()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(message);
        }
        return sb.length() == 0 ? "Invalid employee record." : sb.toString();
    }
}
