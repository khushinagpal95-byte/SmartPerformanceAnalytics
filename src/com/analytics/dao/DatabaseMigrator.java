package com.analytics.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Safe, repeatable database upgrades ("migrations").
 * The table schema_version remembers which versions were already applied, so running the program again never
 * repeats a step. Every step only uses CREATE TABLE IF NOT EXISTS: existing tables and rows are never dropped or
 * changed. The same SQL is also available as plain files in database/migrations/.
 */
public class DatabaseMigrator {

    /** One upgrade step: a version number, a description and the SQL statements to run. */
    private record Migration(int version, String description, List<String> statements) {
    }

    private static final String CREATE_VERSION_TABLE =
            "CREATE TABLE IF NOT EXISTS schema_version ("
            + "version INT PRIMARY KEY, "
            + "description VARCHAR(100) NOT NULL, "
            + "applied_on TIMESTAMP DEFAULT CURRENT_TIMESTAMP)";

    private static final List<Migration> MIGRATIONS = List.of(
            new Migration(1, "Original tables: students, subjects, marks", List.of(
                    "CREATE TABLE IF NOT EXISTS students ("
                    + "roll_no VARCHAR(15) PRIMARY KEY, "
                    + "name VARCHAR(40) NOT NULL)",
                    "CREATE TABLE IF NOT EXISTS subjects ("
                    + "subject_name VARCHAR(30) PRIMARY KEY)",
                    "CREATE TABLE IF NOT EXISTS marks ("
                    + "roll_no VARCHAR(15) NOT NULL, "
                    + "subject_name VARCHAR(30) NOT NULL, "
                    + "assessment DOUBLE NOT NULL, "
                    + "assignment DOUBLE NOT NULL, "
                    + "attendance DOUBLE NOT NULL, "
                    + "PRIMARY KEY (roll_no, subject_name), "
                    + "FOREIGN KEY (roll_no) REFERENCES students(roll_no) ON DELETE CASCADE, "
                    + "FOREIGN KEY (subject_name) REFERENCES subjects(subject_name) ON DELETE CASCADE)")),
            new Migration(2, "Add parent_details table (one row per student)", List.of(
                    "CREATE TABLE IF NOT EXISTS parent_details ("
                    + "roll_no VARCHAR(15) PRIMARY KEY, "
                    + "father_name VARCHAR(40) NOT NULL, "
                    + "mother_name VARCHAR(40) NOT NULL, "
                    + "parent_phone VARCHAR(15) NOT NULL, "
                    + "alternate_phone VARCHAR(15) NULL, "
                    + "FOREIGN KEY (roll_no) REFERENCES students(roll_no) ON DELETE CASCADE)")));

    /** Applies every migration that has not been applied yet. Returns a log of what happened. */
    public List<String> migrate(Connection con) throws SQLException {
        List<String> log = new ArrayList<>();
        try (Statement st = con.createStatement()) {
            st.executeUpdate(CREATE_VERSION_TABLE);
        }
        Set<Integer> applied = loadAppliedVersions(con);

        for (Migration m : MIGRATIONS) {
            if (applied.contains(m.version())) {
                continue;
            }
            boolean oldAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                try (Statement st = con.createStatement()) {
                    for (String sql : m.statements()) {
                        st.executeUpdate(sql);
                    }
                }
                try (PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO schema_version (version, description) VALUES (?, ?)")) {
                    ps.setInt(1, m.version());
                    ps.setString(2, m.description());
                    ps.executeUpdate();
                }
                con.commit();
                log.add("Applied migration V" + m.version() + ": " + m.description());
            } catch (SQLException e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(oldAutoCommit);
            }
        }
        return log;
    }

    private Set<Integer> loadAppliedVersions(Connection con) throws SQLException {
        Set<Integer> versions = new HashSet<>();
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT version FROM schema_version")) {
            while (rs.next()) {
                versions.add(rs.getInt("version"));
            }
        }
        return versions;
    }

    public static int latestVersion() {
        return MIGRATIONS.get(MIGRATIONS.size() - 1).version();
    }
}
