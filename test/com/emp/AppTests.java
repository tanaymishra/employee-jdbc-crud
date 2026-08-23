package com.emp;

import com.emp.dao.DataAccessException;
import com.emp.dao.DuplicateKeyException;
import com.emp.dao.EmployeeDao;
import com.emp.dao.EmployeeQuery;
import com.emp.dao.EmployeeStats;
import com.emp.dao.JdbcEmployeeDao;
import com.emp.db.Database;
import com.emp.db.Dialect;
import com.emp.model.Department;
import com.emp.model.Employee;
import com.emp.service.EmployeeService;
import com.emp.service.ValidationException;
import com.emp.ui.TableFormatter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * A dependency-free test suite.
 *
 * <p>The project ships without a build tool, so instead of pulling in JUnit the
 * suite is a plain {@code main} with a handful of assertion helpers. Run it with
 * {@code test.bat} (or {@code ./run.sh --test}); a non-zero exit status means
 * something failed.</p>
 *
 * <p>Every test that touches storage creates its own SQLite file under the
 * system temp directory, so the tests are order-independent and none of them can
 * see another's rows. Nothing here writes to {@code data/employees.db}.</p>
 */
public final class AppTests {

    private static int passed;
    private static int failed;

    private AppTests() {
    }

    public static void main(String[] args) throws Exception {
        banner("Dialect and configuration");
        dialectParsesNamesAndUrls();
        dialectDdlUsesTheRightIdentitySyntax();
        dialectRecognisesUniqueViolations();
        databaseReadsProperties();

        banner("Schema creation");
        schemaIsCreatedOnFirstUse();
        schemaCreationIsIdempotent();
        schemaHasTheExpectedColumns();

        banner("Create and generated keys");
        insertReturnsGeneratedId();
        insertedIdsIncrease();
        insertPersistsEveryColumn();

        banner("Read");
        findByIdReturnsTheRow();
        findByIdReturnsNullWhenAbsent();
        findByEmpCodeIsCaseInsensitive();
        findAllIsOrderedById();
        countMatchesRowsInserted();

        banner("Update");
        updateChangesStoredValues();
        updateReturnsFalseForUnknownId();
        updateKeepsTheGeneratedId();

        banner("Delete");
        deleteRemovesTheRow();
        deleteReturnsFalseForUnknownId();
        deleteAllEmptiesTheTable();

        banner("Uniqueness");
        daoRejectsDuplicateEmpCode();
        serviceRejectsDuplicateEmpCode();
        serviceRejectsDuplicateEmail();
        updateMayKeepItsOwnEmpCode();

        banner("Search");
        searchByDepartment();
        searchBySalaryRange();
        searchByKeywordAcrossColumns();
        searchByActiveFlag();
        searchCombinesFiltersWithAnd();
        emptyQueryReturnsEverything();
        searchTreatsSqlAsData();
        searchRejectsInsideOutSalaryRange();

        banner("Transactions");
        batchInsertCommitsAllRows();
        batchInsertRollsBackOnDuplicate();
        raiseCommitsWhenUnderTheCeiling();
        raiseRollsBackWhenOverTheCeiling();
        raiseOnEmptyDepartmentChangesNothing();

        banner("Validation");
        validationReportsEveryProblemAtOnce();
        validationRejectsBadEmpCode();
        validationRejectsBadEmail();
        validationRejectsBadSalary();
        validationRejectsFutureHireDate();
        validationAcceptsAGoodRecord();
        serviceTrimsAndNormalises();

        banner("Statistics");
        statsComputeAggregates();
        statsGroupHeadcountByDepartment();
        statsOfAnEmptyTableAreZero();

        banner("Model and formatting");
        builderProducesIndependentCopies();
        salaryBandsMatchSalary();
        yearsOfServiceIsComputed();
        departmentParsesLoosely();
        tableFormatterAlignsColumns();
        tableFormatterHandlesNoRows();

        banner("Persistence");
        rowsSurviveReopeningTheDatabase();

        System.out.println();
        System.out.println("------------------------------------------------");
        System.out.println("  assertions: " + (passed + failed)
                + "    passed: " + passed + "    failed: " + failed);
        System.out.println("------------------------------------------------");
        System.exit(failed == 0 ? 0 : 1);
    }

    // -------------------------------------------- dialect and configuration

    private static void dialectParsesNamesAndUrls() {
        check("parse(\"sqlite\") is SQLITE", Dialect.parse("sqlite", null) == Dialect.SQLITE);
        check("parse(\" MySQL \") is MYSQL", Dialect.parse(" MySQL ", null) == Dialect.MYSQL);
        check("parse of nonsense falls back", Dialect.parse("oracle", Dialect.SQLITE) == Dialect.SQLITE);
        check("fromUrl of a sqlite URL", Dialect.fromUrl("jdbc:sqlite:data/x.db") == Dialect.SQLITE);
        check("fromUrl of a mysql URL", Dialect.fromUrl("jdbc:mysql://localhost/db") == Dialect.MYSQL);
        check("fromUrl of an unknown URL is null", Dialect.fromUrl("jdbc:h2:mem:x") == null);
    }

