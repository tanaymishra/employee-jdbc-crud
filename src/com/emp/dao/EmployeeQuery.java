package com.emp.dao;

import com.emp.model.Department;

/**
 * An immutable set of search filters.
 *
 * <p>Every filter is optional; an empty query matches every row. The DAO turns
 * this into a {@code WHERE} clause built from {@code ?} placeholders only - the
 * filter <em>values</em> never touch the SQL string, so a keyword of
 * {@code "'; DROP TABLE employee; --"} is searched for literally instead of
 * being executed.</p>
 */
public final class EmployeeQuery {

    private final String keyword;
    private final Department department;
    private final Double minSalary;
    private final Double maxSalary;
    private final Boolean activeOnly;

    private EmployeeQuery(Builder b) {
        this.keyword = b.keyword;
        this.department = b.department;
        this.minSalary = b.minSalary;
        this.maxSalary = b.maxSalary;
        this.activeOnly = b.activeOnly;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** @return a query with no filters, matching every employee. */
    public static EmployeeQuery all() {
        return builder().build();
    }

    /** @return free text matched against code, name, email and designation; may be {@code null}. */
    public String getKeyword() {
        return keyword;
    }

    /** @return the department filter, or {@code null} for any department. */
    public Department getDepartment() {
        return department;
    }

    /** @return the inclusive lower salary bound, or {@code null}. */
    public Double getMinSalary() {
        return minSalary;
    }

    /** @return the inclusive upper salary bound, or {@code null}. */
    public Double getMaxSalary() {
        return maxSalary;
    }

    /** @return {@code TRUE} for active only, {@code FALSE} for inactive only, {@code null} for both. */
    public Boolean getActiveOnly() {
        return activeOnly;
    }

    /** @return {@code true} when no filter at all was set. */
    public boolean isEmpty() {
        return isBlank(keyword) && department == null
                && minSalary == null && maxSalary == null && activeOnly == null;
    }

    /** @return a human readable summary, printed above the result table. */
    public String describe() {
        if (isEmpty()) {
            return "all employees";
        }
        StringBuilder sb = new StringBuilder();
        if (!isBlank(keyword)) {
            sb.append("text contains '").append(keyword).append('\'');
        }
        if (department != null) {
            append(sb, "department = " + department.name());
        }
        if (minSalary != null) {
            append(sb, "salary >= " + format(minSalary));
        }
        if (maxSalary != null) {
            append(sb, "salary <= " + format(maxSalary));
        }
        if (activeOnly != null) {
            append(sb, activeOnly.booleanValue() ? "active only" : "inactive only");
        }
        return sb.toString();
    }

    private static void append(StringBuilder sb, String part) {
        if (sb.length() > 0) {
            sb.append(" AND ");
        }
        sb.append(part);
    }

    private static String format(Double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    @Override
    public String toString() {
        return "EmployeeQuery{" + describe() + '}';
    }

    /** Fluent builder for {@link EmployeeQuery}. */
    public static final class Builder {

        private String keyword;
        private Department department;
        private Double minSalary;
        private Double maxSalary;
        private Boolean activeOnly;

        private Builder() {
        }

        public Builder keyword(String keyword) {
            this.keyword = keyword == null || keyword.trim().isEmpty() ? null : keyword.trim();
            return this;
        }

        public Builder department(Department department) {
            this.department = department;
            return this;
        }

        public Builder minSalary(Double minSalary) {
            this.minSalary = minSalary;
            return this;
        }

        public Builder maxSalary(Double maxSalary) {
            this.maxSalary = maxSalary;
            return this;
        }

        public Builder activeOnly(Boolean activeOnly) {
            this.activeOnly = activeOnly;
            return this;
        }

        public EmployeeQuery build() {
            return new EmployeeQuery(this);
        }
    }
}
