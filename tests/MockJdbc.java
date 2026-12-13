import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * A fake JDBC driver ("jdbc:mock:...") built with java.lang.reflect.Proxy. It does NOT run SQL.
 * It records every call (SQL text, bound parameters, commit, rollback, ...) so the tests can check that the
 * Java code uses PreparedStatement correctly and handles transactions correctly. It can also return prepared
 * rows for SELECT statements and fail on purpose to test rollback.
 */
public class MockJdbc {
    public static final List<String> log = new ArrayList<>();
    /** key = text that must be contained in the SQL, value = rows (column name -> value). */
    public static final Map<String, List<Map<String, Object>>> rows = new LinkedHashMap<>();
    /** Fail the executeUpdate whose SQL contains this text (null = never fail). */
    public static String failOnSqlContaining = null;

    public static void reset() {
        log.clear();
        rows.clear();
        failOnSqlContaining = null;
    }

    public static void install() throws SQLException {
        DriverManager.registerDriver(new MockDriver());
    }

    public static long count(String prefix) {
        return log.stream().filter(l -> l.startsWith(prefix)).count();
    }

    public static boolean logged(String part) {
        return log.stream().anyMatch(l -> l.contains(part));
    }

    public static Map<String, Object> row(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    static class MockDriver implements Driver {
        public Connection connect(String url, Properties info) {
            return url.startsWith("jdbc:mock:") ? connection() : null;
        }

        public boolean acceptsURL(String url) {
            return url.startsWith("jdbc:mock:");
        }

        public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
            return new DriverPropertyInfo[0];
        }

        public int getMajorVersion() {
            return 1;
        }

        public int getMinorVersion() {
            return 0;
        }

        public boolean jdbcCompliant() {
            return false;
        }

        public Logger getParentLogger() {
            return Logger.getGlobal();
        }
    }

    private static Connection connection() {
        InvocationHandler h = (proxy, method, args) -> {
            switch (method.getName()) {
                case "setAutoCommit": log.add("setAutoCommit " + args[0]); return null;
                case "getAutoCommit": return true;
                case "commit": log.add("COMMIT"); return null;
                case "rollback": log.add("ROLLBACK"); return null;
                case "close": log.add("close-connection"); return null;
                case "createStatement": return statement();
                case "prepareStatement": return prepared((String) args[0]);
                default: return defaultValue(method.getReturnType());
            }
        };
        return (Connection) Proxy.newProxyInstance(MockJdbc.class.getClassLoader(), new Class<?>[]{Connection.class}, h);
    }

    private static void maybeFail(String sql) throws SQLException {
        if (failOnSqlContaining != null && sql.contains(failOnSqlContaining)) {
            throw new SQLException("simulated failure", "23000", 1062);
        }
    }

    private static Statement statement() {
        InvocationHandler h = (proxy, method, args) -> {
            switch (method.getName()) {
                case "executeUpdate": log.add("STMT-UPDATE " + args[0]); maybeFail((String) args[0]); return 0;
                case "executeQuery": log.add("STMT-QUERY " + args[0]); return resultSet((String) args[0]);
                default: return defaultValue(method.getReturnType());
            }
        };
        return (Statement) Proxy.newProxyInstance(MockJdbc.class.getClassLoader(), new Class<?>[]{Statement.class}, h);
    }

    private static PreparedStatement prepared(String sql) {
        Map<Integer, Object> params = new LinkedHashMap<>();
        InvocationHandler h = (proxy, method, args) -> {
            String name = method.getName();
            if (name.startsWith("set") && args != null && args.length >= 2 && args[0] instanceof Integer) {
                params.put((Integer) args[0], name.equals("setNull") ? null : args[1]);
                return null;
            }
            switch (name) {
                case "executeUpdate":
                    log.add("PREPARED-UPDATE " + sql + " " + params.values());
                    maybeFail(sql);
                    return 1;
                case "executeQuery":
                    log.add("PREPARED-QUERY " + sql + " " + params.values());
                    return resultSet(sql);
                default:
                    return defaultValue(method.getReturnType());
            }
        };
        return (PreparedStatement) Proxy.newProxyInstance(MockJdbc.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class}, h);
    }

    private static ResultSet resultSet(String sql) {
        List<Map<String, Object>> data = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, Object>>> e : rows.entrySet()) {
            if (sql.contains(e.getKey())) {
                data.addAll(e.getValue());
                break;
            }
        }
        int[] cursor = {-1};
        InvocationHandler h = (proxy, method, args) -> {
            switch (method.getName()) {
                case "next": return ++cursor[0] < data.size();
                case "getString": return value(data, cursor[0], args[0]) == null ? null : String.valueOf(value(data, cursor[0], args[0]));
                case "getDouble": return ((Number) value(data, cursor[0], args[0])).doubleValue();
                case "getInt": return ((Number) value(data, cursor[0], args[0])).intValue();
                case "getLong": return ((Number) value(data, cursor[0], args[0])).longValue();
                default: return defaultValue(method.getReturnType());
            }
        };
        return (ResultSet) Proxy.newProxyInstance(MockJdbc.class.getClassLoader(), new Class<?>[]{ResultSet.class}, h);
    }

    private static Object value(List<Map<String, Object>> data, int row, Object column) {
        Map<String, Object> r = data.get(row);
        return column instanceof String ? r.get(column) : new ArrayList<>(r.values()).get((Integer) column - 1);
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0.0;
        return null;
    }
}
