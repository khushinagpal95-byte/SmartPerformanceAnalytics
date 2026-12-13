package com.analytics.dao;

import com.analytics.exception.InvalidMarksException;
import com.analytics.model.SubjectRecord;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** SQL for the marks table. The primary key has two columns (roll_no + subject_name), so this DAO has its own methods. */
public class MarksDao {
    private static final String SELECT_ALL =
            "SELECT roll_no, subject_name, assessment, assignment, attendance FROM marks ORDER BY subject_name";
    private static final String SELECT_KEYS = "SELECT roll_no, subject_name FROM marks";
    private static final String INSERT =
            "INSERT INTO marks (roll_no, subject_name, assessment, assignment, attendance) VALUES (?, ?, ?, ?, ?)";
    private static final String UPDATE =
            "UPDATE marks SET assessment = ?, assignment = ?, attendance = ? WHERE roll_no = ? AND subject_name = ?";
    private static final String DELETE = "DELETE FROM marks WHERE roll_no = ? AND subject_name = ?";

    /** One row of the marks table: whose record it is + the record itself. */
    public record MarkRow(String rollNo, SubjectRecord record) {
    }

    public static String key(String rollNo, String subject) {
        return rollNo + "|" + subject;
    }

    public void insert(Connection con, String rollNo, SubjectRecord r) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(INSERT)) {
            ps.setString(1, rollNo);
            ps.setString(2, r.getSubject());
            ps.setDouble(3, r.getAssessmentMarks());
            ps.setDouble(4, r.getAssignmentScore());
            ps.setDouble(5, r.getAttendancePercent());
            ps.executeUpdate();
        }
    }

    public int update(Connection con, String rollNo, SubjectRecord r) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(UPDATE)) {
            ps.setDouble(1, r.getAssessmentMarks());
            ps.setDouble(2, r.getAssignmentScore());
            ps.setDouble(3, r.getAttendancePercent());
            ps.setString(4, rollNo);
            ps.setString(5, r.getSubject());
            return ps.executeUpdate();
        }
    }

    public int delete(Connection con, String rollNo, String subject) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(DELETE)) {
            ps.setString(1, rollNo);
            ps.setString(2, subject);
            return ps.executeUpdate();
        }
    }

    /** Keys ("roll|subject") of all rows that exist now. Used to decide between INSERT, UPDATE and DELETE. */
    public Set<String> findAllKeys(Connection con) throws SQLException {
        Set<String> keys = new HashSet<>();
        try (PreparedStatement ps = con.prepareStatement(SELECT_KEYS);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                keys.add(key(rs.getString("roll_no"), rs.getString("subject_name")));
            }
        }
        return keys;
    }

    public List<MarkRow> findAll(Connection con) throws SQLException {
        List<MarkRow> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(SELECT_ALL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                try {
                    rows.add(new MarkRow(rs.getString("roll_no"), new SubjectRecord(
                            rs.getString("subject_name"),
                            rs.getDouble("assessment"),
                            rs.getDouble("assignment"),
                            rs.getDouble("attendance"))));
                } catch (InvalidMarksException e) {
                    System.out.println("  [warning] ignored invalid row in marks table: " + e.getMessage());
                }
            }
        }
        return rows;
    }
}
