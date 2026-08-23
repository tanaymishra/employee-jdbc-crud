package com.emp.db;

import com.emp.dao.DataAccessException;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

/**
 * The connection factory, and the single place that knows how to reach the
 * database.
 *
 * <p>Everything above this class is dialect-agnostic. It reads
 * {@code db.properties}, picks the matching {@link Dialect}, hands out
 * {@link Connection}s through {@link DriverManager}, and creates the schema on
 * first use.</p>
 *
 * <p><b>Connection lifecycle.</b> A fresh connection is opened per unit of work
 * and closed by the caller's try-with-resources block. There is no pool: this is
 * a single-user console program, SQLite connections are cheap, and a pool would
 * add a dependency and a shutdown hook for no benefit. The DAO is written so
 * that dropping in a {@code javax.sql.DataSource} later means changing only
 * {@link #getConnection()}.</p>
 *
 * <p><b>Configuration.</b> Resolution order, first hit wins:</p>
 * <ol>
 *   <li>an explicit file passed to {@link #fromProperties(Path)},</li>
 *   <li>the {@code -Ddb.config=...} system property,</li>
 *   <li>{@code db.properties} in the working directory,</li>
 *   <li>{@code db.properties} on the classpath,</li>
 *   <li>the built-in SQLite defaults.</li>
 * </ol>
 */
public final class Database {

    /** Default configuration file name, looked up in the working directory. */
    public static final String CONFIG_FILE = "db.properties";

    /** URL used when no configuration file can be found anywhere. */
    public static final String DEFAULT_URL = "jdbc:sqlite:data/employees.db";

    private final String url;
    private final String user;
    private final String password;
    private final Dialect dialect;
    private final String configSource;

    private boolean schemaReady;

    private Database(String url, String user, String password, Dialect dialect, String configSource) {
        this.url = url;
        this.user = user;
        this.password = password;
        this.dialect = dialect;
        this.configSource = configSource;
    }

    // ------------------------------------------------------------ factories

    /**
     * Builds a database handle from the standard configuration search path.
     *
     * @return a configured handle, never {@code null}
     */
    public static Database fromDefaults() {
        return fromProperties(null);
    }

    /**
     * Builds a database handle, preferring an explicit configuration file.
     *
     * @param configFile a properties file, or {@code null} to use the search path
     * @return a configured handle, never {@code null}
     */
    public static Database fromProperties(Path configFile) {
        Properties props = new Properties();
        String source = "built-in defaults";

        Path chosen = configFile;
        if (chosen == null) {
            String fromSystem = System.getProperty("db.config");
            if (fromSystem != null && !fromSystem.trim().isEmpty()) {
                chosen = Paths.get(fromSystem.trim());
            }
        }
        if (chosen == null) {
            Path local = Paths.get(CONFIG_FILE);
            if (Files.isRegularFile(local)) {
                chosen = local;
            }
        }

        if (chosen != null && Files.isRegularFile(chosen)) {
            try (Reader reader = Files.newBufferedReader(chosen, StandardCharsets.UTF_8)) {
                props.load(reader);
                source = chosen.toAbsolutePath().toString();
            } catch (IOException e) {
                throw new DataAccessException("Could not read " + chosen + ": " + e.getMessage(), e);
            }
        } else if (chosen != null) {
            throw new DataAccessException("Configuration file not found: " + chosen);
        } else {
            InputStream in = Database.class.getClassLoader().getResourceAsStream(CONFIG_FILE);
            if (in != null) {
                try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    props.load(reader);
                    source = "classpath:" + CONFIG_FILE;
                } catch (IOException e) {
                    throw new DataAccessException("Could not read classpath " + CONFIG_FILE, e);
                }
            }
        }

