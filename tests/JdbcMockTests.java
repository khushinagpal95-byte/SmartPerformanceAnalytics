import com.analytics.exception.DataStorageException;
import com.analytics.model.ParentDetails;
import com.analytics.model.Student;
import com.analytics.model.SubjectRecord;
import com.analytics.storage.JdbcDataStore;

import java.util.List;

/**
 * Tests of the JDBC code with a FAKE driver (see MockJdbc). They prove that the Java code
 * - runs the migrations once, - uses PreparedStatement with bound parameters, - commits one transaction,
 * - rolls back when a statement fails, - maps ResultSet rows to objects.
 * They do NOT prove that the SQL text is accepted by a real MySQL server (that needs JdbcLiveTest).
 */
public class JdbcMockTests {
    static int passed = 0, failed = 0;

    public static void main(String[] args) throws Exception {
        MockJdbc.install();
        testMigrationsRunOnce();
        testMigrationsSkippedWhenApplied();
        testSaveInsertsInOneTransaction();
        testSaveSyncsExistingRows();
        testRollbackOnFailure();
        testLoadMapsRows();
        testParametersAreBoundNotConcatenated();
        System.out.println("\nPassed: " + passed + "  Failed: " + failed);
        if (failed > 0) System.exit(1);
    }

    static JdbcDataStore store() throws DataStorageException {
        return new JdbcDataStore("jdbc:mock:test", "u", "p", null);
    }

    static Student sampleStudent() throws Exception {
        Student s = new Student("S1", "Asha Rao");
        s.putRecord(new SubjectRecord("Java", 60, 18, 70));
        s.setParentDetails(new ParentDetails("S1", "Ravi Rao", "Mala Rao", "9876543210", null));
        return s;
    }

    static void testMigrationsRunOnce() throws Exception {
        MockJdbc.reset();
        store();
        check("migration V1 recorded", MockJdbc.logged("INSERT INTO schema_version") && MockJdbc.logged("[1, Original tables"));
        check("migration V2 creates parent_details", MockJdbc.logged("CREATE TABLE IF NOT EXISTS parent_details"));
        check("parent_details has foreign key to students", MockJdbc.logged("FOREIGN KEY (roll_no) REFERENCES students(roll_no)"));
        check("no table is ever dropped", !MockJdbc.logged("DROP"));
        check("each migration is committed", MockJdbc.count("COMMIT") == 2);
    }

    static void testMigrationsSkippedWhenApplied() throws Exception {
        MockJdbc.reset();
        MockJdbc.rows.put("SELECT version FROM schema_version", List.of(MockJdbc.row("version", 1), MockJdbc.row("version", 2)));
        store();
        check("already applied migrations are skipped", !MockJdbc.logged("CREATE TABLE IF NOT EXISTS students")
                && !MockJdbc.logged("CREATE TABLE IF NOT EXISTS parent_details"));
    }

    static void testSaveInsertsInOneTransaction() throws Exception {
        JdbcDataStore s = store();
        MockJdbc.reset();
        s.save(List.of(sampleStudent()), List.of("Java"));
        check("auto-commit switched off", MockJdbc.logged("setAutoCommit false"));
        check("subject inserted with PreparedStatement", MockJdbc.logged("PREPARED-UPDATE INSERT INTO subjects (subject_name) VALUES (?) [Java]"));
        check("student inserted with bound values", MockJdbc.logged("PREPARED-UPDATE INSERT INTO students (roll_no, name) VALUES (?, ?) [S1, Asha Rao]"));
        check("marks inserted with bound numbers", MockJdbc.logged("INSERT INTO marks") && MockJdbc.logged("[S1, Java, 60.0, 18.0, 70.0]"));
        check("parent details inserted (NULL alternate phone)", MockJdbc.logged("INSERT INTO parent_details") && MockJdbc.logged("[S1, Ravi Rao, Mala Rao, 9876543210, null]"));
        check("exactly one COMMIT", MockJdbc.count("COMMIT") == 1);
        check("no ROLLBACK when everything works", MockJdbc.count("ROLLBACK") == 0);
        check("no DELETE FROM students (old data is preserved)", !MockJdbc.logged("DELETE FROM students"));
    }

