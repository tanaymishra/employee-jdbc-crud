package com.emp.db;

import com.emp.dao.DataAccessException;
import com.emp.ui.TableFormatter;

import java.io.PrintStream;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Prints what is actually inside the database, straight from the driver.
 *
 * <p>This is the evidence tool. The assignment asks for a screenshot of the
 * database as well as of the program, and rather than shipping a screenshot of
 * some third-party GUI this class reads the live schema and the live rows
 * through JDBC and renders them as an ASCII table. What you see is what the
 * driver reports, not what the source code claims.</p>
 *
 * <p>It reads the column list twice on SQLite: once through the portable
 * {@link DatabaseMetaData#getColumns} API, which works identically on MySQL,
 * and once through {@code PRAGMA table_info(employee)} so the raw SQLite view
 * is visible too.</p>
 */
public final class DbInspector {

    private static final String TABLE = "employee";

    private final Database database;

    public DbInspector(Database database) {
        if (database == null) {
            throw new IllegalArgumentException("database must not be null");
        }
        this.database = database;
    }

    /**
     * Writes the full report: connection details, schema, indexes, row count
     * and every row.
     *
     * @param out where to write
     */
    public void report(PrintStream out) {
        report(out, false);
    }

    /**
     * Writes the report.
     *
     * @param out where to write
     * @param brief when {@code true}, print only the connection summary, the
     *              column list and the rows, so the whole report fits on one
     *              terminal screen. The full report is what {@code --dump}
     *              writes without the flag.
     */
    public void report(PrintStream out, boolean brief) {
        database.ensureSchema();
        heading(out, "DATABASE INSPECTOR" + (brief ? "  (brief)" : ""), brief);
        printConnection(out, brief);
        printSchema(out, brief);
        if (!brief) {
            if (database.dialect() == Dialect.SQLITE) {
                printPragma(out);
            }
            printIndexes(out);
        }
        printRows(out, brief);
        if (!brief) {
            out.println();
            out.println("End of report.");
        }
    }

    // --------------------------------------------------------- report parts

    private void printConnection(PrintStream out, boolean brief) {
        try (Connection connection = database.getConnection()) {
            DatabaseMetaData meta = connection.getMetaData();
            if (brief) {
                out.println("  Connected to " + database.dialect().name() + " at " + database.url());
                out.println("  " + meta.getDatabaseProductName() + " " + meta.getDatabaseProductVersion()
                        + " through " + meta.getDriverName() + " " + meta.getDriverVersion());
                return;
            }
            section(out, "1. Connection");
            TableFormatter t = new TableFormatter().column("PROPERTY").column("VALUE");
            t.row("JDBC URL", database.url());
            t.row("Dialect", database.dialect().name());
            t.row("Database product", meta.getDatabaseProductName() + " " + meta.getDatabaseProductVersion());
            t.row("JDBC driver", meta.getDriverName() + " " + meta.getDriverVersion());
            t.row("Config source", database.configSource());
            t.row("JDBC version", meta.getJDBCMajorVersion() + "." + meta.getJDBCMinorVersion());
            t.row("Auto-commit default", String.valueOf(connection.getAutoCommit()));
            t.row("Transaction isolation", isolationName(connection.getTransactionIsolation()));
            t.row("Read only", String.valueOf(connection.isReadOnly()));
            t.print(out);
        } catch (SQLException e) {
            throw new DataAccessException("Could not read connection metadata: " + e.getMessage(), e);
        }
    }

    private void printSchema(PrintStream out, boolean brief) {
        section(out, (brief ? "1" : "2") + ". Schema of table '" + TABLE + "'"
                + (brief ? "" : " (via DatabaseMetaData.getColumns)"));
        try (Connection connection = database.getConnection()) {
            TableFormatter t = new TableFormatter()
                    .column("#", TableFormatter.Align.RIGHT)
                    .column("COLUMN")
                    .column("TYPE")
                    .column("SIZE", TableFormatter.Align.RIGHT)
                    .column("NULLABLE")
                    .column("DEFAULT");
            List<String> compact = new ArrayList<String>();
            DatabaseMetaData meta = connection.getMetaData();
            int n = 0;
            try (ResultSet rs = meta.getColumns(null, null, TABLE, "%")) {
                while (rs.next()) {
                    n++;
                    String name = rs.getString("COLUMN_NAME");
                    String type = rs.getString("TYPE_NAME");
                    boolean nullable = "YES".equalsIgnoreCase(rs.getString("IS_NULLABLE"));
                    String def = rs.getString("COLUMN_DEF");
                    t.row(Integer.valueOf(n), name, type,
                            Integer.valueOf(rs.getInt("COLUMN_SIZE")),
                            nullable ? "YES" : "NO",
                            def == null ? "-" : def);
                    compact.add(name + " " + type + (nullable ? "" : " NOT NULL")
                            + (def == null ? "" : " DEFAULT " + def));
                }
            }
            if (n == 0) {
                out.println("  Table '" + TABLE + "' was not reported by the driver metadata.");
            } else if (brief) {
                // One wrapped list instead of a nine-row table, so the whole
                // brief report still fits on a single terminal screen.
                printWrapped(out, "  " + n + " columns: ", compact, 118);
            } else {
                t.print(out);
            }

            try (ResultSet rs = meta.getPrimaryKeys(null, null, TABLE)) {
                StringBuilder keys = new StringBuilder();
                while (rs.next()) {
                    if (keys.length() > 0) {
                        keys.append(", ");
                    }
                    keys.append(rs.getString("COLUMN_NAME"));
                }
                out.println("  PRIMARY KEY: " + (keys.length() == 0 ? "(none reported)" : keys.toString()));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read the schema: " + e.getMessage(), e);
        }
    }

    /**
     * Prints SQLite's own {@code PRAGMA table_info} output verbatim.
     *
     * <p>MySQL has no such pragma; its equivalent is
     * {@code SHOW FULL COLUMNS FROM employee}, and the portable view printed
     * above already covers both.</p>
     */
    private void printPragma(PrintStream out) {
        section(out, "3. PRAGMA table_info(" + TABLE + ")");
        try (Connection connection = database.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("PRAGMA table_info(" + TABLE + ")")) {
            ResultSetMetaData meta = rs.getMetaData();
            TableFormatter t = new TableFormatter();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                t.column(meta.getColumnLabel(i).toUpperCase(Locale.ROOT));
            }
            while (rs.next()) {
                Object[] cells = new Object[meta.getColumnCount()];
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    Object value = rs.getObject(i);
                    cells[i - 1] = value == null ? "NULL" : value;
                }
                t.row(cells);
            }
            t.print(out);
        } catch (SQLException e) {
            throw new DataAccessException("Could not run PRAGMA table_info: " + e.getMessage(), e);
        }
    }

    private void printIndexes(PrintStream out) {
        section(out, (database.dialect() == Dialect.SQLITE ? "4" : "3") + ". Indexes");
        try (Connection connection = database.getConnection()) {
            TableFormatter t = new TableFormatter()
                    .column("INDEX")
                    .column("COLUMN")
                    .column("UNIQUE")
                    .emptyMessage("  (no indexes reported)");
            DatabaseMetaData meta = connection.getMetaData();
            try (ResultSet rs = meta.getIndexInfo(null, null, TABLE, false, false)) {
                while (rs.next()) {
                    String name = rs.getString("INDEX_NAME");
                    if (name == null) {
                        continue;
                    }
                    t.row(name,
                            rs.getString("COLUMN_NAME") == null ? "-" : rs.getString("COLUMN_NAME"),
                            rs.getBoolean("NON_UNIQUE") ? "no" : "yes");
                }
            }
            t.print(out);
        } catch (SQLException e) {
            throw new DataAccessException("Could not read index metadata: " + e.getMessage(), e);
        }
    }

    private void printRows(PrintStream out, boolean brief) {
        String number = brief ? "2" : (database.dialect() == Dialect.SQLITE ? "5" : "4");
        section(out, number + ". Contents of table '" + TABLE + "'");
        String sql = "SELECT id, emp_code, name, email, department, designation, salary, hire_date, active "
                + "FROM employee ORDER BY id";
        try (Connection connection = database.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            TableFormatter t = new TableFormatter()
                    .column("ID", TableFormatter.Align.RIGHT)
                    .column("EMP_CODE")
                    .column("NAME")
                    .column("EMAIL")
                    .column("DEPARTMENT")
                    .column("DESIGNATION")
                    .column("SALARY", TableFormatter.Align.RIGHT)
                    .column("HIRE_DATE")
                    .column("ACT", TableFormatter.Align.RIGHT)
                    .emptyMessage("  The employee table is empty.");

            int count = 0;
            while (rs.next()) {
                count++;
                t.row(Integer.valueOf(rs.getInt("id")),
                        rs.getString("emp_code"),
                        rs.getString("name"),
                        rs.getString("email"),
                        rs.getString("department"),
                        rs.getString("designation"),
                        String.format(Locale.ROOT, "%.2f", Double.valueOf(rs.getDouble("salary"))),
                        rs.getString("hire_date") == null ? "NULL" : rs.getString("hire_date"),
                        Integer.valueOf(rs.getInt("active")));
            }
            if (!brief) {
                out.println("  SQL: " + sql);
            }
            out.println("  Rows returned: " + count + "   (ACT: 1 = active, 0 = inactive)");
            out.println();
            t.print(out);
        } catch (SQLException e) {
            throw new DataAccessException("Could not read the employee rows: " + e.getMessage(), e);
        }
    }

    // -------------------------------------------------------------- helpers

    /**
     * Prints a comma separated list, wrapped at {@code width} and hanging
     * indented under the label.
     */
    private static void printWrapped(PrintStream out, String label, List<String> items, int width) {
        String indent = TableFormatter.repeat(' ', label.length());
        StringBuilder line = new StringBuilder(label);
        boolean first = true;
        for (String item : items) {
            String piece = (first ? "" : ", ") + item;
            if (!first && line.length() + piece.length() > width) {
                out.println(line.toString() + ",");
                line = new StringBuilder(indent).append(item);
            } else {
                line.append(piece);
            }
            first = false;
        }
        out.println(line.toString());
    }

    private static void heading(PrintStream out, String title, boolean brief) {
        if (!brief) {
            out.println();
        }
        out.println(TableFormatter.repeat('=', 78));
        out.println("  " + title);
        out.println(TableFormatter.repeat('=', 78));
    }

    private static void section(PrintStream out, String title) {
        out.println();
        out.println("-- " + title + " " + TableFormatter.repeat('-', Math.max(0, 74 - title.length())));
    }

    private static String isolationName(int level) {
        switch (level) {
            case Connection.TRANSACTION_NONE:
                return "NONE";
            case Connection.TRANSACTION_READ_UNCOMMITTED:
                return "READ_UNCOMMITTED";
            case Connection.TRANSACTION_READ_COMMITTED:
                return "READ_COMMITTED";
            case Connection.TRANSACTION_REPEATABLE_READ:
                return "REPEATABLE_READ";
            case Connection.TRANSACTION_SERIALIZABLE:
                return "SERIALIZABLE";
            default:
                return "UNKNOWN(" + level + ")";
        }
    }
}
