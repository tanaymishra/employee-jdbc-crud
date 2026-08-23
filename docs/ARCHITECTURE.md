# Architecture and design decisions

This document explains *why* the code is shaped the way it is. The README explains what it does and
how to run it.

---

## 1. Four layers, one direction of dependency

```
ui  ->  service  ->  dao (interface)  <-  dao (JDBC impl)  ->  db  ->  driver
```

Each layer knows only about the one beneath it, and the DAO boundary is an interface rather than a
class. The rule that keeps this honest is simple and checkable: **no `java.sql` type appears in any
signature above `com.emp.dao`.** Grep for it. `Connection`, `PreparedStatement`, `ResultSet` and
`SQLException` exist in `JdbcEmployeeDao`, `Database` and `DbInspector`, and nowhere else.

The payoff is not theoretical. It is what makes the "SQLite now, MySQL later" requirement a
configuration change: the service and the console cannot depend on a database detail because they
cannot see one.

### Why an interface over the DAO

`EmployeeDao` has exactly one implementation today, and adding an interface for a single
implementation is often cargo cult. Here it earns its place three ways.

1. **It is the vocabulary boundary.** The interface is where the language switches from SQL to
   business objects. Writing it first forced every method to be expressible without mentioning JDBC,
   which is what stopped `ResultSet` from leaking upwards "just this once".
2. **It documents transaction boundaries.** Each method on the interface is one unit of work that
   either fully happens or fully does not. `insertAll` is a single method rather than a loop in the
   service precisely because the atomicity has to live below the interface, where the connection is.
3. **It makes the tests honest about layering.** `EmployeeService` is constructed with an
   `EmployeeDao`, so a test can hand it any implementation. The suite happens to hand it the JDBC
   one against a temp file, because testing the real SQL is more valuable here than testing a mock.

The cost is one extra file. The alternative, a service that calls a concrete `JdbcEmployeeDao`,
would compile fine and would quietly make the MySQL swap a source change instead of a config change
the first time someone reached for a driver specific method.

---

## 2. Why `PreparedStatement` for everything

There is exactly one plain `Statement` in the project, in `Database.ensureSchema()`, and it executes
`CREATE TABLE IF NOT EXISTS` with no user input anywhere near it. Everything else is a
`PreparedStatement`.

**Security.** SQL injection is not prevented by escaping or by validation; it is prevented
structurally, by never letting data be parsed as code. With `?` placeholders the statement is parsed
once, before any value is supplied, and a value can never change its shape. The demo makes this
visible: searching for `'; DROP TABLE employee; --` returns zero matches and leaves all rows in
place, because the string is a search term, not a statement.

Note where the boundary really is. `search()` *does* build its SQL text dynamically, because the
`WHERE` clause depends on which filters the user set. What it concatenates is a fixed set of
compile time fragments (`"salary >= ?"`), never a value. Every value goes through `setObject`. The
distinction between "assembling known SQL fragments" and "interpolating user data" is the whole
game.

**Correctness.** `setDouble`, `setInt` and `setNull` hand the driver a typed value. String
formatting would drag in locale (a comma decimal separator quietly corrupting a salary), quote
escaping, and date formatting, each a separate bug waiting to happen.

**Performance.** The server can cache the parsed plan for a repeated statement. This matters little
at ten rows and a lot at ten million, and it costs nothing to get right from the start.

---

## 3. How dialect portability actually works

The naive way to support two databases is `if (mysql) { ... } else { ... }` sprinkled through the
DAO. That works until the third difference, then it rots.

Instead, `Dialect` is an enum with abstract methods, and it owns **every** difference:

| Difference | Method |
| --- | --- |
| DDL, including identity syntax and column types | `schemaStatements()` |
| Whether a driver exception means "duplicate key" | `isUniqueViolation(SQLException)` |
| Driver class name | `driverClassName()` |
| Whether `hire_date` is a native DATE | `hasNativeDateType()` |

`JdbcEmployeeDao` consults the dialect in exactly two places: binding a null hire date, and
translating an exception. Everything else it writes is standard SQL that both engines accept
unchanged, which took some care in the SELECTs (`LOWER(x) = LOWER(?)` rather than relying on
collation, `COALESCE` around every aggregate rather than trusting NULL handling).

