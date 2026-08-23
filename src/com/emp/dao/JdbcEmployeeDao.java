package com.emp.dao;

import com.emp.db.Database;
import com.emp.db.Dialect;
import com.emp.model.Department;
import com.emp.model.Employee;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The JDBC implementation of {@link EmployeeDao}: the layer where the actual
 * SQL lives.
 *
 * <p>Four rules are followed without exception in this file.</p>
 *
 * <ol>
 *   <li><b>Every statement is a {@link PreparedStatement}.</b> No value supplied
 *       by a user is ever concatenated into SQL. The statement text is a
 *       compile-time constant with {@code ?} placeholders; the values arrive
 *       through {@code setXxx}. That is what makes SQL injection structurally
 *       impossible here rather than merely unlikely, and it lets the driver and
 *       the server cache the parsed plan.</li>
 *   <li><b>Every JDBC resource is opened in a try-with-resources block.</b>
 *       {@link Connection}, {@link PreparedStatement} and {@link ResultSet} all
 *       hold operating-system handles; leaking them exhausts the driver's
 *       cursor limit under load and, on SQLite, keeps the file locked.</li>
 *   <li><b>Multi-statement work runs inside an explicit transaction.</b>
 *       {@code setAutoCommit(false)}, then {@code commit()} on success or
 *       {@code rollback()} on failure, and the previous auto-commit setting is
 *       always restored before the connection is handed back.</li>
 *   <li><b>{@link SQLException} never escapes.</b> It is translated into
 *       {@link DataAccessException} or {@link DuplicateKeyException} so the
 *       layers above stay free of JDBC types.</li>
 * </ol>
 */
public final class JdbcEmployeeDao implements EmployeeDao {

    /** Column list, in a fixed order shared by every SELECT and by the row mapper. */
    private static final String COLUMNS =
            "id, emp_code, name, email, department, designation, salary, hire_date, active";

    private static final String SQL_INSERT =
            "INSERT INTO employee (emp_code, name, email, department, designation, salary, hire_date, active) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String SQL_UPDATE =
            "UPDATE employee SET emp_code = ?, name = ?, email = ?, department = ?, "
            + "designation = ?, salary = ?, hire_date = ?, active = ? WHERE id = ?";

    private static final String SQL_DELETE = "DELETE FROM employee WHERE id = ?";

    private static final String SQL_FIND_BY_ID =
            "SELECT " + COLUMNS + " FROM employee WHERE id = ?";

    private static final String SQL_FIND_BY_CODE =
            "SELECT " + COLUMNS + " FROM employee WHERE LOWER(emp_code) = LOWER(?)";

    private static final String SQL_FIND_ALL =
            "SELECT " + COLUMNS + " FROM employee ORDER BY id";

    private static final String SQL_COUNT = "SELECT COUNT(*) FROM employee";

    private static final String SQL_EXISTS_CODE =
            "SELECT COUNT(*) FROM employee WHERE LOWER(emp_code) = LOWER(?) AND id <> ?";

    private static final String SQL_EXISTS_EMAIL =
            "SELECT COUNT(*) FROM employee WHERE LOWER(email) = LOWER(?) AND id <> ?";

    private static final String SQL_AGGREGATES =
            "SELECT COUNT(*), COALESCE(SUM(active), 0), COALESCE(AVG(salary), 0), "
            + "COALESCE(MIN(salary), 0), COALESCE(MAX(salary), 0), COALESCE(SUM(salary), 0) "
            + "FROM employee";

    private static final String SQL_HEADCOUNT =
            "SELECT department, COUNT(*) AS headcount FROM employee "
            + "GROUP BY department ORDER BY COUNT(*) DESC, department ASC";

    private static final String SQL_SALARIES_IN_DEPARTMENT =
            "SELECT id, salary FROM employee WHERE department = ? AND active = 1 ORDER BY id";

    private static final String SQL_SET_SALARY = "UPDATE employee SET salary = ? WHERE id = ?";

    private static final String SQL_MAX_SALARY_IN_DEPARTMENT =
            "SELECT COALESCE(MAX(salary), 0) FROM employee WHERE department = ?";

    private final Database database;

    /**
     * @param database the connection factory to draw connections from
     */
    public JdbcEmployeeDao(Database database) {
        if (database == null) {
            throw new IllegalArgumentException("database must not be null");
        }
        this.database = database;
    }

    @Override
    public void initSchema() {
        database.ensureSchema();
    }

    // --------------------------------------------------------------- create