    private static void dialectDdlUsesTheRightIdentitySyntax() {
        String sqlite = String.join(" ", Dialect.SQLITE.schemaStatements());
        String mysql = String.join(" ", Dialect.MYSQL.schemaStatements());
        check("SQLite DDL uses AUTOINCREMENT", sqlite.contains("AUTOINCREMENT"));
        check("SQLite DDL uses TEXT columns", sqlite.contains("TEXT"));
        check("MySQL DDL uses AUTO_INCREMENT", mysql.contains("AUTO_INCREMENT"));
        check("MySQL DDL uses sized VARCHAR", mysql.contains("VARCHAR(120)"));
        check("MySQL DDL uses DECIMAL for money", mysql.contains("DECIMAL(12,2)"));
        check("both dialects declare emp_code UNIQUE",
                sqlite.contains("UNIQUE") && mysql.contains("UNIQUE"));
        check("only MySQL has a native DATE type",
                Dialect.MYSQL.hasNativeDateType() && !Dialect.SQLITE.hasNativeDateType());
    }

    private static void dialectRecognisesUniqueViolations() {
        // SQLite: error code 19, SQLState null.
        SQLException sqliteError = new SQLException("UNIQUE constraint failed: employee.emp_code", null, 19);
        check("SQLite constraint code 19 is a unique violation",
                Dialect.SQLITE.isUniqueViolation(sqliteError));
        // MySQL: error code 1062, SQLState 23000.
        SQLException mysqlError = new SQLException("Duplicate entry 'EMP-1' for key 'uq'", "23000", 1062);
        check("MySQL error 1062 is a unique violation", Dialect.MYSQL.isUniqueViolation(mysqlError));
        check("MySQL SQLState 23000 alone is enough",
                Dialect.MYSQL.isUniqueViolation(new SQLException("dup", "23000", 0)));
        SQLException unrelated = new SQLException("disk full", "HY000", 13);
        check("an unrelated SQLite error is not a unique violation",
                !Dialect.SQLITE.isUniqueViolation(unrelated));
        check("an unrelated MySQL error is not a unique violation",
                !Dialect.MYSQL.isUniqueViolation(unrelated));
    }

    private static void databaseReadsProperties() throws IOException {
        Path file = tempDir("config").resolve("db.properties");
        Files.write(file, Arrays.asList(
                "db.dialect=sqlite",
                "db.url=jdbc:sqlite:" + forward(file.getParent().resolve("cfg.db")),
                "db.user=",
                "db.password="));
        Database db = Database.fromProperties(file);
        check("dialect comes from the file", db.dialect() == Dialect.SQLITE);
        check("url comes from the file", db.url().startsWith("jdbc:sqlite:"));
        checkEquals("config source is the file path", file.toAbsolutePath().toString(), db.configSource());
        db.ensureSchema();
        check("the configured database really opens",
                db.describeServer().toLowerCase().contains("sqlite"));

        boolean threw = false;
        try {
            Database.fromProperties(file.getParent().resolve("missing.properties"));
        } catch (DataAccessException e) {
            threw = true;
        }
        check("a missing config file is reported", threw);
    }

    // ------------------------------------------------------ schema creation

    private static void schemaIsCreatedOnFirstUse() throws IOException {
        Database db = tempDatabase("schema1");
        check("table absent before ensureSchema", !db.tableExists("employee"));
        db.ensureSchema();
        check("table present after ensureSchema", db.tableExists("employee"));
    }

    private static void schemaCreationIsIdempotent() throws IOException {
        Database db = tempDatabase("schema2");
        db.ensureSchema();
        EmployeeDao dao = new JdbcEmployeeDao(db);
        dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        // A second handle over the same file re-runs the DDL on start-up.
        Database again = Database.of(db.url(), Dialect.SQLITE);
        again.ensureSchema();
        check("re-running the DDL keeps existing rows", new JdbcEmployeeDao(again).count() == 1L);
    }

    private static void schemaHasTheExpectedColumns() throws Exception {
        Database db = tempDatabase("schema3");
        db.ensureSchema();
        List<String> columns = new ArrayList<String>();
        try (java.sql.Connection c = db.getConnection();
             java.sql.ResultSet rs = c.getMetaData().getColumns(null, null, "employee", "%")) {
            while (rs.next()) {
                columns.add(rs.getString("COLUMN_NAME"));
            }
        }
        checkEquals("column list", "id,emp_code,name,email,department,designation,salary,hire_date,active",
                String.join(",", columns));
    }

    // ------------------------------------------------ create and generated keys

    private static void insertReturnsGeneratedId() throws IOException {
        EmployeeDao dao = tempDao("create1");
        Employee draft = sample("EMP-0001", "Ada Lovelace", "ada@acme.com");
        check("the draft has no id yet", draft.isNew());
        Employee stored = dao.insert(draft);
        check("the stored record has a real id", stored.getId() > 0);
        check("the stored record is no longer new", !stored.isNew());
        check("the draft was not mutated", draft.getId() == Employee.UNSAVED_ID);
    }

