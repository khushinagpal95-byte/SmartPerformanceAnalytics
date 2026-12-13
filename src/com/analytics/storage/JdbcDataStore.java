package com.analytics.storage;

import com.analytics.dao.DatabaseInspector;
import com.analytics.dao.DatabaseMigrator;
import com.analytics.dao.JdbcErrors;
import com.analytics.dao.MarksDao;
import com.analytics.dao.ParentDetailsDao;
import com.analytics.dao.StudentDao;
import com.analytics.dao.SubjectDao;
import com.analytics.exception.DataStorageException;
import com.analytics.model.ParentDetails;
import com.analytics.model.Student;
import com.analytics.model.SubjectRecord;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MySQL persistence using JDBC.
 *
 * JDBC architecture (top to bottom):
 *   this class + the DAO classes  ->  java.sql API (Connection, PreparedStatement, ResultSet)
 *   ->  DriverManager picks the driver that understands the JDBC URL  ->  MySQL Connector/J driver  ->  MySQL server
 *
 * Tables: students, subjects, marks, parent_details (+ schema_version). See database/schema.sql.
 *
 * save() still receives the complete current data (the DataStore interface did not change), but it no longer
 * deletes and re-inserts everything. It COMPARES with the database and only runs the INSERT / UPDATE / DELETE
 * that are really needed, all inside ONE transaction (commit if everything worked, rollback on any SQLException).
 * That keeps existing rows and the new parent_details rows safe.
 */
public class JdbcDataStore implements DataStore {
    private static final String MYSQL_DRIVER = "com.mysql.cj.jdbc.Driver";

    private final String url;
    private final String user;
    private final String password;

    // DAO-style separation: one DAO object per table
    private final StudentDao studentDao = new StudentDao();
    private final SubjectDao subjectDao = new SubjectDao();
    private final MarksDao marksDao = new MarksDao();
    private final ParentDetailsDao parentDao = new ParentDetailsDao();

    /** Connects once to check the settings and upgrades the database tables if needed (migrations). */
    public JdbcDataStore(String url, String user, String password) throws DataStorageException {
        this(url, user, password, MYSQL_DRIVER);
    }

    /** Pass driverClass = null when the driver registers itself (used by the tests). */
    public JdbcDataStore(String url, String user, String password, String driverClass) throws DataStorageException {
        this.url = url;
        this.user = user;
        this.password = password;
        if (driverClass != null) {
            try {
                Class.forName(driverClass);   // loading the class registers the driver with DriverManager
            } catch (ClassNotFoundException e) {
                throw new DataStorageException(
                        "MySQL driver not found. Download mysql-connector-j and put the .jar file in the lib folder.", e);
            }
        }
        migrateDatabase();
    }

