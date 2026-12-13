package com.analytics.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** SQL for the subjects table (a subject is just its name, so T = String). */
public class SubjectDao implements Dao<String, String> {
    private static final String SELECT_ONE = "SELECT subject_name FROM subjects WHERE subject_name = ?";
    private static final String SELECT_ALL = "SELECT subject_name FROM subjects ORDER BY subject_name";
    private static final String INSERT = "INSERT INTO subjects (subject_name) VALUES (?)";
    private static final String DELETE = "DELETE FROM subjects WHERE subject_name = ?";

    @Override
    public void save(Connection con, String subject) throws SQLException {
        if (findById(con, subject).isEmpty()) {
            try (PreparedStatement ps = con.prepareStatement(INSERT)) {
                ps.setString(1, subject);
                ps.executeUpdate();
            }
        }
    }

    @Override
    public Optional<String> findById(Connection con, String subject) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SELECT_ONE)) {
            ps.setString(1, subject);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
            }
        }
    }

    @Override
    public List<String> findAll(Connection con) throws SQLException {
        List<String> list = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(SELECT_ALL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(rs.getString("subject_name"));
            }
        }
        return list;
    }

    /** Marks of the subject are removed too (ON DELETE CASCADE in the table definition). */
    @Override
    public int delete(Connection con, String subject) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(DELETE)) {
            ps.setString(1, subject);
            return ps.executeUpdate();
        }
    }
}