The duplicate key case is worth spelling out because it is the classic portability trap. The same
logical error arrives completely differently:

* SQLite: `getErrorCode() == 19`, `getSQLState() == null`, message "UNIQUE constraint failed".
* MySQL: `getErrorCode() == 1062`, `getSQLState() == "23000"`, message "Duplicate entry".

Code that checks only SQLState works on MySQL and silently misclassifies every SQLite constraint
violation as a generic failure. Both paths are recognised, and both are covered by tests that
construct the exceptions directly, so the MySQL branch is verified even though this machine has no
MySQL installed.

**What is not portable, honestly.** `DbInspector` runs `PRAGMA table_info(employee)`, which is
SQLite only, and it says so and skips it on MySQL. The portable column listing next to it comes from
`DatabaseMetaData.getColumns` and works on both. This is a diagnostic tool, not the data path, so a
vendor specific extra is a reasonable trade for showing the raw SQLite view.

---

## 4. What the transactions actually buy

Two operations run inside an explicit transaction, and each demonstrates something different.

### `insertAll` : all or nothing

Ten rows go in as one unit. Without a transaction, a duplicate code on row seven leaves six rows
committed and a half seeded database. With one, the rollback returns the table to exactly its prior
state. The test `batchInsertRollsBackOnDuplicate` asserts not just that the count is unchanged but
that the two rows *before* the failure are individually gone.

### `applyRaise` : read, write, verify, undo

This is the more interesting one, because it is four separate round trips against the database:

1. `SELECT id, salary` for the department;
2. compute the new salaries in Java;
3. `UPDATE` each row (batched);
4. `SELECT MAX(salary)` to check nobody broke the policy ceiling.

Step 4 reads data that step 3 has written but not committed, which only works inside the
transaction. If the ceiling is broken, `rollback()` undoes step 3 entirely. In auto-commit mode each
UPDATE would be permanent the instant it ran, and there would be no way back: the program would have
to issue compensating updates and hope nothing failed in between.

That is the honest answer to "what does a transaction buy here". Not merely atomicity across
failures, but the ability to *look at* a tentative state and change your mind.

Three details that are easy to get wrong and are handled:

* the previous auto-commit value is captured and restored in a `finally`, so a connection is never
  returned in a surprising mode;
* `rollback()` is called for `RuntimeException` as well as `SQLException`, because a bug in the
  arithmetic should not leave a transaction open;
* `executeBatch` results are interpreted including `Statement.SUCCESS_NO_INFO`, which some drivers
  return instead of a row count.

---

## 5. Connection strategy: one per unit of work, no pool

`Database.getConnection()` calls `DriverManager` and hands back a fresh connection. The caller closes
it, always through try-with-resources.

This is deliberately the simplest thing that is correct:

* it is a single user console program, so there is no concurrency to pool for;
* SQLite connections are a file handle, not a network handshake, so the cost is negligible;
* a pool means a dependency (HikariCP), a shutdown hook, and a new class of "connection leaked back
  to the pool in a bad state" bugs.

The design does not paint itself into a corner. Every call site takes a connection from one method.
Introducing a `javax.sql.DataSource` later means changing `getConnection()` and nothing else, and it
is exactly what you would do for MySQL under real load, where the handshake cost is real.

The cost of the current choice, stated plainly: an operation like `stats()` that runs two queries
opens **one** connection and reuses it, but two separate service calls open two connections. On
MySQL over a network that is two round trips of connection setup. Acceptable for a console tool,
wrong for a web application.

---

## 6. Validation lives in the service, and reports everything at once

`ValidationException` carries a `LinkedHashMap` of field to message, not a string. The console
prints all of them in one table.

The reason is a user experience one that is easy to under-rate: a form that reports one error, makes
you resubmit, then reports the next is genuinely worse than one that reports six. The demo
deliberately submits a record with six bad fields to show all six coming back together.

Uniqueness is checked in the service *and* enforced by a `UNIQUE` constraint in the database. That is
not redundancy for its own sake:

* the service check produces a good message against the right field;
* the constraint is the actual guarantee, because the check and the write are not atomic. Between
  `existsByEmpCode` returning false and the INSERT running, another process could insert the same
  code. The database will still refuse it, `Dialect.isUniqueViolation` will recognise the refusal,
  and the DAO will throw `DuplicateKeyException` rather than a confusing generic error.