    static void testSaveSyncsExistingRows() throws Exception {
        JdbcDataStore s = store();
        MockJdbc.reset();
        MockJdbc.rows.put("FROM students ORDER BY", List.of(MockJdbc.row("roll_no", "S1", "name", "Old Name"), MockJdbc.row("roll_no", "S9", "name", "Gone Student")));
        MockJdbc.rows.put("SELECT roll_no, subject_name FROM marks", List.of(MockJdbc.row("roll_no", "S1", "subject_name", "Java")));
        MockJdbc.rows.put("FROM parent_details ORDER BY", List.of(MockJdbc.row("roll_no", "S1", "father_name", "A B", "mother_name", "C D", "parent_phone", "9876500000", "alternate_phone", null)));
        s.save(List.of(sampleStudent()), List.of("Java"));
        check("existing student is UPDATED, not inserted", MockJdbc.logged("UPDATE students SET name = ? WHERE roll_no = ? [Asha Rao, S1]") && !MockJdbc.logged("INSERT INTO students"));
        check("existing marks are UPDATED", MockJdbc.logged("UPDATE marks SET") && !MockJdbc.logged("INSERT INTO marks"));
        check("existing parent details are UPDATED", MockJdbc.logged("UPDATE parent_details SET") && !MockJdbc.logged("INSERT INTO parent_details"));
        check("removed student is DELETED by key", MockJdbc.logged("DELETE FROM students WHERE roll_no = ? [S9]"));
        check("still one transaction", MockJdbc.count("COMMIT") == 1);
    }

    static void testRollbackOnFailure() throws Exception {
        JdbcDataStore s = store();
        MockJdbc.reset();
        MockJdbc.failOnSqlContaining = "INSERT INTO parent_details";   // the LAST step fails
        boolean thrown = false;
        String message = "";
        try {
            s.save(List.of(sampleStudent()), List.of("Java"));
        } catch (DataStorageException e) {
            thrown = true;
            message = e.getMessage();
        }
        check("failure becomes DataStorageException", thrown);
        check("message contains SQLState and error code", message.contains("SQLState=23000") && message.contains("ErrorCode=1062"));
        check("ROLLBACK was called", MockJdbc.count("ROLLBACK") == 1);
        check("COMMIT was never called", MockJdbc.count("COMMIT") == 0);
        check("connection is closed (try-with-resources)", MockJdbc.count("close-connection") >= 1);
    }

    static void testLoadMapsRows() throws Exception {
        JdbcDataStore s = store();
        MockJdbc.reset();
        MockJdbc.rows.put("FROM students ORDER BY", List.of(MockJdbc.row("roll_no", "S1", "name", "Asha Rao"), MockJdbc.row("roll_no", "S2", "name", "Bhavya Singh")));
        MockJdbc.rows.put("FROM marks ORDER BY", List.of(MockJdbc.row("roll_no", "S1", "subject_name", "Java", "assessment", 60.0, "assignment", 18.0, "attendance", 70.0)));
        MockJdbc.rows.put("FROM parent_details ORDER BY", List.of(MockJdbc.row("roll_no", "S2", "father_name", "Hari Singh", "mother_name", "Gita Singh", "parent_phone", "9876511111", "alternate_phone", "9876522222")));
        List<Student> list = s.loadStudents();
        check("two Student objects created from rows", list.size() == 2);
        check("marks attached to the right student", list.get(0).getRecord("Java") != null && Math.abs(list.get(0).getRecord("Java").getTotal() - 85.0) < 1e-9);
        check("parent details attached", list.get(1).hasParentDetails() && list.get(1).getParentDetails().getFatherName().equals("Hari Singh"));
        check("student without parent row has none", !list.get(0).hasParentDetails());
        check("alternate phone mapped", "9876522222".equals(list.get(1).getParentDetails().getAlternatePhone()));
    }

    static void testParametersAreBoundNotConcatenated() throws Exception {
        JdbcDataStore s = store();
        MockJdbc.reset();
        Student evil = new Student("S7", "x'); DROP TABLE students; --");
        s.save(List.of(evil), List.of());
        boolean sqlTextClean = MockJdbc.log.stream().filter(l -> l.startsWith("PREPARED-UPDATE"))
                .allMatch(l -> l.substring(0, l.indexOf(" [")).indexOf("DROP") < 0);
        check("dangerous text is only a parameter value, never part of the SQL", sqlTextClean && MockJdbc.logged("[S7, x'); DROP TABLE students; --]"));
    }

    static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("  PASS  " + name); }
        else { failed++; System.out.println("  FAIL  " + name); }
    }
}
