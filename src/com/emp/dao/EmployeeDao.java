package com.emp.dao;

import com.emp.model.Department;
import com.emp.model.Employee;

import java.util.List;

/**
 * Storage operations for {@link Employee}, expressed without a single JDBC type.
 *
 * <p>The interface exists so the layers above depend on <em>what</em> can be
 * stored, not on <em>how</em>. Three concrete benefits, all of them used in this
 * project:</p>
 * <ul>
 *   <li>The service and UI compile against this file, so swapping
 *       {@link JdbcEmployeeDao} for an in-memory or REST-backed implementation
 *       touches one line in {@code Main}.</li>
 *   <li>No {@code SQLException}, {@code Connection} or {@code ResultSet} appears
 *       in any signature, which is what stops JDBC from bleeding upwards.</li>
 *   <li>It documents the transaction boundaries: each method here is one unit of
 *       work that either fully happens or fully does not.</li>
 * </ul>
 *
 * <p>Implementations throw the unchecked {@link DataAccessException} (or its
 * subclass {@link DuplicateKeyException}) on failure.</p>
 */
public interface EmployeeDao {

    /**
     * Creates the table and indexes if they do not exist yet.
     */
    void initSchema();

    /**
     * Inserts a new employee and returns the stored record with the
     * database-generated id filled in.
     *
     * @param employee the record to store; its id is ignored
     * @return a copy carrying the generated id
     * @throws DuplicateKeyException if the employee code is already taken
     */
    Employee insert(Employee employee);

    /**
     * Inserts several employees inside a single transaction.
     *
     * <p>All rows land or none do: if row seven violates the unique constraint,
     * rows one to six are rolled back too.</p>
     *
     * @param employees the records to store
     * @return the stored records, each with its generated id
     * @throws DuplicateKeyException if any employee code is already taken
     */
    List<Employee> insertAll(List<Employee> employees);

    /**
     * @param id the surrogate key
     * @return the matching employee, or {@code null} when there is none
     */
    Employee findById(int id);

    /**
     * @param empCode the business key, compared case-insensitively
     * @return the matching employee, or {@code null} when there is none
     */
    Employee findByEmpCode(String empCode);

    /**
     * @return every employee, ordered by id
     */
    List<Employee> findAll();

    /**
     * @param query the filters to apply; an empty query returns everything
     * @return the matching employees, ordered by name
     */
    List<Employee> search(EmployeeQuery query);

    /**
     * Overwrites every mutable column of an existing row.
     *
     * @param employee the record to store; must carry a real id
     * @return {@code true} when a row was updated, {@code false} when the id is unknown
     * @throws DuplicateKeyException if the new employee code belongs to someone else
     */
    boolean update(Employee employee);

    /**
     * @param id the surrogate key
     * @return {@code true} when a row was removed, {@code false} when the id is unknown
     */
    boolean delete(int id);

    /**
     * Raises the salary of everyone in a department, in one transaction, and
     * rolls the whole thing back if any resulting salary would exceed
     * {@code ceiling}.
     *
     * <p>This is the multi-step operation that shows why transactions matter:
     * the read, the arithmetic and the writes are separate statements, and a
     * partially applied raise would be worse than no raise at all.</p>
     *
     * @param department the department to raise
     * @param percent the raise as a percentage, for example {@code 8.5}
     * @param ceiling the maximum salary any employee may end up on
     * @return the number of rows updated, or {@code 0} if the change was rolled back
     */
    int applyRaise(Department department, double percent, double ceiling);

    /**
     * @return the number of stored employees
     */
    long count();

    /**
     * @param empCode the code to look for, compared case-insensitively
     * @param excludeId an id to ignore, so an update can keep its own code;
     *                  pass {@link Employee#UNSAVED_ID} to exclude nothing
     * @return {@code true} when someone else already uses the code
     */
    boolean existsByEmpCode(String empCode, int excludeId);

    /**
     * @param email the address to look for, compared case-insensitively
     * @param excludeId an id to ignore; pass {@link Employee#UNSAVED_ID} to exclude nothing
     * @return {@code true} when someone else already uses the address
     */
    boolean existsByEmail(String email, int excludeId);

    /**
     * @return aggregate figures computed by the database
     */
    EmployeeStats stats();

    /**
     * Removes every row. Used by the tests and by the demo reset.
     *
     * @return the number of rows removed
     */
    int deleteAll();
}