    private static void insertedIdsIncrease() throws IOException {
        EmployeeDao dao = tempDao("create2");
        int first = dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com")).getId();
        int second = dao.insert(sample("EMP-0002", "Alan Turing", "alan@acme.com")).getId();
        check("the second generated id is larger", second > first);
    }

    private static void insertPersistsEveryColumn() throws IOException {
        EmployeeDao dao = tempDao("create3");
        Employee stored = dao.insert(Employee.builder()
                .empCode("EMP-0007")
                .name("Grace Hopper")
                .email("grace@acme.com")
                .department(Department.OPERATIONS)
                .designation("Rear Admiral")
                .salary(123456.78d)
                .hireDate(LocalDate.of(1959, 3, 4))
                .active(false)
                .build());
        Employee read = dao.findById(stored.getId());
        checkEquals("emp_code round trips", "EMP-0007", read.getEmpCode());
        checkEquals("name round trips", "Grace Hopper", read.getName());
        checkEquals("email round trips", "grace@acme.com", read.getEmail());
        checkEquals("department round trips", "OPERATIONS", read.getDepartment().name());
        checkEquals("designation round trips", "Rear Admiral", read.getDesignation());
        check("salary round trips", Math.abs(read.getSalary() - 123456.78d) < 0.005d);
        checkEquals("hire_date round trips", "1959-03-04", String.valueOf(read.getHireDate()));
        check("the active flag round trips as false", !read.isActive());
    }

    // ------------------------------------------------------------------ read

    private static void findByIdReturnsTheRow() throws IOException {
        EmployeeDao dao = tempDao("read1");
        Employee stored = dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        checkEquals("findById returns the right person", "Ada Lovelace",
                dao.findById(stored.getId()).getName());
    }

    private static void findByIdReturnsNullWhenAbsent() throws IOException {
        EmployeeDao dao = tempDao("read2");
        check("an unknown id gives null", dao.findById(4242) == null);
        check("an unknown code gives null", dao.findByEmpCode("EMP-9999") == null);
        check("a blank code gives null", dao.findByEmpCode("   ") == null);
    }

    private static void findByEmpCodeIsCaseInsensitive() throws IOException {
        EmployeeDao dao = tempDao("read3");
        dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        check("lower case code matches", dao.findByEmpCode("emp-0001") != null);
        check("padded code matches", dao.findByEmpCode("  EMP-0001  ") != null);
    }

    private static void findAllIsOrderedById() throws IOException {
        EmployeeDao dao = tempDao("read4");
        dao.insert(sample("EMP-0003", "Zoe Adams", "zoe@acme.com"));
        dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        dao.insert(sample("EMP-0002", "Alan Turing", "alan@acme.com"));
        List<Employee> all = dao.findAll();
        checkEquals("findAll keeps insertion order", "EMP-0003,EMP-0001,EMP-0002", codes(all));
    }

    private static void countMatchesRowsInserted() throws IOException {
        EmployeeDao dao = tempDao("read5");
        check("an empty table counts zero", dao.count() == 0L);
        dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        dao.insert(sample("EMP-0002", "Alan Turing", "alan@acme.com"));
        check("count sees both rows", dao.count() == 2L);
    }

    // ---------------------------------------------------------------- update

    private static void updateChangesStoredValues() throws IOException {
        EmployeeDao dao = tempDao("update1");
        Employee stored = dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        boolean ok = dao.update(stored.toBuilder()
                .designation("Chief Scientist")
                .salary(200000d)
                .department(Department.FINANCE)
                .active(false)
                .build());
        check("update reports one row changed", ok);
        Employee read = dao.findById(stored.getId());
        checkEquals("designation was saved", "Chief Scientist", read.getDesignation());
        check("salary was saved", Math.abs(read.getSalary() - 200000d) < 0.005d);
        checkEquals("department was saved", "FINANCE", read.getDepartment().name());
        check("active flag was saved", !read.isActive());
    }

    private static void updateReturnsFalseForUnknownId() throws IOException {
        EmployeeDao dao = tempDao("update2");
        Employee ghost = sample("EMP-0001", "Ada Lovelace", "ada@acme.com").toBuilder().id(999).build();
        check("updating a missing row returns false", !dao.update(ghost));
    }

    private static void updateKeepsTheGeneratedId() throws IOException {
        EmployeeDao dao = tempDao("update3");
        Employee stored = dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        dao.update(stored.toBuilder().name("Ada King").build());
        check("the id did not change", dao.findByEmpCode("EMP-0001").getId() == stored.getId());
        check("the row count did not change", dao.count() == 1L);
    }

    // ---------------------------------------------------------------- delete

    private static void deleteRemovesTheRow() throws IOException {
        EmployeeDao dao = tempDao("delete1");
        Employee stored = dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        check("delete reports success", dao.delete(stored.getId()));
        check("the row is gone", dao.findById(stored.getId()) == null);
        check("the table is empty", dao.count() == 0L);
    }