    @Override
    public Employee insert(Employee employee) {
        require(employee != null, "employee must not be null");
        try (Connection connection = database.getConnection()) {
            return insertOn(connection, employee);
        } catch (SQLException e) {
            throw translate("insert employee " + employee.getEmpCode(), employee, e);
        }
    }

    @Override
    public List<Employee> insertAll(List<Employee> employees) {
        require(employees != null, "employees must not be null");
        if (employees.isEmpty()) {
            return Collections.emptyList();
        }
        List<Employee> stored = new ArrayList<Employee>(employees.size());
        Employee current = null;

        // ---- transaction: all of these rows, or none of them -------------
        try (Connection connection = database.getConnection()) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                for (Employee employee : employees) {
                    current = employee;
                    stored.add(insertOn(connection, employee));
                }
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } catch (RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException e) {
            throw translate("bulk insert of " + employees.size() + " employees", current, e);
        }
        return stored;
    }

    /**
     * Inserts one row on a caller-supplied connection so it can take part in an
     * enclosing transaction, and reads back the key the database generated.
     */
    private Employee insertOn(Connection connection, Employee employee) throws SQLException {
        try (PreparedStatement ps =
                     connection.prepareStatement(SQL_INSERT, Statement.RETURN_GENERATED_KEYS)) {
            bindWritableColumns(ps, employee);
            int rows = ps.executeUpdate();
            if (rows != 1) {
                throw new SQLException("INSERT reported " + rows + " affected rows, expected 1");
            }
            // getGeneratedKeys is the portable way to learn the identity value.
            // SQLite returns last_insert_rowid(); MySQL returns LAST_INSERT_ID().
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return employee.toBuilder().id(keys.getInt(1)).build();
                }
            }
            throw new SQLException("The driver returned no generated key for the new employee row");
        }
    }

    // ----------------------------------------------------------------- read

    @Override
    public Employee findById(int id) {
        try (Connection connection = database.getConnection();
             PreparedStatement ps = connection.prepareStatement(SQL_FIND_BY_ID)) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read employee id " + id + ": " + e.getMessage(), e);
        }
    }

    @Override
    public Employee findByEmpCode(String empCode) {
        if (empCode == null || empCode.trim().isEmpty()) {
            return null;
        }
        try (Connection connection = database.getConnection();
             PreparedStatement ps = connection.prepareStatement(SQL_FIND_BY_CODE)) {
            ps.setString(1, empCode.trim());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read employee " + empCode + ": " + e.getMessage(), e);
        }
    }

    @Override
    public List<Employee> findAll() {
        List<Employee> result = new ArrayList<Employee>();
        try (Connection connection = database.getConnection();
             PreparedStatement ps = connection.prepareStatement(SQL_FIND_ALL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                result.add(mapRow(rs));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not list employees: " + e.getMessage(), e);
        }
        return result;
    }

    @Override
    public List<Employee> search(EmployeeQuery query) {
        EmployeeQuery q = query == null ? EmployeeQuery.all() : query;

        // The SQL text is assembled from fixed fragments only. Filter values
        // never appear in the string; each one contributes a '?' and is bound
        // below, in the same order it was appended.
        StringBuilder sql = new StringBuilder("SELECT ").append(COLUMNS).append(" FROM employee");
        List<Object> params = new ArrayList<Object>();
        List<String> clauses = new ArrayList<String>();

        if (q.getKeyword() != null) {
            clauses.add("(LOWER(emp_code) LIKE ? OR LOWER(name) LIKE ? "
                    + "OR LOWER(email) LIKE ? OR LOWER(designation) LIKE ?)");
            String like = "%" + q.getKeyword().toLowerCase() + "%";
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }
        if (q.getDepartment() != null) {
            clauses.add("department = ?");
            params.add(q.getDepartment().name());
        }
        if (q.getMinSalary() != null) {
            clauses.add("salary >= ?");
            params.add(q.getMinSalary());
        }
        if (q.getMaxSalary() != null) {
            clauses.add("salary <= ?");
            params.add(q.getMaxSalary());
        }
        if (q.getActiveOnly() != null) {
            clauses.add("active = ?");
            params.add(Integer.valueOf(q.getActiveOnly().booleanValue() ? 1 : 0));
        }
        for (int i = 0; i < clauses.size(); i++) {
            sql.append(i == 0 ? " WHERE " : " AND ").append(clauses.get(i));
        }
        sql.append(" ORDER BY name, id");

        List<Employee> result = new ArrayList<Employee>();
        try (Connection connection = database.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(mapRow(rs));
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Search failed: " + e.getMessage(), e);
        }
        return result;
    }

    @Override
    public long count() {
        try (Connection connection = database.getConnection();
             PreparedStatement ps = connection.prepareStatement(SQL_COUNT);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) : 0L;
        } catch (SQLException e) {
            throw new DataAccessException("Could not count employees: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean existsByEmpCode(String empCode, int excludeId) {
        return existsBy(SQL_EXISTS_CODE, empCode, excludeId);
    }

    @Override
    public boolean existsByEmail(String email, int excludeId) {
        return existsBy(SQL_EXISTS_EMAIL, email, excludeId);
    }

    private boolean existsBy(String sql, String value, int excludeId) {
        if (value == null || value.trim().isEmpty()) {
            return false;
        }
        try (Connection connection = database.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, value.trim());
            ps.setInt(2, excludeId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getLong(1) > 0L;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Uniqueness check failed: " + e.getMessage(), e);
        }
    }

    @Override
    public EmployeeStats stats() {
        try (Connection connection = database.getConnection()) {
            long total;
            long active;
            double avg;
            double min;
            double max;
            double payroll;

            try (PreparedStatement ps = connection.prepareStatement(SQL_AGGREGATES);
                 ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return EmployeeStats.empty();
                }
                total = rs.getLong(1);
                active = rs.getLong(2);
                avg = rs.getDouble(3);
                min = rs.getDouble(4);
                max = rs.getDouble(5);
                payroll = rs.getDouble(6);
            }
            if (total == 0L) {
                return EmployeeStats.empty();
            }

            Map<Department, Long> headcount = new LinkedHashMap<Department, Long>();
            try (PreparedStatement ps = connection.prepareStatement(SQL_HEADCOUNT);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Department department = Department.parse(rs.getString(1));
                    if (department != null) {
                        Long existing = headcount.get(department);
                        long value = rs.getLong(2) + (existing == null ? 0L : existing.longValue());
                        headcount.put(department, Long.valueOf(value));
                    }
                }
            }
            return new EmployeeStats(total, active, avg, min, max, payroll, headcount);
        } catch (SQLException e) {
            throw new DataAccessException("Could not compute statistics: " + e.getMessage(), e);
        }
    }

    // --------------------------------------------------------------- update

    @Override
    public boolean update(Employee employee) {
        require(employee != null, "employee must not be null");
        require(!employee.isNew(), "cannot update an employee that has no id");
        try (Connection connection = database.getConnection();
             PreparedStatement ps = connection.prepareStatement(SQL_UPDATE)) {
            int next = bindWritableColumns(ps, employee);
            ps.setInt(next, employee.getId());
            return ps.executeUpdate() == 1;
        } catch (SQLException e) {
            throw translate("update employee id " + employee.getId(), employee, e);
        }
    }

    @Override
    public int applyRaise(Department department, double percent, double ceiling) {
        require(department != null, "department must not be null");

        try (Connection connection = database.getConnection()) {
            boolean previousAutoCommit = connection.getAutoCommit();

            // ---- transaction begins ---------------------------------------
            // Read, arithmetic, several writes and a verification query are
            // four separate round trips. Auto-commit would make each write
            // permanent on its own, so a failure half way through would leave
            // some people raised and some not.
            connection.setAutoCommit(false);
            try {
                List<int[]> ids = new ArrayList<int[]>();
                List<Double> newSalaries = new ArrayList<Double>();

                try (PreparedStatement ps = connection.prepareStatement(SQL_SALARIES_IN_DEPARTMENT)) {
                    ps.setString(1, department.name());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            ids.add(new int[] {rs.getInt(1)});
                            newSalaries.add(Double.valueOf(round2(rs.getDouble(2) * (1d + percent / 100d))));
                        }
                    }
                }
                if (ids.isEmpty()) {
                    connection.commit();
                    return 0;
                }

                int updated = 0;
                try (PreparedStatement ps = connection.prepareStatement(SQL_SET_SALARY)) {
                    for (int i = 0; i < ids.size(); i++) {
                        ps.setDouble(1, newSalaries.get(i).doubleValue());
                        ps.setInt(2, ids.get(i)[0]);
                        ps.addBatch();
                    }
                    int[] counts = ps.executeBatch();
                    for (int c : counts) {
                        if (c > 0) {
                            updated += c;
                        } else if (c == Statement.SUCCESS_NO_INFO) {
                            updated++;
                        }
                    }
                }

                // Verify inside the transaction, against data nobody else can
                // see yet, and undo everything if the policy ceiling is broken.
                double highest;
                try (PreparedStatement ps = connection.prepareStatement(SQL_MAX_SALARY_IN_DEPARTMENT)) {
                    ps.setString(1, department.name());
                    try (ResultSet rs = ps.executeQuery()) {
                        highest = rs.next() ? rs.getDouble(1) : 0d;
                    }
                }
                if (highest > ceiling) {
                    connection.rollback();
                    return 0;
                }

                connection.commit();
                return updated;
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } catch (RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
            // ---- transaction ends -----------------------------------------
        } catch (SQLException e) {
            throw new DataAccessException(
                    "Could not apply the raise to " + department.label() + ": " + e.getMessage(), e);
        }
    }

    // --------------------------------------------------------------- delete

    @Override
    public boolean delete(int id) {
        try (Connection connection = database.getConnection();
             PreparedStatement ps = connection.prepareStatement(SQL_DELETE)) {
            ps.setInt(1, id);
            return ps.executeUpdate() == 1;
        } catch (SQLException e) {
            throw new DataAccessException("Could not delete employee id " + id + ": " + e.getMessage(), e);
        }
    }

    @Override
    public int deleteAll() {
        try (Connection connection = database.getConnection();
             PreparedStatement ps = connection.prepareStatement("DELETE FROM employee")) {
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not clear the employee table: " + e.getMessage(), e);
        }
    }

    // -------------------------------------------------------------- mapping

    /**
     * Binds the eight writable columns in the order both the INSERT and the
     * UPDATE declare them.
     *
     * @return the next free parameter index, so UPDATE can append its WHERE id
     */
    private int bindWritableColumns(PreparedStatement ps, Employee e) throws SQLException {
        int i = 1;
        ps.setString(i++, e.getEmpCode());
        ps.setString(i++, e.getName());
        ps.setString(i++, e.getEmail());
        ps.setString(i++, e.getDepartment() == null ? Department.ENGINEERING.name() : e.getDepartment().name());
        ps.setString(i++, e.getDesignation());
        ps.setDouble(i++, e.getSalary());
        if (e.getHireDate() == null) {
            // MySQL has a real DATE type; SQLite keeps the ISO string in TEXT.
            ps.setNull(i++, database.dialect().hasNativeDateType() ? Types.DATE : Types.VARCHAR);
        } else {
            ps.setString(i++, e.getHireDate().toString());
        }
        ps.setInt(i++, e.isActive() ? 1 : 0);
        return i;
    }

    /**
     * Turns the current row of a {@link ResultSet} into an {@link Employee}.
     *
     * <p>Columns are read by name rather than by index: a later {@code SELECT}
     * that reorders columns then still works, and the code says which field it
     * is reading.</p>
     */
    private Employee mapRow(ResultSet rs) throws SQLException {
        Department department = Department.parse(rs.getString("department"));
        return Employee.builder()
                .id(rs.getInt("id"))
                .empCode(nullToEmpty(rs.getString("emp_code")))
                .name(nullToEmpty(rs.getString("name")))
                .email(nullToEmpty(rs.getString("email")))
                .department(department == null ? Department.ENGINEERING : department)
                .designation(nullToEmpty(rs.getString("designation")))
                .salary(rs.getDouble("salary"))
                .hireDate(parseDate(rs.getString("hire_date")))
                .active(rs.getInt("active") != 0)
                .build();
    }

    /**
     * Reads {@code hire_date} portably.
     *
     * <p>SQLite stores it as the ISO text this DAO wrote; MySQL stores a real
     * DATE and its driver renders it as {@code yyyy-MM-dd} through
     * {@code getString}. Taking the first ten characters covers both, plus the
     * {@code yyyy-MM-dd HH:mm:ss} form some tools leave behind.</p>
     */
    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.trim().length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim().substring(0, 10));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static double round2(double value) {
        return Math.round(value * 100d) / 100d;
    }

    /**
     * Converts a driver exception into this project's vocabulary, asking the
     * {@link Dialect} whether the failure was a unique-key collision.
     */
    private DataAccessException translate(String what, Employee employee, SQLException e) {
        if (database.dialect().isUniqueViolation(e)) {
            String code = employee == null ? "?" : employee.getEmpCode();
            return new DuplicateKeyException("employee code", code, e);
        }
        return new DataAccessException("Could not " + what + ": " + e.getMessage(), e);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
