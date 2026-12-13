package com.analytics.dao;

import com.analytics.model.ParentDetails;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * SQL for the parent_details table. It has a one-to-one relationship with students:
 * roll_no is both the PRIMARY KEY and a FOREIGN KEY to students(roll_no), so a student has at most one row
 * and the row disappears automatically when the student is deleted.
 */
public class ParentDetailsDao implements Dao<String, ParentDetails> {
    private static final String COLUMNS = "roll_no, father_name, mother_name, parent_phone, alternate_phone";
    private static final String SELECT_ONE = "SELECT " + COLUMNS + " FROM parent_details WHERE roll_no = ?";
    private static final String SELECT_ALL = "SELECT " + COLUMNS + " FROM parent_details ORDER BY roll_no";
    private static final String INSERT =
            "INSERT INTO parent_details (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?)";
    private static final String UPDATE =
            "UPDATE parent_details SET father_name = ?, mother_name = ?, parent_phone = ?, alternate_phone = ? "
            + "WHERE roll_no = ?";
    private static final String DELETE = "DELETE FROM parent_details WHERE roll_no = ?";
    // JOIN with students so the teacher can search by the STUDENT's name or roll number
    private static final String SEARCH =
            "SELECT p.roll_no, p.father_name, p.mother_name, p.parent_phone, p.alternate_phone "
            + "FROM parent_details p JOIN students s ON s.roll_no = p.roll_no "
            + "WHERE s.name LIKE ? OR s.roll_no LIKE ? ORDER BY p.roll_no";

    public void insert(Connection con, ParentDetails p) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(INSERT)) {
            ps.setString(1, p.getRollNo());
            ps.setString(2, p.getFatherName());
            ps.setString(3, p.getMotherName());
            ps.setString(4, p.getParentPhone());
            setNullableString(ps, 5, p.getAlternatePhone());
            ps.executeUpdate();
        }
    }

    public int update(Connection con, ParentDetails p) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(UPDATE)) {
            ps.setString(1, p.getFatherName());
            ps.setString(2, p.getMotherName());
            ps.setString(3, p.getParentPhone());
            setNullableString(ps, 4, p.getAlternatePhone());
            ps.setString(5, p.getRollNo());
            return ps.executeUpdate();
        }
    }

    @Override
    public void save(Connection con, ParentDetails p) throws SQLException {
        if (findById(con, p.getRollNo()).isPresent()) {
            update(con, p);
        } else {
            insert(con, p);
        }
    }

    @Override
    public Optional<ParentDetails> findById(Connection con, String rollNo) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SELECT_ONE)) {
            ps.setString(1, rollNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    @Override
    public List<ParentDetails> findAll(Connection con) throws SQLException {
        List<ParentDetails> list = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(SELECT_ALL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(map(rs));
            }
        }
        return list;
    }

    /** Parents of the students whose name or roll number contains the text. */
    public List<ParentDetails> search(Connection con, String text) throws SQLException {
        List<ParentDetails> list = new ArrayList<>();
        String pattern = "%" + text.replace("%", "").replace("_", "") + "%";
        try (PreparedStatement ps = con.prepareStatement(SEARCH)) {
            ps.setString(1, pattern);
            ps.setString(2, pattern);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(map(rs));
                }
            }
        }
        return list;
    }

    @Override
    public int delete(Connection con, String rollNo) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(DELETE)) {
            ps.setString(1, rollNo);
            return ps.executeUpdate();
        }
    }

    private ParentDetails map(ResultSet rs) throws SQLException {
        return new ParentDetails(rs.getString("roll_no"), rs.getString("father_name"),
                rs.getString("mother_name"), rs.getString("parent_phone"),
                rs.getString("alternate_phone")); // NULL in the database becomes null in Java
    }

    private void setNullableString(PreparedStatement ps, int index, String value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value);
        }
    }
}
