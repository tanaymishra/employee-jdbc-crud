package com.emp.db;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The two SQL flavours this application speaks, and everything that differs
 * between them.
 *
 * <p>The assignment asks for MySQL; the shipped default is SQLite so the program
 * runs with zero setup. Keeping every difference inside this one enum is what
 * makes the swap a configuration change instead of a rewrite: the DAO never
 * asks which database it is talking to, because all of the portable-looking SQL
 * really is portable and all of the non-portable SQL lives here.</p>
 *
 * <p>The differences that actually matter:</p>
 * <ul>
 *   <li><b>Identity column.</b> SQLite spells it
 *       {@code INTEGER PRIMARY KEY AUTOINCREMENT}; MySQL spells it
 *       {@code INT AUTO_INCREMENT} with a separate {@code PRIMARY KEY} clause.</li>
 *   <li><b>Text and money types.</b> SQLite is dynamically typed and uses
 *       {@code TEXT} / {@code REAL}; MySQL wants sized {@code VARCHAR} and a
 *       {@code DECIMAL(12,2)} so currency does not drift.</li>
 *   <li><b>Constraint violation reporting.</b> SQLite raises error code 19 with
 *       a {@code null} SQLState; MySQL raises code 1062 with SQLState 23000.
 *       {@link #isUniqueViolation(SQLException)} understands both.</li>
 * </ul>
 */
public enum Dialect {

    /** File-backed SQLite via the org.xerial sqlite-jdbc driver. */
    SQLITE("org.sqlite.JDBC") {
        @Override
        public List<String> schemaStatements() {
            List<String> sql = new ArrayList<String>();
            sql.add(
                "CREATE TABLE IF NOT EXISTS employee ("
                + "  id          INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "  emp_code    TEXT    NOT NULL UNIQUE,"
                + "  name        TEXT    NOT NULL,"
                + "  email       TEXT    NOT NULL,"
                + "  department  TEXT    NOT NULL,"
                + "  designation TEXT    NOT NULL,"
                + "  salary      REAL    NOT NULL,"
                + "  hire_date   TEXT,"
                + "  active      INTEGER NOT NULL DEFAULT 1"
                + ")");
            sql.add("CREATE INDEX IF NOT EXISTS idx_employee_department ON employee (department)");
            sql.add("CREATE INDEX IF NOT EXISTS idx_employee_name ON employee (name)");
            return Collections.unmodifiableList(sql);
        }

        @Override
        public boolean isUniqueViolation(SQLException e) {
            // SQLITE_CONSTRAINT is 19; the extended codes 1555 / 2067 are
            // PRIMARY KEY and UNIQUE respectively. SQLState is null here, so
            // the standard 23xxx check below never fires for SQLite.
            int code = e.getErrorCode();
            return code == 19 || code == 1555 || code == 2067
                    || messageMentionsUniqueness(e);
        }
    },

    /** MySQL 5.7 or newer via the Connector/J driver. */
    MYSQL("com.mysql.cj.jdbc.Driver") {
        @Override
        public List<String> schemaStatements() {
            List<String> sql = new ArrayList<String>();
            sql.add(
                "CREATE TABLE IF NOT EXISTS employee ("
                + "  id          INT           NOT NULL AUTO_INCREMENT,"
                + "  emp_code    VARCHAR(16)   NOT NULL,"
                + "  name        VARCHAR(120)  NOT NULL,"
                + "  email       VARCHAR(160)  NOT NULL,"
                + "  department  VARCHAR(32)   NOT NULL,"
                + "  designation VARCHAR(80)   NOT NULL,"
                + "  salary      DECIMAL(12,2) NOT NULL,"
                + "  hire_date   DATE          NULL,"
                + "  active      TINYINT(1)    NOT NULL DEFAULT 1,"
                + "  PRIMARY KEY (id),"
                + "  UNIQUE KEY uq_employee_emp_code (emp_code),"
                + "  KEY idx_employee_department (department),"
                + "  KEY idx_employee_name (name)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            return Collections.unmodifiableList(sql);
        }

        @Override
        public boolean isUniqueViolation(SQLException e) {
            // ER_DUP_ENTRY is 1062; SQLState 23000 is the SQL standard class for
            // integrity constraint violations.
            return e.getErrorCode() == 1062
                    || "23000".equals(e.getSQLState())
                    || messageMentionsUniqueness(e);
        }
    };

    private final String driverClassName;

    Dialect(String driverClassName) {
        this.driverClassName = driverClassName;
    }

    /**
     * @return the DDL that brings an empty database up to the current schema.
     *         Every statement is idempotent, so it is safe to run on each start.
     */
    public abstract List<String> schemaStatements();

    /**
     * @param e the exception the driver threw
     * @return {@code true} when {@code e} reports a duplicate key rather than a
     *         genuine failure, so the service layer can turn it into a friendly
     *         "employee code already exists" message.
     */
    public abstract boolean isUniqueViolation(SQLException e);

    /**
     * @return the JDBC driver class name.
     *
     * <p>Since JDBC 4.0 the driver is discovered from the classpath through
     * {@code META-INF/services}, so loading it by name is not required. The
     * application still tries it once at start-up because the failure message
     * ("driver jar missing") is far clearer than the one {@code DriverManager}
     * produces later ("No suitable driver found for ...").</p>
     */
    public String driverClassName() {
        return driverClassName;
    }

    /** @return {@code true} if this dialect stores {@code hire_date} as a native DATE. */
    public boolean hasNativeDateType() {
        return this == MYSQL;
    }

    /**
     * Resolves the {@code db.dialect} property value.
     *
     * @param text the configured value, may be {@code null} or padded
     * @param fallback returned when {@code text} names nothing known
     * @return the matching dialect, never {@code null}
     */
    public static Dialect parse(String text, Dialect fallback) {
        if (text != null) {
            String key = text.trim().toUpperCase();
            for (Dialect d : values()) {
                if (d.name().equals(key)) {
                    return d;
                }
            }
        }
        return fallback;
    }

    /**
     * Infers the dialect from a JDBC URL, used when {@code db.dialect} is absent.
     *
     * @param url a JDBC URL such as {@code jdbc:sqlite:data/employees.db}
     * @return the matching dialect, or {@code null} when the URL is unfamiliar
     */
    public static Dialect fromUrl(String url) {
        if (url == null) {
            return null;
        }
        String lower = url.toLowerCase();
        if (lower.startsWith("jdbc:sqlite")) {
            return SQLITE;
        }
        if (lower.startsWith("jdbc:mysql") || lower.startsWith("jdbc:mariadb")) {
            return MYSQL;
        }
        return null;
    }

    private static boolean messageMentionsUniqueness(SQLException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String message = t.getMessage();
            if (message != null) {
                String lower = message.toLowerCase();
                if (lower.contains("unique") || lower.contains("duplicate entry")) {
                    return true;
                }
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }
}