    private static void deleteReturnsFalseForUnknownId() throws IOException {
        EmployeeDao dao = tempDao("delete2");
        check("deleting a missing row returns false", !dao.delete(999));
    }

    private static void deleteAllEmptiesTheTable() throws IOException {
        EmployeeDao dao = tempDao("delete3");
        dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        dao.insert(sample("EMP-0002", "Alan Turing", "alan@acme.com"));
        check("deleteAll reports both rows", dao.deleteAll() == 2);
        check("the table is empty afterwards", dao.count() == 0L);
    }

    // ----------------------------------------------------------- uniqueness

    private static void daoRejectsDuplicateEmpCode() throws IOException {
        EmployeeDao dao = tempDao("unique1");
        dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        boolean threw = false;
        String field = null;
        try {
            dao.insert(sample("EMP-0001", "Someone Else", "else@acme.com"));
        } catch (DuplicateKeyException e) {
            threw = true;
            field = e.getField();
        }
        check("the database constraint rejects a duplicate code", threw);
        checkEquals("the exception names the field", "employee code", field);
        check("only the first row survives", dao.count() == 1L);
    }

    private static void serviceRejectsDuplicateEmpCode() throws IOException {
        EmployeeService service = tempService("unique2");
        boolean threw = false;
        try {
            service.add(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
            service.add(sample("EMP-0001", "Someone Else", "else@acme.com"));
        } catch (ValidationException e) {
            threw = true;
            check("the error is reported against empCode", e.getErrors().containsKey("empCode"));
        }
        check("the service rejects a duplicate code", threw);
    }

    private static void serviceRejectsDuplicateEmail() throws IOException {
        EmployeeService service = tempService("unique3");
        boolean threw = false;
        try {
            service.add(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
            service.add(sample("EMP-0002", "Someone Else", "ada@acme.com"));
        } catch (ValidationException e) {
            threw = true;
            check("the error is reported against email", e.getErrors().containsKey("email"));
        }
        check("the service rejects a duplicate email", threw);
    }

    private static void updateMayKeepItsOwnEmpCode() throws Exception {
        EmployeeService service = tempService("unique4");
        Employee stored = service.add(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        Employee saved = service.update(stored.toBuilder().name("Ada King").build());
        checkEquals("an update may keep its own code and email", "Ada King", saved.getName());
    }

    // --------------------------------------------------------------- search

    private static void searchByDepartment() throws Exception {
        EmployeeService service = seeded("search1");
        List<Employee> hits = service.search(
                EmployeeQuery.builder().department(Department.ENGINEERING).build());
        check("three engineers are found", hits.size() == 3);
        for (Employee e : hits) {
            check("hit " + e.getEmpCode() + " really is an engineer",
                    e.getDepartment() == Department.ENGINEERING);
        }
    }

    private static void searchBySalaryRange() throws Exception {
        EmployeeService service = seeded("search2");
        List<Employee> hits = service.search(EmployeeQuery.builder()
                .minSalary(Double.valueOf(70000d))
                .maxSalary(Double.valueOf(95000d))
                .build());
        check("the range returns four people", hits.size() == 4);
        for (Employee e : hits) {
            check("hit " + e.getEmpCode() + " is inside the range",
                    e.getSalary() >= 70000d && e.getSalary() <= 95000d);
        }
    }

    private static void searchByKeywordAcrossColumns() throws Exception {
        EmployeeService service = seeded("search3");
        check("keyword matches a name",
                service.search(EmployeeQuery.builder().keyword("sharma").build()).size() == 1);
        check("keyword matches a designation",
                service.search(EmployeeQuery.builder().keyword("analyst").build()).size() == 1);
        check("keyword matches an email domain",
                service.search(EmployeeQuery.builder().keyword("@acme.com").build()).size() == 10);
        check("keyword matches an employee code",
                service.search(EmployeeQuery.builder().keyword("emp-1005").build()).size() == 1);
        check("a keyword nobody matches returns nothing",
                service.search(EmployeeQuery.builder().keyword("zzzz").build()).isEmpty());
    }

    private static void searchByActiveFlag() throws Exception {
        EmployeeService service = seeded("search4");
        Employee first = service.findByEmpCode("EMP-1003");
        service.update(first.toBuilder().active(false).build());
        check("nine remain active",
                service.search(EmployeeQuery.builder().activeOnly(Boolean.TRUE).build()).size() == 9);
        check("one is inactive",
                service.search(EmployeeQuery.builder().activeOnly(Boolean.FALSE).build()).size() == 1);
        check("no filter still returns everyone",
                service.search(EmployeeQuery.all()).size() == 10);
    }

    private static void searchCombinesFiltersWithAnd() throws Exception {
        EmployeeService service = seeded("search5");
        List<Employee> hits = service.search(EmployeeQuery.builder()
                .department(Department.ENGINEERING)
                .minSalary(Double.valueOf(100000d))
                .build());
        checkEquals("engineering earning at least 100k", "EMP-1001,EMP-1002", codes(hits));
    }

    private static void emptyQueryReturnsEverything() throws Exception {
        EmployeeService service = seeded("search6");
        check("an empty query describes itself", EmployeeQuery.all().isEmpty());
        check("an empty query returns all ten", service.search(EmployeeQuery.all()).size() == 10);
        check("a null query is treated as empty", service.search(null).size() == 10);
    }

    private static void searchTreatsSqlAsData() throws Exception {
        EmployeeService service = seeded("search7");
        List<Employee> hits = service.search(
                EmployeeQuery.builder().keyword("'; DROP TABLE employee; --").build());
        check("the injection string matches nobody", hits.isEmpty());
        check("the table is still there with all ten rows", service.count() == 10L);
    }

    private static void searchRejectsInsideOutSalaryRange() throws IOException {
        EmployeeService service = tempService("search8");
        boolean threw = false;
        try {
            service.search(EmployeeQuery.builder()
                    .minSalary(Double.valueOf(90000d))
                    .maxSalary(Double.valueOf(10000d))
                    .build());
        } catch (ValidationException e) {
            threw = true;
        }
        check("a backwards salary range is rejected", threw);
    }

    // --------------------------------------------------------- transactions

    private static void batchInsertCommitsAllRows() throws IOException {
        EmployeeDao dao = tempDao("tx1");
        List<Employee> batch = Arrays.asList(
                sample("EMP-0001", "Ada Lovelace", "ada@acme.com"),
                sample("EMP-0002", "Alan Turing", "alan@acme.com"),
                sample("EMP-0003", "Grace Hopper", "grace@acme.com"));
        List<Employee> stored = dao.insertAll(batch);
        check("every row came back", stored.size() == 3);
        check("every row got an id",
                stored.get(0).getId() > 0 && stored.get(1).getId() > 0 && stored.get(2).getId() > 0);
        check("all three were committed", dao.count() == 3L);
    }

    private static void batchInsertRollsBackOnDuplicate() throws IOException {
        EmployeeDao dao = tempDao("tx2");
        dao.insert(sample("EMP-0002", "Existing Person", "existing@acme.com"));
        long before = dao.count();

        List<Employee> batch = Arrays.asList(
                sample("EMP-0010", "First New", "first@acme.com"),
                sample("EMP-0011", "Second New", "second@acme.com"),
                sample("EMP-0002", "Clashing Code", "clash@acme.com"));

        boolean threw = false;
        try {
            dao.insertAll(batch);
        } catch (DuplicateKeyException e) {
            threw = true;
        }
        check("the batch is rejected", threw);
        check("the row count is unchanged after the rollback", dao.count() == before);
        check("the first row of the batch was rolled back", dao.findByEmpCode("EMP-0010") == null);
        check("the second row of the batch was rolled back", dao.findByEmpCode("EMP-0011") == null);
        check("the pre-existing row is untouched", dao.findByEmpCode("EMP-0002") != null);
    }

    private static void raiseCommitsWhenUnderTheCeiling() throws IOException {
        EmployeeDao dao = tempDao("tx3");
        dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com").toBuilder()
                .department(Department.SUPPORT).salary(50000d).build());
        dao.insert(sample("EMP-0002", "Alan Turing", "alan@acme.com").toBuilder()
                .department(Department.SUPPORT).salary(60000d).build());
        int updated = dao.applyRaise(Department.SUPPORT, 10d, 100000d);
        check("both salaries were raised", updated == 2);
        check("50000 became 55000",
                Math.abs(dao.findByEmpCode("EMP-0001").getSalary() - 55000d) < 0.005d);
        check("60000 became 66000",
                Math.abs(dao.findByEmpCode("EMP-0002").getSalary() - 66000d) < 0.005d);
    }

    private static void raiseRollsBackWhenOverTheCeiling() throws IOException {
        EmployeeDao dao = tempDao("tx4");
        dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com").toBuilder()
                .department(Department.SALES).salary(50000d).build());
        dao.insert(sample("EMP-0002", "Alan Turing", "alan@acme.com").toBuilder()
                .department(Department.SALES).salary(95000d).build());
        int updated = dao.applyRaise(Department.SALES, 20d, 100000d);
        check("the raise reports nothing updated", updated == 0);
        check("the low salary was rolled back to 50000",
                Math.abs(dao.findByEmpCode("EMP-0001").getSalary() - 50000d) < 0.005d);
        check("the high salary was rolled back to 95000",
                Math.abs(dao.findByEmpCode("EMP-0002").getSalary() - 95000d) < 0.005d);
    }

    private static void raiseOnEmptyDepartmentChangesNothing() throws IOException {
        EmployeeDao dao = tempDao("tx5");
        dao.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        check("raising an empty department updates nothing",
                dao.applyRaise(Department.MARKETING, 10d, 999999d) == 0);
    }

    // ----------------------------------------------------------- validation

    private static void validationReportsEveryProblemAtOnce() throws IOException {
        EmployeeService service = tempService("valid1");
        Employee bad = Employee.builder()
                .empCode("nope!")
                .name("7")
                .email("not-an-email")
                .department(Department.FINANCE)
                .designation("X")
                .salary(-1d)
                .hireDate(LocalDate.now().plusYears(1))
                .build();
        Map<String, String> errors = errorsFrom(service, bad);
        check("six separate problems are reported", errors.size() == 6);
        check("empCode is flagged", errors.containsKey("empCode"));
        check("name is flagged", errors.containsKey("name"));
        check("email is flagged", errors.containsKey("email"));
        check("designation is flagged", errors.containsKey("designation"));
        check("salary is flagged", errors.containsKey("salary"));
        check("hireDate is flagged", errors.containsKey("hireDate"));
        check("nothing was written", service.count() == 0L);
    }

    private static void validationRejectsBadEmpCode() throws IOException {
        EmployeeService service = tempService("valid2");
        check("an empty code is rejected",
                errorsFrom(service, sample("", "Ada Lovelace", "ada@acme.com")).containsKey("empCode"));
        check("a code with punctuation is rejected",
                errorsFrom(service, sample("EMP@1", "Ada Lovelace", "ada@acme.com")).containsKey("empCode"));
        check("a digits-only code is rejected",
                errorsFrom(service, sample("12345", "Ada Lovelace", "ada@acme.com")).containsKey("empCode"));
        check("EMP-1001 is accepted",
                !errorsFrom(service, sample("EMP-1001", "Ada Lovelace", "ada@acme.com")).containsKey("empCode"));
        check("EMP1001 is accepted",
                !errorsFrom(service, sample("EMP1001", "Ada Lovelace", "ada@acme.com")).containsKey("empCode"));
    }

    private static void validationRejectsBadEmail() throws IOException {
        EmployeeService service = tempService("valid3");
        check("a missing at sign is rejected",
                errorsFrom(service, sample("EMP-0001", "Ada Lovelace", "ada.acme.com")).containsKey("email"));
        check("a missing domain dot is rejected",
                errorsFrom(service, sample("EMP-0001", "Ada Lovelace", "ada@acme")).containsKey("email"));
        check("an empty email is rejected",
                errorsFrom(service, sample("EMP-0001", "Ada Lovelace", "")).containsKey("email"));
        check("a normal address is accepted",
                !errorsFrom(service, sample("EMP-0001", "Ada Lovelace", "ada.k@mail.acme.co.uk")).containsKey("email"));
    }

    private static void validationRejectsBadSalary() throws IOException {
        EmployeeService service = tempService("valid4");
        Employee base = sample("EMP-0001", "Ada Lovelace", "ada@acme.com");
        check("zero salary is rejected",
                errorsFrom(service, base.toBuilder().salary(0d).build()).containsKey("salary"));
        check("a negative salary is rejected",
                errorsFrom(service, base.toBuilder().salary(-5d).build()).containsKey("salary"));
        check("an absurd salary is rejected",
                errorsFrom(service, base.toBuilder().salary(EmployeeService.MAX_SALARY + 1d).build())
                        .containsKey("salary"));
        check("a normal salary is accepted",
                !errorsFrom(service, base.toBuilder().salary(75000d).build()).containsKey("salary"));
    }

    private static void validationRejectsFutureHireDate() throws IOException {
        EmployeeService service = tempService("valid5");
        Employee base = sample("EMP-0001", "Ada Lovelace", "ada@acme.com");
        check("tomorrow is rejected",
                errorsFrom(service, base.toBuilder().hireDate(LocalDate.now().plusDays(1)).build())
                        .containsKey("hireDate"));
        check("a missing hire date is rejected",
                errorsFrom(service, base.toBuilder().hireDate(null).build()).containsKey("hireDate"));
        check("1969 is rejected",
                errorsFrom(service, base.toBuilder().hireDate(LocalDate.of(1969, 12, 31)).build())
                        .containsKey("hireDate"));
        check("today is accepted",
                !errorsFrom(service, base.toBuilder().hireDate(LocalDate.now()).build())
                        .containsKey("hireDate"));
    }

    private static void validationAcceptsAGoodRecord() throws Exception {
        EmployeeService service = tempService("valid6");
        Employee stored = service.add(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        check("a valid record is stored", stored.getId() > 0);
        check("and can be read back", service.findById(stored.getId()) != null);
    }

    private static void serviceTrimsAndNormalises() throws Exception {
        EmployeeService service = tempService("valid7");
        Employee stored = service.add(Employee.builder()
                .empCode("  EMP-0009  ")
                .name("  Ada    Lovelace  ")
                .email("  Ada.Lovelace@ACME.com ")
                .department(Department.ENGINEERING)
                .designation("  Staff   Engineer ")
                .salary(90000d)
                .hireDate(LocalDate.of(2020, 1, 1))
                .build());
        checkEquals("the code is trimmed", "EMP-0009", stored.getEmpCode());
        checkEquals("runs of spaces in the name collapse", "Ada Lovelace", stored.getName());
        checkEquals("the email is lower-cased", "ada.lovelace@acme.com", stored.getEmail());
        checkEquals("the designation is tidied", "Staff Engineer", stored.getDesignation());
    }

    // ----------------------------------------------------------- statistics

    private static void statsComputeAggregates() throws Exception {
        EmployeeService service = tempService("stats1");
        service.add(sample("EMP-0001", "Ada Lovelace", "ada@acme.com").toBuilder().salary(40000d).build());
        service.add(sample("EMP-0002", "Alan Turing", "alan@acme.com").toBuilder().salary(60000d).build());
        service.add(sample("EMP-0003", "Grace Hopper", "grace@acme.com").toBuilder()
                .salary(80000d).active(false).build());
        EmployeeStats stats = service.stats();
        check("total is three", stats.getTotal() == 3L);
        check("two are active", stats.getActiveCount() == 2L);
        check("one is inactive", stats.getInactiveCount() == 1L);
        check("the average is 60000", Math.abs(stats.getAverageSalary() - 60000d) < 0.005d);
        check("the minimum is 40000", Math.abs(stats.getMinSalary() - 40000d) < 0.005d);
        check("the maximum is 80000", Math.abs(stats.getMaxSalary() - 80000d) < 0.005d);
        check("the payroll is 180000", Math.abs(stats.getTotalPayroll() - 180000d) < 0.005d);
    }

    private static void statsGroupHeadcountByDepartment() throws Exception {
        EmployeeService service = seeded("stats2");
        Map<Department, Long> byDept = service.stats().getHeadcountByDepartment();
        check("engineering has three", byDept.get(Department.ENGINEERING).longValue() == 3L);
        check("sales has two", byDept.get(Department.SALES).longValue() == 2L);
        check("finance has one", byDept.get(Department.FINANCE).longValue() == 1L);
        check("the busiest department is listed first",
                byDept.keySet().iterator().next() == Department.ENGINEERING);
        long sum = 0L;
        for (Long value : byDept.values()) {
            sum += value.longValue();
        }
        check("the headcounts add up to the total", sum == 10L);
    }

    private static void statsOfAnEmptyTableAreZero() throws IOException {
        EmployeeService service = tempService("stats3");
        EmployeeStats stats = service.stats();
        check("an empty table reports zero employees", stats.getTotal() == 0L);
        check("an empty table reports a zero average", stats.getAverageSalary() == 0d);
        check("an empty table has no departments", stats.getHeadcountByDepartment().isEmpty());
    }

    // ------------------------------------------------- model and formatting

    private static void builderProducesIndependentCopies() {
        Employee original = sample("EMP-0001", "Ada Lovelace", "ada@acme.com");
        Employee copy = original.toBuilder().name("Ada King").salary(1d).build();
        checkEquals("the original name is untouched", "Ada Lovelace", original.getName());
        checkEquals("the copy has the new name", "Ada King", copy.getName());
        check("the original salary is untouched", original.getSalary() != 1d);
        check("unsaved records compare by code", original.equals(copy));
        Employee withId = original.toBuilder().id(5).build();
        check("saved records compare by id", !withId.equals(original.toBuilder().id(6).build()));
        check("hashCode matches equals for saved records",
                withId.hashCode() == original.toBuilder().id(5).build().hashCode());
    }

    private static void salaryBandsMatchSalary() {
        Employee base = sample("EMP-0001", "Ada Lovelace", "ada@acme.com");
        checkEquals("160000 is Executive", "Executive", base.toBuilder().salary(160000d).build().salaryBand());
        checkEquals("95000 is Senior", "Senior", base.toBuilder().salary(95000d).build().salaryBand());
        checkEquals("60000 is Mid", "Mid", base.toBuilder().salary(60000d).build().salaryBand());
        checkEquals("35000 is Junior", "Junior", base.toBuilder().salary(35000d).build().salaryBand());
        checkEquals("20000 is Entry", "Entry", base.toBuilder().salary(20000d).build().salaryBand());
    }

    private static void yearsOfServiceIsComputed() {
        Employee e = sample("EMP-0001", "Ada Lovelace", "ada@acme.com").toBuilder()
                .hireDate(LocalDate.of(2020, 6, 1)).build();
        check("five years to the day", e.yearsOfServiceOn(LocalDate.of(2025, 6, 1)) == 5);
        check("one day short is four", e.yearsOfServiceOn(LocalDate.of(2025, 5, 31)) == 4);
        check("no hire date gives -1",
                e.toBuilder().hireDate(null).build().yearsOfServiceOn(LocalDate.now()) == -1);
    }

    private static void departmentParsesLoosely() {
        check("the constant name parses", Department.parse("ENGINEERING") == Department.ENGINEERING);
        check("mixed case parses", Department.parse("engineering") == Department.ENGINEERING);
        check("the label parses", Department.parse("Human Resources") == Department.HR);
        check("a hyphenated label parses", Department.parse("customer-support") == Department.SUPPORT);
        check("nonsense gives null", Department.parse("Legal") == null);
        check("null gives null", Department.parse(null) == null);
    }

    private static void tableFormatterAlignsColumns() {
        String rendered = new TableFormatter()
                .column("ID", TableFormatter.Align.RIGHT)
                .column("NAME")
                .row(Integer.valueOf(1), "Ada")
                .row(Integer.valueOf(100), "Bartholomew")
                .render();
        String[] lines = rendered.split("\\R");
        check("the table has six lines", lines.length == 6);
        check("every line is the same width",
                lines[0].length() == lines[3].length() && lines[3].length() == lines[5].length());
        check("the border is made of + and -", lines[0].matches("^[+-]+$"));
        check("the short id is right aligned", lines[3].contains("|   1 |"));
        check("the wide name sets the column width", lines[4].contains("| Bartholomew |"));
    }

    private static void tableFormatterHandlesNoRows() {
        TableFormatter t = new TableFormatter().column("ID").emptyMessage("nothing here");
        checkEquals("an empty table prints its message", "nothing here", t.render());
        check("rowCount starts at zero", t.rowCount() == 0);
        t.row("x");
        check("rowCount tracks added rows", t.rowCount() == 1);
        checkEquals("repeat builds a run of characters", "***", TableFormatter.repeat('*', 3));
        checkEquals("repeat of a negative count is empty", "", TableFormatter.repeat('*', -4));
    }

    // ---------------------------------------------------------- persistence

    private static void rowsSurviveReopeningTheDatabase() throws IOException {
        Path file = tempDir("persist").resolve("employees.db");
        String url = "jdbc:sqlite:" + forward(file);

        Database first = Database.of(url, Dialect.SQLITE);
        EmployeeDao writer = new JdbcEmployeeDao(first);
        writer.initSchema();
        writer.insert(sample("EMP-0001", "Ada Lovelace", "ada@acme.com"));
        writer.insert(sample("EMP-0002", "Alan Turing", "alan@acme.com"));

        Database second = Database.of(url, Dialect.SQLITE);
        EmployeeDao reader = new JdbcEmployeeDao(second);
        reader.initSchema();
        check("both rows are still there after reopening", reader.count() == 2L);
        checkEquals("and the data is intact", "Ada Lovelace", reader.findByEmpCode("EMP-0001").getName());
        check("the file exists on disk", Files.isRegularFile(file));
        check("the file is not empty", file.toFile().length() > 0L);
    }

    // -------------------------------------------------------------- helpers

    private static Path tempDir(String prefix) throws IOException {
        Path dir = Files.createTempDirectory("empjdbc-" + prefix);
        dir.toFile().deleteOnExit();
        return dir;
    }

    /** @return a JDBC-safe path: SQLite URLs want forward slashes even on Windows. */
    private static String forward(Path path) {
        return path.toAbsolutePath().toString().replace('\\', '/');
    }

    private static Database tempDatabase(String prefix) throws IOException {
        Path file = tempDir(prefix).resolve("employees.db");
        file.toFile().deleteOnExit();
        return Database.of("jdbc:sqlite:" + forward(file), Dialect.SQLITE);
    }

    private static EmployeeDao tempDao(String prefix) throws IOException {
        EmployeeDao dao = new JdbcEmployeeDao(tempDatabase(prefix));
        dao.initSchema();
        return dao;
    }

    private static EmployeeService tempService(String prefix) throws IOException {
        return new EmployeeService(new JdbcEmployeeDao(tempDatabase(prefix)));
    }

    /** @return a service holding the ten built-in demo employees. */
    private static EmployeeService seeded(String prefix) throws IOException {
        EmployeeService service = tempService(prefix);
        service.seedIfEmpty();
        return service;
    }

    private static Map<String, String> errorsFrom(EmployeeService service, Employee employee) {
        try {
            service.add(employee);
        } catch (ValidationException e) {
            return e.getErrors();
        }
        return new java.util.LinkedHashMap<String, String>();
    }

    private static Employee sample(String code, String name, String email) {
        return Employee.builder()
                .empCode(code)
                .name(name)
                .email(email)
                .department(Department.ENGINEERING)
                .designation("Software Engineer")
                .salary(85000d)
                .hireDate(LocalDate.of(2021, 4, 12))
                .active(true)
                .build();
    }

    private static String codes(List<Employee> employees) {
        StringBuilder sb = new StringBuilder();
        for (Employee e : employees) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(e.getEmpCode());
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ assertions

    private static void banner(String title) {
        System.out.println();
        System.out.println("== " + title + " " + repeat('=', Math.max(0, 46 - title.length())));
    }

    private static void check(String description, boolean condition) {
        if (condition) {
            pass(description);
        } else {
            fail(description);
        }
    }

    private static void checkEquals(String description, String expected, String actual) {
        if (expected == null ? actual == null : expected.equals(actual)) {
            pass(description);
        } else {
            fail(description + "  (expected <" + expected + "> but was <" + actual + ">)");
        }
    }

    private static void pass(String description) {
        passed++;
        System.out.println("  [PASS] " + description);
    }

    private static void fail(String description) {
        failed++;
        System.out.println("  [FAIL] " + description);
    }

    private static String repeat(char ch, int times) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < times; i++) {
            sb.append(ch);
        }
        return sb.toString();
    }
}
