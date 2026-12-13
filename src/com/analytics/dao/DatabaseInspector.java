package com.analytics.dao;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Shows what JDBC can tell us about the database:
 *   DatabaseMetaData  -> product name/version, driver name/version, URL, list of tables
 *   ResultSetMetaData -> number, names and types of the columns of a query result
 */
public final class DatabaseInspector {
    private DatabaseInspector() {
    }

    public record ColumnInfo(String name, String type) {
    }

    public record TableInfo(String name, long rowCount, List<ColumnInfo> columns) {
    }

    public record DatabaseInfo(String productName, String productVersion, String driverName, String driverVersion,
                               String url, int jdbcMajorVersion, List<TableInfo> tables) {
    }

    public static DatabaseInfo inspect(Connection con) throws SQLException {
        DatabaseMetaData meta = con.getMetaData();
        List<String> tableNames = new ArrayList<>();
        try (ResultSet rs = meta.getTables(con.getCatalog(), null, "%", new String[]{"TABLE"})) {
            while (rs.next()) {
                tableNames.add(rs.getString("TABLE_NAME"));
            }
        }
        List<TableInfo> tables = new ArrayList<>();
        for (String table : tableNames) {
            tables.add(describeTable(con, table));
        }
        return new DatabaseInfo(meta.getDatabaseProductName(), meta.getDatabaseProductVersion(),
                meta.getDriverName(), meta.getDriverVersion(), meta.getURL(), meta.getJDBCMajorVersion(), tables);
    }

    /**
     * A plain Statement is fine here because the table name comes from the database's own metadata,
     * never from the user. (For anything that contains user input we always use PreparedStatement.)
     */
    private static TableInfo describeTable(Connection con, String table) throws SQLException {
        List<ColumnInfo> columns = new ArrayList<>();
        long rows = 0;
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM " + table + " WHERE 1 = 0")) {
            ResultSetMetaData rsm = rs.getMetaData();
            for (int i = 1; i <= rsm.getColumnCount(); i++) {        // JDBC columns start at 1, not 0
                columns.add(new ColumnInfo(rsm.getColumnName(i), rsm.getColumnTypeName(i)));
            }
        }
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            if (rs.next()) {
                rows = rs.getLong(1);
            }
        }
        return new TableInfo(table, rows, columns);
    }
}
