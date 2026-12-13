package com.analytics.dao;

import java.sql.SQLException;

/** Turns an SQLException into one readable line (SQLState + vendor error code + message). */
public final class JdbcErrors {
    private JdbcErrors() {
    }

    public static String describe(SQLException e) {
        return "SQLState=" + e.getSQLState() + ", ErrorCode=" + e.getErrorCode() + ", Message=" + e.getMessage();
    }
}