        return fromProperties(props, source);
    }

    /**
     * Builds a database handle from an already-loaded property set.
     *
     * @param props the properties, may be empty
     * @param source a label describing where the properties came from
     * @return a configured handle, never {@code null}
     */
    public static Database fromProperties(Properties props, String source) {
        String url = trimmed(props.getProperty("db.url"), DEFAULT_URL);
        Dialect declared = Dialect.parse(props.getProperty("db.dialect"), null);
        Dialect dialect = declared != null ? declared : Dialect.fromUrl(url);
        if (dialect == null) {
            throw new DataAccessException(
                    "Cannot tell which SQL dialect to use. Set db.dialect to SQLITE or MYSQL in "
                    + CONFIG_FILE + " (db.url was '" + url + "').");
        }
        String user = trimmed(props.getProperty("db.user"), "");
        String password = props.getProperty("db.password") == null ? "" : props.getProperty("db.password");
        return new Database(url, user, password, dialect, source);
    }

    /**
     * Builds a handle directly, bypassing configuration files. Used by the tests
     * so each one can point at its own temporary database file.
     *
     * @param url JDBC URL
     * @param dialect the dialect that URL speaks
     * @return a configured handle, never {@code null}
     */
    public static Database of(String url, Dialect dialect) {
        return new Database(url, "", "", dialect, "explicit");
    }

    // ------------------------------------------------------------ accessors

    public String url() {
        return url;
    }

    public Dialect dialect() {
        return dialect;
    }

    /** @return where the configuration was loaded from, for the start-up banner. */
    public String configSource() {
        return configSource;
    }

    // ----------------------------------------------------------- connecting

    /**
     * Opens a new JDBC connection.
     *
     * <p>The caller owns it and must close it, which in this code base always
     * means a try-with-resources block.</p>
     *
     * @return an open connection
     * @throws SQLException if the driver cannot connect
     */
    public Connection getConnection() throws SQLException {
        ensureDriverLoaded();
        if (user.isEmpty() && password.isEmpty()) {
            return DriverManager.getConnection(url);
        }
        return DriverManager.getConnection(url, user, password);
    }

    /**
     * Creates the table and indexes if they are not there yet, then remembers
     * that it did so subsequent calls are free.
     *
     * <p>Every statement is idempotent ({@code CREATE TABLE IF NOT EXISTS}), so
     * running this on each start-up is safe on an existing database.</p>
     *
     * @throws DataAccessException if the DDL fails
     */
    public void ensureSchema() {
        if (schemaReady) {
            return;
        }
        prepareFileLocation();
        try (Connection connection = getConnection();
             Statement statement = connection.createStatement()) {
            for (String ddl : dialect.schemaStatements()) {
                statement.executeUpdate(ddl);
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not create the employee schema: " + e.getMessage(), e);
        }
        schemaReady = true;
    }

    /**
     * @return a one-line description of the live connection, read back from
     *         {@link DatabaseMetaData} so the banner reports what the driver
     *         actually is rather than what the configuration claims.
     */
    public String describeServer() {
        try (Connection connection = getConnection()) {
            DatabaseMetaData meta = connection.getMetaData();
            return meta.getDatabaseProductName() + " " + meta.getDatabaseProductVersion()
                    + " via " + meta.getDriverName() + " " + meta.getDriverVersion();
        } catch (SQLException e) {
            return "not connected (" + e.getMessage() + ")";
        }
    }

    /**
     * @param table the table name to look for
     * @return {@code true} when the table exists in the current database
     */
    public boolean tableExists(String table) {
        try (Connection connection = getConnection()) {
            DatabaseMetaData meta = connection.getMetaData();
            try (java.sql.ResultSet rs = meta.getTables(null, null, table, new String[] {"TABLE"})) {
                if (rs.next()) {
                    return true;
                }
            }
            // MySQL reports table names in the server's configured case; retry
            // with the upper-case spelling before giving up.
            try (java.sql.ResultSet rs = meta.getTables(null, null, table.toUpperCase(), new String[] {"TABLE"})) {
                return rs.next();
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not inspect the database: " + e.getMessage(), e);
        }
    }

    // -------------------------------------------------------------- helpers

    /**
     * Creates the parent folder of a file-backed SQLite database.
     *
     * <p>The driver happily creates the {@code .db} file but not the directory
     * above it, so {@code jdbc:sqlite:data/employees.db} fails on a fresh clone
     * without this.</p>
     */
    private void prepareFileLocation() {
        if (dialect != Dialect.SQLITE) {
            return;
        }
        String prefix = "jdbc:sqlite:";
        if (!url.startsWith(prefix)) {
            return;
        }
        String file = url.substring(prefix.length());
        if (file.isEmpty() || file.startsWith(":") || file.startsWith("file:")) {
            return; // in-memory or URI form, nothing to create
        }
        int query = file.indexOf('?');
        if (query >= 0) {
            file = file.substring(0, query);
        }
        Path parent = Paths.get(file).toAbsolutePath().getParent();
        if (parent != null && !Files.isDirectory(parent)) {
            try {
                Files.createDirectories(parent);
            } catch (IOException e) {
                throw new DataAccessException("Could not create the database folder " + parent, e);
            }
        }
    }

    /**
     * Nudges the driver class into memory.
     *
     * <p>JDBC 4.0 auto-discovers drivers, so this is belt and braces. It exists
     * only to produce a readable error when the jar is missing from the
     * classpath.</p>
     */
    private void ensureDriverLoaded() throws SQLException {
        try {
            Class.forName(dialect.driverClassName());
        } catch (ClassNotFoundException e) {
            throw new SQLException(
                    "JDBC driver " + dialect.driverClassName() + " is not on the classpath. "
                    + (dialect == Dialect.SQLITE
                        ? "Expected lib/sqlite-jdbc-3.46.1.3.jar."
                        : "Download mysql-connector-j and add it to lib/."), e);
        }
    }

    private static String trimmed(String value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String t = value.trim();
        return t.isEmpty() ? fallback : t;
    }

    @Override
    public String toString() {
        return "Database{" + dialect + ", " + url + '}';
    }
}