    @Override
    public String getDescription() {
        return "MySQL database";
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    private void migrateDatabase() throws DataStorageException {
        try (Connection con = connect()) {
            for (String line : new DatabaseMigrator().migrate(con)) {
                System.out.println("  [database] " + line);
            }
        } catch (SQLException e) {
            throw new DataStorageException("Could not connect to MySQL: " + e.getMessage(), e);
        }
    }

    // ================= save (one transaction) =================

    @Override
    public void save(Collection<Student> students, Collection<String> subjects) throws DataStorageException {
        try (Connection con = connect()) {          // try-with-resources closes the connection even on errors
            con.setAutoCommit(false);               // start a transaction: everything is saved or nothing is
            try {
                syncSubjects(con, subjects);
                syncStudents(con, students);
                syncMarks(con, students);
                syncParentDetails(con, students);
                con.commit();                       // all steps worked -> make the changes permanent
            } catch (SQLException e) {
                System.out.println("  [database] rolling back: " + JdbcErrors.describe(e));
                con.rollback();                     // any step failed -> undo ALL steps
                throw e;
            }
        } catch (SQLException e) {
            throw new DataStorageException("Could not save data to MySQL: " + e.getMessage()
                    + " (" + JdbcErrors.describe(e) + ")", e);
        }
    }

    private void syncSubjects(Connection con, Collection<String> subjects) throws SQLException {
        Set<String> inDb = new HashSet<>(subjectDao.findAll(con));
        for (String subject : subjects) {
            if (!inDb.remove(subject)) {
                subjectDao.save(con, subject);       // new subject
            }
        }
        for (String removed : inDb) {                // still in the set = no longer wanted
            subjectDao.delete(con, removed);         // its marks go too (ON DELETE CASCADE)
        }
    }

    private void syncStudents(Connection con, Collection<Student> students) throws SQLException {
        Set<String> inDb = new HashSet<>();
        for (Student s : studentDao.findAll(con)) {
            inDb.add(s.getRollNo());
        }
        for (Student s : students) {
            if (inDb.remove(s.getRollNo())) {
                studentDao.update(con, s);
            } else {
                studentDao.insert(con, s);
            }
        }
        for (String removed : inDb) {
            studentDao.delete(con, removed);         // marks and parent_details go too (ON DELETE CASCADE)
        }
    }

    private void syncMarks(Connection con, Collection<Student> students) throws SQLException {
        Set<String> inDb = marksDao.findAllKeys(con);
        for (Student s : students) {
            for (SubjectRecord r : s.getRecords()) {
                if (inDb.remove(MarksDao.key(s.getRollNo(), r.getSubject()))) {
                    marksDao.update(con, s.getRollNo(), r);
                } else {
                    marksDao.insert(con, s.getRollNo(), r);
                }
            }
        }
        for (String key : inDb) {                    // marks that the teacher removed
            String[] parts = key.split("\\|", 2);
            marksDao.delete(con, parts[0], parts[1]);
        }
    }

    private void syncParentDetails(Connection con, Collection<Student> students) throws SQLException {
        Set<String> inDb = new HashSet<>();
        for (ParentDetails p : parentDao.findAll(con)) {
            inDb.add(p.getRollNo());
        }
        for (Student s : students) {
            ParentDetails p = s.getParentDetails();
            if (p == null) {
                continue;
            }
            if (inDb.remove(s.getRollNo())) {
                parentDao.update(con, p);
            } else {
                parentDao.insert(con, p);
            }
        }
        for (String roll : inDb) {                   // details removed in memory, or student without details
            boolean stillWanted = students.stream().anyMatch(s -> s.getRollNo().equals(roll) && s.hasParentDetails());
            if (!stillWanted) {
                parentDao.delete(con, roll);
            }
        }
    }

    // ================= load =================

    @Override
    public List<Student> loadStudents() throws DataStorageException {
        Map<String, Student> students = new LinkedHashMap<>();
        try (Connection con = connect()) {
            for (Student s : studentDao.findAll(con)) {
                students.put(s.getRollNo(), s);
            }
            for (MarksDao.MarkRow row : marksDao.findAll(con)) {
                Student s = students.get(row.rollNo());
                if (s != null) {
                    s.putRecord(row.record());
                }
            }
            for (ParentDetails p : parentDao.findAll(con)) {
                Student s = students.get(p.getRollNo());
                if (s != null) {
                    s.setParentDetails(p);
                }
            }
        } catch (SQLException e) {
            throw new DataStorageException("Could not read students from MySQL: " + e.getMessage(), e);
        }
        return new ArrayList<>(students.values());
    }

    @Override
    public List<String> loadSubjects() throws DataStorageException {
        try (Connection con = connect()) {
            return subjectDao.findAll(con);
        } catch (SQLException e) {
            throw new DataStorageException("Could not read subjects from MySQL: " + e.getMessage(), e);
        }
    }

    // ================= extra JDBC features =================

    /** Parent details of students whose name or roll number contains the text (SQL JOIN + LIKE). */
    public List<ParentDetails> searchParentDetails(String text) throws DataStorageException {
        try (Connection con = connect()) {
            return parentDao.search(con, text);
        } catch (SQLException e) {
            throw new DataStorageException("Could not search parent details: " + e.getMessage(), e);
        }
    }

    /** DatabaseMetaData + ResultSetMetaData information, shown on the dashboard's monitoring page. */
    public DatabaseInspector.DatabaseInfo inspect() throws DataStorageException {
        try (Connection con = connect()) {
            return DatabaseInspector.inspect(con);
        } catch (SQLException e) {
            throw new DataStorageException("Could not read database information: " + e.getMessage(), e);
        }
    }
}
