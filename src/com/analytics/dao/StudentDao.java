package com.analytics.dao;

import com.analytics.model.Student;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** SQL for the students table. Every statement is a PreparedStatement with ? placeholders (no string concatenation). */
public class StudentDao implements Dao<String, Student> {
    private static final String SELECT_ONE = "SELECT roll_no, name FROM students WHERE roll_no = ?";
    private static final String SELECT_ALL = "SELECT roll_no, name FROM students ORDER BY roll_no";
    private static final String INSERT = "INSERT INTO students (roll_no, name) VALUES (?, ?)";
    private static final String UPDATE = "UPDATE students SET name = ? WHERE roll_no = ?";
    private static final String DELETE = "DELETE FROM students WHERE roll_no = ?";

    public void insert(Connection con, Student s) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(INSERT)) {
            ps.setString(1, s.getRollNo());   // parameter binding: the value can never change the SQL itself
            ps.setString(2, s.getName());
            ps.executeUpdate();
        }
    }

    public int update(Connection con, Student s) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(UPDATE)) {
            ps.setString(1, s.getName());
            ps.setString(2, s.getRollNo());
            return ps.executeUpdate();        // number of changed rows
        }
    }

    @Override
    public void save(Connection con, Student s) throws SQLException {
        if (findById(con, s.getRollNo()).isPresent()) {
            update(con, s);
        } else {
            insert(con, s);
        }
    }

    @Override
    public Optional<Student> findById(Connection con, String rollNo) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SELECT_ONE)) {
            ps.setString(1, rollNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    @Override
    public List<Student> findAll(Connection con) throws SQLException {
        List<Student> list = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(SELECT_ALL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {       // cursor iteration: one row -> one Java object
                list.add(map(rs));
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

    /** ResultSet row -> Student object (typed getter by column name). */
    private Student map(ResultSet rs) throws SQLException {
        return new Student(rs.getString("roll_no"), rs.getString("name"));
    }
}
