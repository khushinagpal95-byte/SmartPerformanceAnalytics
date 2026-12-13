import com.analytics.exception.DataStorageException;
import com.analytics.model.ParentDetails;
import com.analytics.model.Student;
import com.analytics.model.SubjectRecord;
import com.analytics.storage.JdbcDataStore;
import com.analytics.util.SampleData;

import java.util.List;

/**
 * OPTIONAL test against a REAL MySQL server. It is skipped unless you start it with your own settings:
 *
 *   java -cp "out:out-tests:lib/*" -Ddb.url="jdbc:mysql://localhost:3306/smart_analytics_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true"
 *        -Ddb.user=root -Ddb.password=yourpassword JdbcLiveTest
 *
 * WARNING: the test replaces all rows of the database it connects to, so the URL must contain the word "test"
 * (a separate database), never your real smart_analytics data.
 */
public class JdbcLiveTest {
    static int passed = 0, failed = 0;

    public static void main(String[] args) throws Exception {
        String url = System.getProperty("db.url");
        if (url == null) {
            System.out.println("SKIPPED: no -Ddb.url given, so no real MySQL test was run. (See the comment at the top of this file.)");
            return;
        }
        if (!url.toLowerCase().contains("test")) {
            System.out.println("REFUSED: the database name in db.url must contain \"test\" to protect your real data.");
            System.exit(2);
        }
        JdbcDataStore store = new JdbcDataStore(url, System.getProperty("db.user", "root"), System.getProperty("db.password", ""));
        check("connected and migrated", true);

        List<Student> sample = SampleData.createStudents();
        store.save(sample, SampleData.getSubjects());
        List<Student> loaded = store.loadStudents();
        check("CRUD: 6 students saved and loaded", loaded.size() == 6);
        Student s103 = loaded.stream().filter(s -> s.getRollNo().equals("S103")).findFirst().get();
        check("marks mapped from ResultSet", s103.getRecord("Physics").getAttendancePercent() == 70.0);
        check("parent details mapped (father)", s103.getParentDetails().getFatherName().equals("Harpreet Singh"));
        check("alternate phone NULL -> null", loaded.stream().filter(s -> s.getRollNo().equals("S102")).findFirst().get().getParentDetails().getAlternatePhone() == null);

        s103.setName("Kabir S Singh");
        s103.setParentDetails(new ParentDetails("S103", "Harpreet Singh", "Manjit Kaur", "9876500999", null));
        s103.removeRecord("Java");
        store.save(loaded, SampleData.getSubjects());
        Student again = store.loadStudents().stream().filter(s -> s.getRollNo().equals("S103")).findFirst().get();
        check("UPDATE: name changed", again.getName().equals("Kabir S Singh"));
        check("UPDATE: parent phone changed", again.getParentDetails().getParentPhone().equals("9876500999"));
        check("DELETE: removed marks are gone", again.getRecord("Java") == null);

        check("search parents by student name (JOIN + LIKE)", store.searchParentDetails("kabir").size() == 1);
        check("search parents by roll number", store.searchParentDetails("S105").size() == 1);
        check("DatabaseMetaData lists the tables", store.inspect().tables().size() >= 4 && !store.inspect().productName().isEmpty());

        List<Student> before = store.loadStudents();
        List<Student> broken = store.loadStudents();
        broken.get(0).setName("N".repeat(60));                       // longer than VARCHAR(40): MySQL rejects it
        broken.get(1).setName("Changed Before Failure");
        boolean thrown = false;
        try { store.save(broken, SampleData.getSubjects()); } catch (DataStorageException e) { thrown = true; System.out.println("  (expected error) " + e.getMessage()); }
        List<Student> after = store.loadStudents();
        check("TRANSACTION: failing save throws", thrown);
        check("TRANSACTION: rollback left the old data untouched", after.get(1).getName().equals(before.get(1).getName()));

        List<Student> fewer = store.loadStudents();
        fewer.remove(0);
        store.save(fewer, SampleData.getSubjects());
        check("student deleted with ON DELETE CASCADE (marks + parents)", store.loadStudents().size() == 5 && store.searchParentDetails("S101").isEmpty());

        System.out.println("\nPassed: " + passed + "  Failed: " + failed);
        if (failed > 0) System.exit(1);
    }

    static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("  PASS  " + name); } else { failed++; System.out.println("  FAIL  " + name); }
    }
}
