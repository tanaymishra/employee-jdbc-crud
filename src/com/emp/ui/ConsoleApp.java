package com.emp.ui;

import com.emp.dao.DataAccessException;
import com.emp.dao.EmployeeQuery;
import com.emp.dao.EmployeeStats;
import com.emp.db.Database;
import com.emp.model.Department;
import com.emp.model.Employee;
import com.emp.service.EmployeeService;
import com.emp.service.ValidationException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The console front end: a menu-driven CRUD client over {@link EmployeeService}.
 *
 * <p>Two ways to run it.</p>
 * <ul>
 *   <li>{@link #run()} is the interactive menu a person drives.</li>
 *   <li>{@link #runDemo()} is a scripted, non-interactive walk through every
 *       operation. It exists because a screenshot has to be reproducible: the
 *       same command always produces the same output, in labelled sections,
 *       showing the state of the table after each step.</li>
 * </ul>
 *
 * <p>The class holds no business rules. It parses text into values, hands them
 * to the service, and formats whatever comes back or whichever exception is
 * thrown. Reading input through a {@link BufferedReader} rather than a
 * {@code Scanner} means end-of-stream is a plain {@code null} line, so piping a
 * script into the menu exits cleanly instead of throwing
 * {@code NoSuchElementException}.</p>
 */
public final class ConsoleApp {

    private static final String LINE = TableFormatter.repeat('=', 78);
    private static final String THIN = TableFormatter.repeat('-', 78);

    private final EmployeeService service;
    private final Database database;
    private final BufferedReader in;
    private final PrintStream out;

    /**
     * True when input is redirected rather than typed.
     *
     * <p>{@code System.console()} is null exactly then. A real terminal echoes
     * what the user types; a pipe does not, which would otherwise run every
     * prompt together on one line. Echoing the answer ourselves makes a scripted
     * session read like a real one.</p>
     */
    private final boolean echoInput = System.console() == null;

    private boolean running = true;
    private boolean brief;

    /**
     * @param service the business layer to drive
     * @param database used only to describe the connection in the banner
     * @param in where menu input is read from
     * @param out where output is written
     */
    public ConsoleApp(EmployeeService service, Database database, InputStream in, PrintStream out) {
        this.service = service;
        this.database = database;
        this.in = new BufferedReader(new InputStreamReader(in));
        this.out = out;
    }

    /**
     * Switches the demo to its condensed form.
     *
     * <p>A terminal window shows roughly forty lines. The full walkthrough is
     * several hundred, so a screenshot of it captures only the tail. The brief
     * form says the same thing in about thirty lines and stays under 119
     * columns, which is what the screenshots in {@code docs/} use.</p>
     *
     * @param brief {@code true} for the one-screen version
     * @return this app, for chaining
     */
    public ConsoleApp brief(boolean brief) {
        this.brief = brief;
        return this;
    }

    // ---------------------------------------------------------- interactive

    /** Prints the banner and runs the menu until the user chooses to exit. */
    public void run() {
        banner();
        int seeded = service.seedIfEmpty();
        if (seeded > 0) {
            out.println("Seeded " + seeded + " demo employees into an empty table.");
            out.println();
        }
        while (running) {
            printMenu();
            String choice = prompt("Choose an option");
            if (choice == null) {
                out.println();
                out.println("Input stream closed. Goodbye.");
                return;
            }
            out.println();
            dispatch(choice.trim());
        }
    }

    private void printMenu() {
        out.println(THIN);
        out.println("  MAIN MENU                                        employees stored: " + service.count());
        out.println(THIN);
        out.println("   1. Add an employee              6. Update an employee");
        out.println("   2. List all employees           7. Delete an employee");
        out.println("   3. Find by id                   8. Statistics report");
        out.println("   4. Find by employee code        9. Department raise (transaction demo)");
        out.println("   5. Search                       0. Exit");
        out.println(THIN);
    }

    private void dispatch(String choice) {
        try {
            if ("1".equals(choice) || "add".equalsIgnoreCase(choice)) {
                addEmployee();
            } else if ("2".equals(choice) || "list".equalsIgnoreCase(choice)) {
                listAll();
            } else if ("3".equals(choice)) {
                findById();
            } else if ("4".equals(choice)) {
                findByCode();
            } else if ("5".equals(choice) || "search".equalsIgnoreCase(choice)) {
                search();
            } else if ("6".equals(choice)) {
                updateEmployee();
            } else if ("7".equals(choice)) {
                deleteEmployee();
            } else if ("8".equals(choice) || "stats".equalsIgnoreCase(choice)) {
                statistics();
            } else if ("9".equals(choice)) {
                departmentRaise();
            } else if ("0".equals(choice) || "exit".equalsIgnoreCase(choice) || "quit".equalsIgnoreCase(choice)) {
                running = false;
                out.println("Goodbye.");
            } else if (choice.isEmpty()) {
                out.println("Type the number of a menu option.");
            } else {
                out.println("'" + choice + "' is not a menu option. Type a number from 0 to 9.");
            }
        } catch (ValidationException e) {
            printValidationErrors(e);
        } catch (DataAccessException e) {
            out.println("[DATABASE ERROR] " + e.getMessage());
        }
        out.println();
    }

    // ------------------------------------------------------------- commands

    private void addEmployee() throws ValidationException {
        out.println("ADD EMPLOYEE  (press Enter on the employee code to cancel)");
        String code = prompt("  Employee code (e.g. EMP-2001)");
        if (isBlank(code)) {
            out.println("Cancelled.");
            return;
        }
        Employee.Builder b = Employee.builder().empCode(code);
        b.name(orEmpty(prompt("  Full name")));
        b.email(orEmpty(prompt("  Email")));
        b.department(Department.parse(prompt("  Department (" + Department.names() + ")")));
        b.designation(orEmpty(prompt("  Designation")));
        b.salary(parseDouble(prompt("  Salary"), -1d));
        b.hireDate(parseDate(prompt("  Hire date (yyyy-MM-dd)")));
        b.active(!"n".equalsIgnoreCase(orEmpty(prompt("  Active? [Y/n]")).trim()));

        Employee stored = service.add(b.build());
        out.println();
        out.println("[OK] Inserted. The database generated id " + stored.getId() + ".");
        printOne(stored);
    }

    private void listAll() {
        List<Employee> all = service.findAll();
        out.println("ALL EMPLOYEES  (" + all.size() + " rows, ordered by id)");
        printTable(all);
    }

    private void findById() {
        int id = (int) parseDouble(prompt("  Employee id"), -1d);
        Employee found = id > 0 ? service.findById(id) : null;
        if (found == null) {
            out.println("No employee has id " + id + ".");
            return;
        }
        printOne(found);
    }

    private void findByCode() {
        String code = prompt("  Employee code");
        Employee found = service.findByEmpCode(code);
        if (found == null) {
            out.println("No employee has code '" + orEmpty(code) + "'.");
            return;
        }
        printOne(found);
    }

    private void search() throws ValidationException {
        out.println("SEARCH  (press Enter to skip a filter)");
        EmployeeQuery.Builder q = EmployeeQuery.builder();
        q.keyword(prompt("  Text in code, name, email or designation"));
        String dept = prompt("  Department (" + Department.names() + ")");
        if (!isBlank(dept)) {
            Department parsed = Department.parse(dept);
            if (parsed == null) {
                out.println("  '" + dept.trim() + "' is not a department; ignoring that filter.");
            }
            q.department(parsed);
        }
        Double min = parseOptionalDouble(prompt("  Minimum salary"));
        Double max = parseOptionalDouble(prompt("  Maximum salary"));
        q.minSalary(min).maxSalary(max);
        String active = orEmpty(prompt("  Active only? [y/N]")).trim();
        if ("y".equalsIgnoreCase(active)) {
            q.activeOnly(Boolean.TRUE);
        }

        EmployeeQuery query = q.build();
        List<Employee> results = service.search(query);
        out.println();
        out.println("Filter: " + query.describe());
        out.println("Matches: " + results.size());
        printTable(results);
    }

    private void updateEmployee() throws ValidationException {
        String key = prompt("  Employee id or code to update");
        Employee current = resolve(key);
        if (current == null) {
            out.println("No employee matches '" + orEmpty(key) + "'.");
            return;
        }
        printOne(current);
        out.println("Press Enter to keep the current value.");

        Employee.Builder b = current.toBuilder();
        String v;
        v = prompt("  Employee code [" + current.getEmpCode() + "]");
        if (!isBlank(v)) {
            b.empCode(v.trim());
        }
        v = prompt("  Full name [" + current.getName() + "]");
        if (!isBlank(v)) {
            b.name(v.trim());
        }
        v = prompt("  Email [" + current.getEmail() + "]");
        if (!isBlank(v)) {
            b.email(v.trim());
        }
        v = prompt("  Department [" + current.getDepartment().name() + "]");
        if (!isBlank(v)) {
            Department parsed = Department.parse(v);
            if (parsed == null) {
                out.println("  '" + v.trim() + "' is not a department; keeping " + current.getDepartment().name() + ".");
            } else {
                b.department(parsed);
            }
        }
        v = prompt("  Designation [" + current.getDesignation() + "]");
        if (!isBlank(v)) {
            b.designation(v.trim());
        }
        v = prompt("  Salary [" + money(current.getSalary()) + "]");
        if (!isBlank(v)) {
            b.salary(parseDouble(v, -1d));
        }
        v = prompt("  Hire date [" + current.getHireDate() + "]");
        if (!isBlank(v)) {
            b.hireDate(parseDate(v));
        }
        v = prompt("  Active [" + (current.isActive() ? "yes" : "no") + "] (y/n)");
        if (!isBlank(v)) {
            b.active("y".equalsIgnoreCase(v.trim()) || "yes".equalsIgnoreCase(v.trim()));
        }

        Employee saved = service.update(b.build());
        out.println();
        out.println("[OK] Row " + saved.getId() + " updated.");
        printOne(saved);
    }

    private void deleteEmployee() {
        String key = prompt("  Employee id or code to delete");
        Employee current = resolve(key);
        if (current == null) {
            out.println("No employee matches '" + orEmpty(key) + "'.");
            return;
        }
        printOne(current);
        String confirm = orEmpty(prompt("  Delete this employee permanently? [y/N]")).trim();
        if (!"y".equalsIgnoreCase(confirm) && !"yes".equalsIgnoreCase(confirm)) {
            out.println("Cancelled. Nothing was deleted.");
            return;
        }
        if (service.delete(current.getId())) {
            out.println("[OK] Deleted " + current.getEmpCode() + " (id " + current.getId() + ").");
        } else {
            out.println("Nothing was deleted; the row may have been removed already.");
        }
    }

    private void statistics() {
        printStats(service.stats());
    }

    private void departmentRaise() throws ValidationException {
        out.println("DEPARTMENT RAISE  (runs as one transaction, rolled back if the ceiling is broken)");
        Department department = Department.parse(prompt("  Department (" + Department.names() + ")"));
        double percent = parseDouble(prompt("  Raise percent (e.g. 7.5)"), -1d);
        double ceiling = parseDouble(prompt("  Salary ceiling nobody may exceed"), -1d);
        int updated = service.applyRaise(department, percent, ceiling);
        out.println();
        if (updated == 0) {
            out.println("[ROLLED BACK] No salary changed. Either the department is empty, or applying");
            out.println("              the raise would have pushed someone above " + money(ceiling) + ".");
        } else {
            out.println("[COMMITTED] " + updated + (updated == 1 ? " salary" : " salaries")
                    + " raised by " + percent + " percent.");
        }
    }

    // ------------------------------------------------------------ demo mode

    /**
     * Runs a scripted tour of every CRUD operation with no user input.
     *
     * <p>The table is cleared and reseeded first so the output is identical on
     * every run, which is what makes it usable as a screenshot.</p>
     */
    public void runDemo() {
        if (brief) {
            runBriefTour();
            return;
        }
        banner();
        try {
            demoReset();
            demoCreate();
            demoRead();
            demoUpdate();
            demoTransaction();
            demoValidation();
            demoDelete();
            demoStatistics();
        } catch (ValidationException e) {
            out.println();
            out.println("[UNEXPECTED VALIDATION FAILURE]");
            printValidationErrors(e);
        }
        out.println();
        out.println(LINE);
        out.println("  DEMO COMPLETE. Run 'run.bat' with no arguments for the interactive menu,");
        out.println("  or 'run.bat --dump' to inspect the database itself.");
        out.println(LINE);
    }

    /**
     * The one-screen version of {@link #runDemo()}: the same eight operations,
     * one line of evidence each, then the resulting table and totals.
     */
    private void runBriefTour() {
        service.deleteAll();
        int seeded = 0;
        try {
            seeded = service.addAll(EmployeeService.demoEmployees()).size();
        } catch (ValidationException e) {
            out.println("  [UNEXPECTED VALIDATION FAILURE] " + e.getMessage());
        }
        out.println(LINE);
        out.println("  EMPLOYEE MANAGEMENT SYSTEM  -  JDBC CRUD DEMO  (brief; "
                + seeded + " rows seeded in one transaction)");
        out.println("  " + database.dialect().name() + "  |  " + database.url()
                + "  |  " + database.describeServer());
        out.println(LINE);
        try {
            Employee stored = service.add(Employee.builder()
                    .empCode("EMP-2001").name("Nikhil Menon").email("nikhil@acme.com")
                    .department(Department.ENGINEERING).designation("Database Engineer")
                    .salary(97500d).hireDate(LocalDate.of(2024, 5, 6)).build());
            line("CREATE", "INSERT ... getGeneratedKeys()", "new id " + stored.getId());

            Employee read = service.findById(stored.getId());
            line("READ", "SELECT ... WHERE id = " + stored.getId(),
                    read.getName() + ", " + read.getDesignation());

            Employee raised = service.update(read.toBuilder()
                    .designation("Senior Database Engineer").salary(112000d).build());
            line("UPDATE", "UPDATE ... WHERE id = " + raised.getId(),
                    money(read.getSalary()) + " to " + money(raised.getSalary()));

            int committed = service.applyRaise(Department.SUPPORT, 10d, 200000d);
            line("TXN OK", "applyRaise(SUPPORT, 10%, cap 200000)", "COMMITTED, " + committed + " row");

            int rolled = service.applyRaise(Department.SALES, 25d, 100000d);
            line("TXN NO", "applyRaise(SALES, 25%, cap 100000)", "ROLLED BACK, " + rolled + " rows");

            try {
                service.add(Employee.builder().empCode("bad!").name("7").email("nope")
                        .department(Department.HR).designation("X").salary(-1d)
                        .hireDate(LocalDate.now().plusYears(1)).build());
                line("VALIDATE", "add(invalid record)", "UNEXPECTEDLY ACCEPTED");
            } catch (ValidationException e) {
                line("VALIDATE", "add(invalid record)", "rejected, " + e.getErrorCount() + " problems listed");
            }

            long before = service.count();
            service.delete(stored.getId());
            line("DELETE", "DELETE FROM employee WHERE id = " + stored.getId(),
                    before + " rows to " + service.count() + " rows");
        } catch (ValidationException e) {
            out.println("  [UNEXPECTED VALIDATION FAILURE] " + e.getMessage());
        }

        printTable(service.findAll());

        EmployeeStats stats = service.stats();
        out.println("  TOTALS: " + stats.getTotal() + " employees"
                + " | average " + money(stats.getAverageSalary())
                + " | lowest " + money(stats.getMinSalary())
                + " | highest " + money(stats.getMaxSalary())
                + " | payroll " + money(stats.getTotalPayroll()));
        StringBuilder heads = new StringBuilder("  HEADCOUNT: ");
        boolean first = true;
        for (Map.Entry<Department, Long> entry : stats.getHeadcountByDepartment().entrySet()) {
            if (!first) {
                heads.append(", ");
            }
            heads.append(entry.getKey().label()).append(' ').append(entry.getValue());
            first = false;
        }
        out.println(heads.toString());
    }

    /** One evidence line of the brief tour, in three aligned columns. */
    private void line(String label, String operation, String result) {
        out.printf("  %-9s %-44s -> %s%n", label, operation, result);
    }

    private void demoReset() throws ValidationException {
        step(0, "SET UP: start from a known state");
        int removed = service.deleteAll();
        out.println("  Cleared " + removed + " existing rows (DELETE FROM employee).");
        int seeded = service.addAll(EmployeeService.demoEmployees()).size();
        out.println("  Inserted " + seeded + " demo employees in ONE transaction.");
        out.println();
        printTable(service.findAll());
    }

    private void demoCreate() throws ValidationException {
        step(1, "CREATE: INSERT ... VALUES (?, ?, ...) with getGeneratedKeys()");
        Employee draft = Employee.builder()
                .empCode("EMP-2001")
                .name("Nikhil Menon")
                .email("nikhil@acme.com")
                .department(Department.ENGINEERING)
                .designation("Database Engineer")
                .salary(97500d)
                .hireDate(LocalDate.of(2024, 5, 6))
                .active(true)
                .build();
        out.println("  Before insert, the in-memory record has id " + draft.getId() + " (unsaved).");
        Employee stored = service.add(draft);
        out.println("  After insert, the database assigned id " + stored.getId() + ".");
        out.println();
        printOne(stored);
        out.println("  Row count is now " + service.count() + ".");
    }

    private void demoRead() throws ValidationException {
        step(2, "READ: SELECT by primary key, by business key, and filtered");

        out.println("  a) findById(1)");
        printOne(service.findById(1));

        out.println("  b) findByEmpCode(\"EMP-2001\")");
        printOne(service.findByEmpCode("EMP-2001"));

        out.println("  c) findById(9999) for a row that does not exist");
        out.println("     result: " + (service.findById(9999) == null ? "null (no such employee)" : "found"));
        out.println();

        EmployeeQuery byDept = EmployeeQuery.builder().department(Department.ENGINEERING).build();
        out.println("  d) search: " + byDept.describe());
        printTable(service.search(byDept));

        EmployeeQuery byRange = EmployeeQuery.builder()
                .minSalary(Double.valueOf(70000d))
                .maxSalary(Double.valueOf(100000d))
                .build();
        out.println("  e) search: " + byRange.describe());
        printTable(service.search(byRange));

        EmployeeQuery byKeyword = EmployeeQuery.builder().keyword("manager").build();
        out.println("  f) search: " + byKeyword.describe());
        printTable(service.search(byKeyword));

        EmployeeQuery injection = EmployeeQuery.builder().keyword("'; DROP TABLE employee; --").build();
        out.println("  g) search: " + injection.describe());
        out.println("     The keyword is bound to a '?' placeholder, so it is searched for");
        out.println("     literally rather than executed.");
        out.println("     matches: " + service.search(injection).size()
                + ", table still holds " + service.count() + " rows.");
    }

    private void demoUpdate() throws ValidationException {
        step(3, "UPDATE: UPDATE employee SET ... WHERE id = ?");
        Employee before = service.findByEmpCode("EMP-2001");
        out.println("  Before:");
        printOne(before);

        Employee after = service.update(before.toBuilder()
                .designation("Senior Database Engineer")
                .salary(112000d)
                .build());
        out.println("  After a promotion (designation and salary changed):");
        printOne(after);

        out.println("  Read straight back from the database to prove it was persisted:");
        printOne(service.findById(after.getId()));
    }

    private void demoTransaction() throws ValidationException {
        step(4, "TRANSACTIONS: setAutoCommit(false), commit() and rollback()");

        long before = service.count();
        out.println("  a) A batch insert where the LAST row duplicates an existing employee code.");
        out.println("     Rows before the attempt: " + before);
        List<Employee> batch = new ArrayList<Employee>();
        batch.add(Employee.builder().empCode("EMP-3001").name("Test One")
                .email("test.one@acme.com").department(Department.SALES)
                .designation("Sales Associate").salary(51000d)
                .hireDate(LocalDate.of(2024, 1, 8)).build());
        batch.add(Employee.builder().empCode("EMP-1001").name("Clashing Code")
                .email("clash@acme.com").department(Department.SALES)
                .designation("Sales Associate").salary(52000d)
                .hireDate(LocalDate.of(2024, 1, 9)).build());
        try {
            service.addAll(batch);
            out.println("     UNEXPECTED: the batch was accepted.");
        } catch (ValidationException e) {
            out.println("     Rejected before any SQL ran, by the service uniqueness check:");
            for (Map.Entry<String, String> entry : e.getErrors().entrySet()) {
                out.println("       " + entry.getKey() + ": " + entry.getValue());
            }
        }
        out.println("     Rows after the attempt: " + service.count() + " (unchanged).");
        out.println("     Note: the UNIQUE constraint in the database is the real guarantee. If a");
        out.println("     duplicate did reach JdbcEmployeeDao.insertAll, the whole batch would be");
        out.println("     rolled back, which the test suite exercises directly.");
        out.println();

        out.println("  b) A department raise that fits under the ceiling: expect COMMIT.");
        printSalaries(Department.SUPPORT);
        int raised = service.applyRaise(Department.SUPPORT, 10d, 200000d);
        out.println("     applyRaise(SUPPORT, 10%, ceiling 200000) updated " + raised + " row(s).");
        printSalaries(Department.SUPPORT);
        out.println();

        out.println("  c) The same call with a ceiling the raise would break: expect ROLLBACK.");
        printSalaries(Department.SALES);
        int rolled = service.applyRaise(Department.SALES, 25d, 100000d);
        out.println("     applyRaise(SALES, 25%, ceiling 100000) updated " + rolled + " row(s).");
        out.println("     The UPDATE statements ran, the verification query failed, and the whole");
        out.println("     transaction was rolled back. Salaries are untouched:");
        printSalaries(Department.SALES);
    }

    private void demoValidation() {
        step(5, "VALIDATION: every problem reported at once");
        Employee bad = Employee.builder()
                .empCode("nope!")
                .name("7")
                .email("not-an-email")
                .department(Department.FINANCE)
                .designation("X")
                .salary(-100d)
                .hireDate(LocalDate.now().plusYears(1))
                .build();
        out.println("  Attempting to add a record with six bad fields at once.");
        try {
            service.add(bad);
            out.println("  UNEXPECTED: the record was accepted.");
        } catch (ValidationException e) {
            printValidationErrors(e);
        }
        out.println("  Row count is still " + service.count() + ".");
    }

    private void demoDelete() {
        step(6, "DELETE: DELETE FROM employee WHERE id = ?");
        Employee target = service.findByEmpCode("EMP-2001");
        out.println("  Deleting " + target.getEmpCode() + " (id " + target.getId() + ").");
        out.println("  Rows before: " + service.count());
        boolean removed = service.delete(target.getId());
        out.println("  delete(" + target.getId() + ") returned " + removed + ".");
        out.println("  Rows after: " + service.count());
        out.println("  findById(" + target.getId() + ") now returns "
                + (service.findById(target.getId()) == null ? "null" : "a row (unexpected)") + ".");
        out.println();
        out.println("  Deleting an id that does not exist returns false rather than throwing:");
        out.println("  delete(9999) returned " + service.delete(9999) + ".");
        out.println();
        printTable(service.findAll());
    }

    private void demoStatistics() {
        step(7, "AGGREGATE REPORT: COUNT, AVG, MIN, MAX and GROUP BY, computed in SQL");
        printStats(service.stats());
    }

    private void printSalaries(Department department) {
        try {
            List<Employee> people = service.search(
                    EmployeeQuery.builder().department(department).build());
            StringBuilder sb = new StringBuilder("     " + department.name() + " salaries: ");
            if (people.isEmpty()) {
                sb.append("(nobody)");
            }
            for (int i = 0; i < people.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(people.get(i).getEmpCode()).append('=').append(money(people.get(i).getSalary()));
            }
            out.println(sb.toString());
        } catch (ValidationException e) {
            out.println("     (could not read salaries: " + e.getMessage() + ")");
        }
    }

    // -------------------------------------------------------------- output

    /** Prints the start-up banner, including what the driver says it is. */
    public void banner() {
        out.println();
        out.println(LINE);
        out.println("  EMPLOYEE MANAGEMENT SYSTEM  -  JDBC CRUD DEMONSTRATION");
        out.println(LINE);
        out.println("  Dialect  : " + database.dialect().name()
                + "   (switch to MYSQL by editing db.properties only)");
        out.println("  JDBC URL : " + database.url());
        out.println("  Config   : " + database.configSource());
        out.println("  Server   : " + database.describeServer());
        out.println(LINE);
        out.println();
    }

    /**
     * Renders a list of employees as a table.
     *
     * @param employees the rows to show
     */
    public void printTable(List<Employee> employees) {
        TableFormatter t = new TableFormatter()
                .column("ID", TableFormatter.Align.RIGHT)
                .column("CODE")
                .column("NAME")
                .column("DEPARTMENT")
                .column("DESIGNATION")
                .column("SALARY", TableFormatter.Align.RIGHT)
                .column("HIRED")
                .column("STATUS")
                .emptyMessage("  (no employees matched)");
        for (Employee e : employees) {
            t.row(Integer.valueOf(e.getId()),
                    e.getEmpCode(),
                    e.getName(),
                    e.getDepartment().label(),
                    e.getDesignation(),
                    money(e.getSalary()),
                    e.getHireDate() == null ? "-" : e.getHireDate().toString(),
                    e.isActive() ? "active" : "inactive");
        }
        t.print(out);
        out.println();
    }

    /**
     * Renders one employee as a two-column detail table.
     *
     * @param e the employee, may be {@code null}
     */
    public void printOne(Employee e) {
        if (e == null) {
            out.println("  (no such employee)");
            out.println();
            return;
        }
        TableFormatter t = new TableFormatter().column("FIELD").column("VALUE");
        t.row("id", Integer.valueOf(e.getId()));
        t.row("emp_code", e.getEmpCode());
        t.row("name", e.getName());
        t.row("email", e.getEmail());
        t.row("department", e.getDepartment().name() + " (" + e.getDepartment().label() + ")");
        t.row("designation", e.getDesignation());
        t.row("salary", money(e.getSalary()) + "  [" + e.salaryBand() + "]");
        t.row("hire_date", e.getHireDate() == null ? "-" : e.getHireDate().toString());
        t.row("years of service", e.getHireDate() == null
                ? "-" : String.valueOf(e.yearsOfServiceOn(LocalDate.now())));
        t.row("active", e.isActive() ? "yes" : "no");
        t.print(out);
        out.println();
    }

    /**
     * Renders the aggregate report.
     *
     * @param stats the figures to show
     */
    public void printStats(EmployeeStats stats) {
        out.println("STATISTICS");
        TableFormatter summary = new TableFormatter()
                .column("MEASURE")
                .column("VALUE", TableFormatter.Align.RIGHT);
        summary.row("Total employees", Long.valueOf(stats.getTotal()));
        summary.row("Active", Long.valueOf(stats.getActiveCount()));
        summary.row("Inactive", Long.valueOf(stats.getInactiveCount()));
        summary.row("Average salary", money(stats.getAverageSalary()));
        summary.row("Lowest salary", money(stats.getMinSalary()));
        summary.row("Highest salary", money(stats.getMaxSalary()));
        summary.row("Total payroll", money(stats.getTotalPayroll()));
        summary.print(out);
        out.println();

        TableFormatter byDept = new TableFormatter()
                .column("DEPARTMENT")
                .column("HEADCOUNT", TableFormatter.Align.RIGHT)
                .column("SHARE", TableFormatter.Align.RIGHT)
                .column("BAR")
                .emptyMessage("  (no employees yet)");
        long total = Math.max(1L, stats.getTotal());
        for (Map.Entry<Department, Long> entry : stats.getHeadcountByDepartment().entrySet()) {
            long headcount = entry.getValue().longValue();
            double share = 100d * headcount / total;
            byDept.row(entry.getKey().label(),
                    Long.valueOf(headcount),
                    String.format(Locale.ROOT, "%.1f%%", Double.valueOf(share)),
                    TableFormatter.repeat('#', (int) Math.round(share / 4d)));
        }
        byDept.print(out);
        out.println();
    }

    private void printValidationErrors(ValidationException e) {
        out.println("  [VALIDATION FAILED] " + e.getErrorCount()
                + (e.getErrorCount() == 1 ? " problem:" : " problems:"));
        TableFormatter t = new TableFormatter().column("FIELD").column("PROBLEM");
        for (Map.Entry<String, String> entry : e.getErrors().entrySet()) {
            t.row(entry.getKey(), entry.getValue());
        }
        t.print(out);
        out.println();
    }

    private void step(int number, String title) {
        out.println();
        out.println(LINE);
        out.println("  STEP " + number + ".  " + title);
        out.println(LINE);
    }

    // --------------------------------------------------------------- input

    /**
     * @param label the prompt text
     * @return the line the user typed, or {@code null} at end of input
     */
    private String prompt(String label) {
        out.print(label + ": ");
        out.flush();
        try {
            String line = in.readLine();
            if (line == null) {
                running = false;
                out.println();
                return null;
            }
            if (echoInput) {
                out.println(line);
            }
            return line;
        } catch (IOException e) {
            running = false;
            return null;
        }
    }

    private Employee resolve(String key) {
        if (isBlank(key)) {
            return null;
        }
        String trimmed = key.trim();
        try {
            int id = Integer.parseInt(trimmed);
            Employee byId = service.findById(id);
            if (byId != null) {
                return byId;
            }
        } catch (NumberFormatException ignored) {
            // Not a number, so treat it as an employee code.
        }
        return service.findByEmpCode(trimmed);
    }

    private static String money(double value) {
        return String.format(Locale.ROOT, "%,.2f", Double.valueOf(value));
    }

    private static double parseDouble(String text, double fallback) {
        if (isBlank(text)) {
            return fallback;
        }
        try {
            return Double.parseDouble(text.trim().replace(",", ""));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Double parseOptionalDouble(String text) {
        if (isBlank(text)) {
            return null;
        }
        try {
            return Double.valueOf(text.trim().replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate parseDate(String text) {
        if (isBlank(text)) {
            return null;
        }
        try {
            return LocalDate.parse(text.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
