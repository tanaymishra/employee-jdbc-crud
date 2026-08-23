package com.emp;

import com.emp.dao.DataAccessException;
import com.emp.dao.EmployeeDao;
import com.emp.dao.JdbcEmployeeDao;
import com.emp.db.Database;
import com.emp.db.DbInspector;
import com.emp.db.Dialect;
import com.emp.service.EmployeeService;
import com.emp.ui.ConsoleApp;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Entry point and command-line parsing.
 *
 * <p>This is also the only place where the concrete implementations are chosen:
 * a {@link Database} is built from configuration, wrapped in a
 * {@link JdbcEmployeeDao}, wrapped in an {@link EmployeeService}, wrapped in a
 * {@link ConsoleApp}. Nothing below this file knows which class it is really
 * talking to, which is the whole point of the interface in the middle.</p>
 *
 * <pre>
 *   run.bat                 interactive menu
 *   run.bat --demo          scripted CRUD walkthrough, no input needed
 *   run.bat --dump          print the live schema and every row
 *   run.bat --reset         clear the table and reseed the demo data
 *   run.bat --config FILE   use a different properties file
 *   run.bat --db URL        override the JDBC URL for one run
 *   run.bat --help          usage
 * </pre>
 */
public final class Main {

    private static final String VERSION = "1.0";

    private Main() {
    }

    public static void main(String[] args) {
        Options options;
        try {
            options = Options.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println("[USAGE ERROR] " + e.getMessage());
            System.err.println();
            printUsage();
            System.exit(2);
            return;
        }

        if (options.help) {
            printUsage();
            return;
        }
        if (options.version) {
            System.out.println("Employee JDBC CRUD " + VERSION);
            return;
        }

        try {
            Database database = buildDatabase(options);
            database.ensureSchema();

            if (options.dump) {
                new DbInspector(database).report(System.out, options.brief);
                return;
            }

            EmployeeDao dao = new JdbcEmployeeDao(database);
            EmployeeService service = new EmployeeService(dao);

            if (options.reset) {
                int removed = service.deleteAll();
                int seeded = service.seedIfEmpty();
                System.out.println("Removed " + removed + " rows and reseeded " + seeded + " demo employees.");
                return;
            }

            ConsoleApp app = new ConsoleApp(service, database, System.in, System.out)
                    .brief(options.brief);
            if (options.demo) {
                app.runDemo();
            } else {
                app.run();
            }
        } catch (DataAccessException e) {
            System.err.println();
            System.err.println("[DATABASE ERROR] " + e.getMessage());
            if (e.getCause() != null) {
                System.err.println("        caused by: " + e.getCause());
            }
            System.err.println();
            System.err.println("Check db.properties, and that the driver jar is on the classpath.");
            System.exit(1);
        } catch (RuntimeException e) {
            System.err.println();
            System.err.println("[UNEXPECTED ERROR] " + e);
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    /**
     * Builds the database handle, letting {@code --db} override whatever the
     * properties file says. Handy for pointing one run at a scratch file
     * without editing configuration.
     */
    private static Database buildDatabase(Options options) {
        if (options.url != null) {
            Dialect dialect = Dialect.fromUrl(options.url);
            if (dialect == null) {
                throw new DataAccessException("Cannot infer a dialect from the URL '" + options.url
                        + "'. Use a jdbc:sqlite: or jdbc:mysql: URL.");
            }
            return Database.of(options.url, dialect);
        }
        return Database.fromProperties(options.config);
    }

    private static void printUsage() {
        System.out.println();
        System.out.println("Employee JDBC CRUD " + VERSION);
        System.out.println("A Java + JDBC application performing CRUD on an Employee table.");
        System.out.println();
        System.out.println("Usage: run.bat [options]");
        System.out.println();
        System.out.println("  (no options)        Start the interactive menu.");
        System.out.println("  --demo              Run a scripted walkthrough of every CRUD operation.");
        System.out.println("  --dump              Print the live schema and every row, then exit.");
        System.out.println("  --reset             Clear the table and reseed the demo employees.");
        System.out.println("  --brief             With --demo or --dump: condense the output so it");
        System.out.println("                      fits on one terminal screen.");
        System.out.println("  --config FILE       Read connection settings from FILE.");
        System.out.println("  --db URL            Override the JDBC URL for this run.");
        System.out.println("  -h, --help          Show this message.");
        System.out.println("  -v, --version       Show the version.");
        System.out.println();
        System.out.println("The database is chosen in db.properties. It ships pointing at SQLite so");
        System.out.println("the program runs with no setup; the MySQL settings are in the same file,");
        System.out.println("commented out. No Java source changes are needed to switch.");
        System.out.println();
    }

    /** Parsed command line. */
    private static final class Options {

        private boolean help;
        private boolean version;
        private boolean demo;
        private boolean dump;
        private boolean reset;
        private boolean brief;
        private Path config;
        private String url;

        static Options parse(String[] args) {
            Options o = new Options();
            if (args == null) {
                return o;
            }
            for (int i = 0; i < args.length; i++) {
                String arg = args[i] == null ? "" : args[i].trim();
                if (arg.isEmpty()) {
                    continue;
                }
                String value = null;
                int eq = arg.indexOf('=');
                if (eq > 0) {
                    value = arg.substring(eq + 1);
                    arg = arg.substring(0, eq);
                }

                if ("-h".equals(arg) || "--help".equals(arg) || "/?".equals(arg)) {
                    o.help = true;
                } else if ("-v".equals(arg) || "--version".equals(arg)) {
                    o.version = true;
                } else if ("--demo".equals(arg)) {
                    o.demo = true;
                } else if ("--dump".equals(arg)) {
                    o.dump = true;
                } else if ("--reset".equals(arg)) {
                    o.reset = true;
                } else if ("--brief".equals(arg)) {
                    o.brief = true;
                } else if ("--config".equals(arg)) {
                    String path = value != null ? value : next(args, ++i, "--config needs a file path");
                    o.config = Paths.get(path);
                } else if ("--db".equals(arg)) {
                    o.url = value != null ? value : next(args, ++i, "--db needs a JDBC URL");
                } else {
                    throw new IllegalArgumentException("Unknown option '" + arg + "'.");
                }
            }
            return o;
        }

        private static String next(String[] args, int index, String message) {
            if (index >= args.length || args[index] == null || args[index].trim().isEmpty()) {
                throw new IllegalArgumentException(message);
            }
            return args[index].trim();
        }
    }
}