Validation being in the service rather than the UI means the rules apply to the demo script, the
tests and any future front end, not just to the menu.

---

## 7. The model is immutable

`Employee` has final fields, a private constructor and a builder; "changing" it means
`toBuilder().salary(x).build()`.

* A record handed to the UI cannot be mutated behind its back by the DAO.
* A failed update leaves the caller's copy untouched, so retrying is safe.
* `insert` returns a *new* instance carrying the generated id rather than mutating the argument. The
  test `insertReturnsGeneratedId` asserts the draft still has id 0 afterwards, which is the
  behaviour that makes a retry after a failure predictable.

`equals` compares by id once a record is saved and by `emp_code` before that, which is what lets an
unsaved draft and its stored form be recognised as the same person.

---

## 8. Deliberate omissions

Things a production system would need, left out on purpose, with the reason.

* **No connection pool.** See section 5.
* **No soft delete.** `delete` really removes the row. A real HR system would keep history; the
  `active` flag exists for the "left the company" case and the delete is there because the
  assignment asks for a D in CRUD.
* **No `BigDecimal` for salary.** `double` is used, and on MySQL the column is `DECIMAL(12,2)` so the
  database rounds correctly. For actual payroll arithmetic this would be wrong: `double` cannot
  represent 0.1 exactly and errors accumulate across additions. The raise calculation rounds to two
  decimals explicitly to limit the damage. Changing to `BigDecimal` would touch the model, the DAO
  binding, and the formatter, and was judged out of scope for a CRUD demonstration.
* **No pagination.** `findAll` really does select everything. Fine for a demo table, wrong past a
  few thousand rows; the fix is `LIMIT` / `OFFSET`, which differs between the two dialects and would
  belong in `Dialect`.
* **No optimistic locking.** Two concurrent updates to the same row: last writer wins silently. A
  `version` column checked in the `WHERE` clause would be the standard fix.
* **No schema migrations.** `CREATE TABLE IF NOT EXISTS` handles a fresh database, not an evolving
  one. A real system needs versioned migrations; adding a column to this schema today means editing
  the DDL and starting over.
* **Passwords in a plain properties file.** Acceptable for a local SQLite file with no credentials,
  not acceptable for a real MySQL deployment, where the password belongs in an environment variable
  or a secret store. `Database` already reads system properties, so `-Ddb.config=` pointing at a file
  outside version control is the minimum viable improvement.
* **No logging framework.** `slf4j-nop` is on the classpath purely to silence the SQLite driver's
  "no providers found" warning. Errors go to `System.err`. A real application would want the actual
  SQL and timings logged.

---

## 9. Why the tests look like that

No JUnit. The project ships without a build tool, so a test framework would mean either vendoring
another jar or telling the reader to install Maven. `AppTests` is a `main` with `check` and
`checkEquals`, printing `[PASS]` / `[FAIL]` lines and exiting non zero on failure, which is all a
suite of this size needs.

Two properties were worth the effort:

* **Order independence.** Every storage test calls `tempDao(...)` or `tempService(...)`, which
  creates a fresh SQLite file in a fresh temp directory. No test can see another's rows, so they can
  be reordered or run individually. The alternative, a shared database with cleanup between tests, is
  where flaky suites come from.
* **Testing the real SQL.** The tests drive the actual `JdbcEmployeeDao` against a real SQLite file
  rather than a mock. A mocked DAO would pass while the SQL was wrong, which is precisely the bug
  this project is most likely to have. The two MySQL specific behaviours that cannot be exercised
  without a server (its DDL, and its error codes) are tested directly against `Dialect` instead:
  `dialectDdlUsesTheRightIdentitySyntax` and `dialectRecognisesUniqueViolations` construct the MySQL
  `SQLException` by hand.

What the suite does **not** prove: that the MySQL path actually runs end to end. No MySQL server was
available. The DDL is asserted to contain the right syntax and the error codes are asserted to be
recognised, but nobody has executed `CREATE TABLE ... AUTO_INCREMENT` against a live server from this
code. That is the one claim in this project that rests on care rather than on evidence.
