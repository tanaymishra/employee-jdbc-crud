package com.emp.dao;

import com.emp.model.Department;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The result of the aggregate report: totals computed by the database rather
 * than by pulling every row into memory and looping.
 *
 * <p>{@code COUNT}, {@code AVG}, {@code MIN}, {@code MAX} and {@code GROUP BY}
 * are exactly what a relational engine is for. Doing it in SQL keeps the work
 * next to the data and scales past the point where the whole table fits in the
 * heap.</p>
 */
public final class EmployeeStats {

    private final long total;
    private final long activeCount;
    private final double averageSalary;
    private final double minSalary;
    private final double maxSalary;
    private final double totalPayroll;
    private final Map<Department, Long> headcountByDepartment;

    public EmployeeStats(long total,
                         long activeCount,
                         double averageSalary,
                         double minSalary,
                         double maxSalary,
                         double totalPayroll,
                         Map<Department, Long> headcountByDepartment) {
        this.total = total;
        this.activeCount = activeCount;
        this.averageSalary = averageSalary;
        this.minSalary = minSalary;
        this.maxSalary = maxSalary;
        this.totalPayroll = totalPayroll;
        this.headcountByDepartment = Collections.unmodifiableMap(
                new LinkedHashMap<Department, Long>(headcountByDepartment));
    }

    /** @return an all-zero report, used when the table is empty. */
    public static EmployeeStats empty() {
        return new EmployeeStats(0L, 0L, 0d, 0d, 0d, 0d, new LinkedHashMap<Department, Long>());
    }

    public long getTotal() {
        return total;
    }

    public long getActiveCount() {
        return activeCount;
    }

    public long getInactiveCount() {
        return total - activeCount;
    }

    public double getAverageSalary() {
        return averageSalary;
    }

    public double getMinSalary() {
        return minSalary;
    }

    public double getMaxSalary() {
        return maxSalary;
    }

    public double getTotalPayroll() {
        return totalPayroll;
    }

    /** @return headcount per department, highest first, departments with nobody omitted. */
    public Map<Department, Long> getHeadcountByDepartment() {
        return headcountByDepartment;
    }

    @Override
    public String toString() {
        return "EmployeeStats{total=" + total + ", avg=" + averageSalary + '}';
    }
}
