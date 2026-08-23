package com.emp.model;

/**
 * The departments an employee can belong to.
 *
 * <p>Stored in the database as the enum <em>name</em> (for example
 * {@code "ENGINEERING"}) rather than an ordinal. Names survive re-ordering of
 * the constants; ordinals do not, and a re-ordered ordinal silently corrupts
 * every row that was written before the change.</p>
 */
public enum Department {

    ENGINEERING("Engineering"),
    SALES("Sales"),
    MARKETING("Marketing"),
    FINANCE("Finance"),
    HR("Human Resources"),
    OPERATIONS("Operations"),
    SUPPORT("Customer Support");

    private final String label;

    Department(String label) {
        this.label = label;
    }

    /** @return the human readable name shown in the console. */
    public String label() {
        return label;
    }

    /**
     * Parses user input leniently.
     *
     * <p>Accepts the constant name, the label, and anything that differs only by
     * case, spaces, hyphens or underscores. Returns {@code null} when nothing
     * matches so callers can turn that into a validation message.</p>
     *
     * @param text raw user input, may be {@code null}
     * @return the matching department, or {@code null}
     */
    public static Department parse(String text) {
        if (text == null) {
            return null;
        }
        String key = normalise(text);
        if (key.isEmpty()) {
            return null;
        }
        for (Department d : values()) {
            if (normalise(d.name()).equals(key) || normalise(d.label).equals(key)) {
                return d;
            }
        }
        return null;
    }

    private static String normalise(String text) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                sb.append(Character.toUpperCase(ch));
            }
        }
        return sb.toString();
    }

    /** @return the constant names joined by ", ", for help text. */
    public static String names() {
        StringBuilder sb = new StringBuilder();
        for (Department d : values()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(d.name());
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return label;
    }
}
