package com.emp.service;

import com.emp.dao.EmployeeDao;
import com.emp.dao.EmployeeQuery;
import com.emp.dao.EmployeeStats;
import com.emp.model.Department;
import com.emp.model.Employee;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The business layer: validation, uniqueness and policy.
 *
 * <p>It sits between the console and the DAO so that the rules live in exactly
 * one place. The UI does no checking of its own beyond parsing text into
 * values, and the DAO does none either: it writes what it is given. Anything
 * that could be phrased as "an employee may not ..." belongs here.</p>
 *
 * <p>The service is deliberately stateless. It holds a {@link EmployeeDao} and
 * nothing else, so two callers can share one instance safely.</p>
 */
public final class EmployeeService {

    /** Two to five letters, an optional separator, then two to six digits. */
    private static final Pattern EMP_CODE = Pattern.compile("^[A-Za-z]{2,5}[-_]?[0-9]{2,6}$");

    /** Deliberately permissive: enough to catch typos, not a full RFC 5322 parser. */
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s.]+(\\.[^@\\s.]+)+$");

    private static final Pattern NAME = Pattern.compile("^[A-Za-z][A-Za-z .'\\-]*$");

    /** Nobody in this system was hired before the company existed. */
    private static final LocalDate EARLIEST_HIRE_DATE = LocalDate.of(1970, 1, 1);

    /** Guard against a stray extra zero when typing a salary. */
    public static final double MAX_SALARY = 10_000_000d;

    private final EmployeeDao dao;

    public EmployeeService(EmployeeDao dao) {
        if (dao == null) {
            throw new IllegalArgumentException("dao must not be null");
        }
        this.dao = dao;
        dao.initSchema();
    }

    // --------------------------------------------------------------- create

    /**
     * Validates and stores a new employee.
     *
     * @param employee the record to store; its id is ignored
     * @return the stored record with its database-generated id
     * @throws ValidationException if any field is invalid or a key is taken
     */
    public Employee add(Employee employee) throws ValidationException {
        Employee trimmed = normalise(employee);
        Map<String, String> errors = validateFields(trimmed);
        checkUniqueness(trimmed, Employee.UNSAVED_ID, errors);
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return dao.insert(trimmed.toBuilder().id(Employee.UNSAVED_ID).build());
    }

    /**
     * Validates and stores several employees as one transaction.
     *
     * <p>Every record is validated before anything is written, and duplicate
     * codes <em>within the batch</em> are caught too, which a per-row check
     * against the database would miss.</p>
     *
     * @param employees the records to store
     * @return the stored records with their generated ids
     * @throws ValidationException if any record is invalid
     */
    public List<Employee> addAll(List<Employee> employees) throws ValidationException {
        if (employees == null || employees.isEmpty()) {
            return new ArrayList<Employee>();
        }
        Map<String, String> errors = new LinkedHashMap<String, String>();
        List<Employee> batch = new ArrayList<Employee>(employees.size());
        List<String> codesSoFar = new ArrayList<String>();

        for (int i = 0; i < employees.size(); i++) {
            Employee trimmed = normalise(employees.get(i));
            batch.add(trimmed);
            for (Map.Entry<String, String> e : validateFields(trimmed).entrySet()) {
                errors.put("[" + (i + 1) + "] " + e.getKey(), e.getValue());
            }
            Map<String, String> keyErrors = new LinkedHashMap<String, String>();
            checkUniqueness(trimmed, Employee.UNSAVED_ID, keyErrors);
            for (Map.Entry<String, String> e : keyErrors.entrySet()) {
                errors.put("[" + (i + 1) + "] " + e.getKey(), e.getValue());
            }
            String code = trimmed.getEmpCode().toLowerCase();
            if (codesSoFar.contains(code)) {
                errors.put("[" + (i + 1) + "] empCode",
                        "Employee code " + trimmed.getEmpCode() + " appears twice in the same batch.");
            }
            codesSoFar.add(code);
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return dao.insertAll(batch);
    }

    // ----------------------------------------------------------------- read

    /**
     * @param id the surrogate key
     * @return the employee, or {@code null} when the id is unknown
     */
    public Employee findById(int id) {
        return dao.findById(id);
    }

    /**
     * @param empCode the business key
     * @return the employee, or {@code null} when the code is unknown
     */
    public Employee findByEmpCode(String empCode) {
        return dao.findByEmpCode(empCode);
    }

    /** @return every employee, ordered by id. */
    public List<Employee> findAll() {
        return dao.findAll();
    }

    /**
     * @param query the filters to apply
     * @return the matching employees, ordered by name
     * @throws ValidationException if the salary range is inside out
     */
    public List<Employee> search(EmployeeQuery query) throws ValidationException {
        if (query != null && query.getMinSalary() != null && query.getMaxSalary() != null
                && query.getMinSalary().doubleValue() > query.getMaxSalary().doubleValue()) {
            throw new ValidationException("salary",
                    "The minimum salary is higher than the maximum salary.");
        }
        return dao.search(query);
    }

    /** @return aggregate figures computed by the database. */
    public EmployeeStats stats() {
        return dao.stats();
    }

    /** @return the number of stored employees. */
    public long count() {
        return dao.count();
    }

    // --------------------------------------------------------------- update

    /**
     * Validates and saves changes to an existing employee.
     *
     * @param employee the record to save; must carry a real id
     * @return the saved record
     * @throws ValidationException if a field is invalid, a key is taken, or the id is unknown
     */
    public Employee update(Employee employee) throws ValidationException {
        Employee trimmed = normalise(employee);
        if (trimmed.isNew()) {
            throw new ValidationException("id", "This employee has never been saved, so there is nothing to update.");
        }
        Map<String, String> errors = validateFields(trimmed);
        checkUniqueness(trimmed, trimmed.getId(), errors);
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        if (!dao.update(trimmed)) {
            throw new ValidationException("id", "No employee with id " + trimmed.getId() + " exists.");
        }
        return trimmed;
    }

    /**
     * Applies a percentage raise to one department inside a single transaction.
     *
     * @param department the department to raise
     * @param percent the raise percentage, must be between 0 (exclusive) and 100
     * @param ceiling the salary nobody may exceed afterwards
     * @return the number of employees raised; {@code 0} means the change was rolled back
     * @throws ValidationException if the arguments are outside policy
     */
    public int applyRaise(Department department, double percent, double ceiling) throws ValidationException {
        Map<String, String> errors = new LinkedHashMap<String, String>();
        if (department == null) {
            errors.put("department", "Choose a department. One of: " + Department.names() + ".");
        }
        if (percent <= 0d || percent > 100d) {
            errors.put("percent", "The raise must be greater than 0 and at most 100 percent.");
        }
        if (ceiling <= 0d) {
            errors.put("ceiling", "The salary ceiling must be greater than zero.");
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return dao.applyRaise(department, percent, ceiling);
    }

    // --------------------------------------------------------------- delete

    /**
     * @param id the surrogate key
     * @return {@code true} when a row was removed
     */
    public boolean delete(int id) {
        return dao.delete(id);
    }

    /**
     * @param empCode the business key
     * @return {@code true} when a row was removed
     */
    public boolean deleteByEmpCode(String empCode) {
        Employee found = dao.findByEmpCode(empCode);
        return found != null && dao.delete(found.getId());
    }

    /** @return the number of rows removed. */
    public int deleteAll() {
        return dao.deleteAll();
    }

    // ----------------------------------------------------------- demo data

    /**
     * Inserts a starter set of employees when the table is empty, so a fresh
     * checkout has something to show.
     *
     * @return the number of records seeded, {@code 0} if data was already there
     */
    public int seedIfEmpty() {
        if (dao.count() > 0L) {
            return 0;
        }
        try {
            return addAll(demoEmployees()).size();
        } catch (ValidationException e) {
            // The seed data is a compile-time constant, so this cannot happen
            // unless someone edits it badly; failing loudly is the right answer.
            throw new IllegalStateException("Built-in demo data is invalid: " + e.getMessage(), e);
        }
    }

    /** @return the built-in demo roster, useful to tests as well as to the seeder. */
    public static List<Employee> demoEmployees() {
        List<Employee> list = new ArrayList<Employee>();
        // Names, addresses and titles are kept short on purpose. The console
        // tables size their columns from the content, and the full dump report
        // has to stay inside the width of a standard terminal window.
        list.add(employee("EMP-1001", "Aarav Sharma", "aarav@acme.com",
                Department.ENGINEERING, "Sr. Software Engineer", 118000d, 2019, 3, 11));
        list.add(employee("EMP-1002", "Diya Nair", "diya@acme.com",
                Department.ENGINEERING, "Engineering Manager", 165000d, 2016, 7, 4));
        list.add(employee("EMP-1003", "Rohan Mehta", "rohan@acme.com",
                Department.SALES, "Account Executive", 72000d, 2021, 1, 18));
        list.add(employee("EMP-1004", "Ishita Rao", "ishita@acme.com",
                Department.MARKETING, "Content Strategist", 64000d, 2022, 9, 5));
        list.add(employee("EMP-1005", "Kabir Singh", "kabir@acme.com",
                Department.FINANCE, "Financial Analyst", 81000d, 2020, 4, 27));
        list.add(employee("EMP-1006", "Ananya Iyer", "ananya@acme.com",
                Department.HR, "HR Business Partner", 69000d, 2018, 11, 12));
        list.add(employee("EMP-1007", "Vikram Bose", "vikram@acme.com",
                Department.OPERATIONS, "Operations Lead", 93000d, 2017, 6, 2));
        list.add(employee("EMP-1008", "Meera Pillai", "meera@acme.com",
                Department.SUPPORT, "Support Specialist", 47000d, 2023, 2, 20));
        list.add(employee("EMP-1009", "Arjun Verma", "arjun@acme.com",
                Department.ENGINEERING, "Software Engineer", 88000d, 2022, 8, 15));
        list.add(employee("EMP-1010", "Sneha Nayar", "sneha@acme.com",
                Department.SALES, "Sales Director", 152000d, 2015, 10, 1));
        return list;
    }

    private static Employee employee(String code, String name, String email, Department department,
                                     String designation, double salary, int year, int month, int day) {
        return Employee.builder()
                .empCode(code)
                .name(name)
                .email(email)
                .department(department)
                .designation(designation)
                .salary(salary)
                .hireDate(LocalDate.of(year, month, day))
                .active(true)
                .build();
    }

    // ----------------------------------------------------------- validation

    /**
     * Checks every field and collects <em>all</em> the problems.
     *
     * @param e an already normalised record
     * @return field name to message; empty when the record is valid
     */
    private Map<String, String> validateFields(Employee e) {
        Map<String, String> errors = new LinkedHashMap<String, String>();
        if (e == null) {
            errors.put("employee", "There is no employee record to save.");
            return errors;
        }

        String code = e.getEmpCode();
        if (code.isEmpty()) {
            errors.put("empCode", "Employee code is required, for example EMP-1001.");
        } else if (code.length() > 16) {
            errors.put("empCode", "Employee code must be 16 characters or fewer.");
        } else if (!EMP_CODE.matcher(code).matches()) {
            errors.put("empCode", "Employee code should look like EMP-1001: letters, then digits.");
        }

        String name = e.getName();
        if (name.isEmpty()) {
            errors.put("name", "Name is required.");
        } else if (name.length() < 2 || name.length() > 120) {
            errors.put("name", "Name must be between 2 and 120 characters.");
        } else if (!NAME.matcher(name).matches()) {
            errors.put("name", "Name may contain letters, spaces, dots, apostrophes and hyphens only.");
        }

        String email = e.getEmail();
        if (email.isEmpty()) {
            errors.put("email", "Email is required.");
        } else if (email.length() > 160) {
            errors.put("email", "Email must be 160 characters or fewer.");
        } else if (!EMAIL.matcher(email).matches()) {
            errors.put("email", "Email looks invalid, expected something like name@acme.com.");
        }

        if (e.getDepartment() == null) {
            errors.put("department", "Department is required. One of: " + Department.names() + ".");
        }

        String designation = e.getDesignation();
        if (designation.isEmpty()) {
            errors.put("designation", "Designation is required, for example Software Engineer.");
        } else if (designation.length() < 2 || designation.length() > 80) {
            errors.put("designation", "Designation must be between 2 and 80 characters.");
        }

        double salary = e.getSalary();
        if (salary <= 0d) {
            errors.put("salary", "Salary must be greater than zero.");
        } else if (salary > MAX_SALARY) {
            errors.put("salary", "Salary must not exceed " + (long) MAX_SALARY + ".");
        }

        LocalDate hireDate = e.getHireDate();
        if (hireDate == null) {
            errors.put("hireDate", "Hire date is required, in yyyy-MM-dd form.");
        } else if (hireDate.isAfter(LocalDate.now())) {
            errors.put("hireDate", "Hire date cannot be in the future.");
        } else if (hireDate.isBefore(EARLIEST_HIRE_DATE)) {
            errors.put("hireDate", "Hire date cannot be before " + EARLIEST_HIRE_DATE + ".");
        }

        return errors;
    }

    /**
     * Adds duplicate-key problems to {@code errors}.
     *
     * @param excludeId the row allowed to already hold these values, so an
     *                  update can keep its own code and email
     */
    private void checkUniqueness(Employee e, int excludeId, Map<String, String> errors) {
        if (e == null) {
            return;
        }
        if (!e.getEmpCode().isEmpty() && !errors.containsKey("empCode")
                && dao.existsByEmpCode(e.getEmpCode(), excludeId)) {
            errors.put("empCode", "Employee code " + e.getEmpCode() + " is already in use.");
        }
        if (!e.getEmail().isEmpty() && !errors.containsKey("email")
                && dao.existsByEmail(e.getEmail(), excludeId)) {
            errors.put("email", "Email " + e.getEmail() + " is already in use.");
        }
    }

    /** Trims every text field so " EMP-1001 " and "EMP-1001" cannot both exist. */
    private static Employee normalise(Employee e) {
        if (e == null) {
            return null;
        }
        return e.toBuilder()
                .empCode(trim(e.getEmpCode()))
                .name(collapseSpaces(e.getName()))
                .email(trim(e.getEmail()).toLowerCase())
                .designation(collapseSpaces(e.getDesignation()))
                .build();
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String collapseSpaces(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        boolean lastWasSpace = true;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isWhitespace(ch)) {
                if (!lastWasSpace) {
                    sb.append(' ');
                }
                lastWasSpace = true;
            } else {
                sb.append(ch);
                lastWasSpace = false;
            }
        }
        return sb.toString().trim();
    }
}
