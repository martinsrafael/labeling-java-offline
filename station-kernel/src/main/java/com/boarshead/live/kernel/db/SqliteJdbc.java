package com.boarshead.live.kernel.db;

import java.lang.foreign.MemorySegment;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * The few JDBC calls the kernel uses, on top of {@link NativeSqlite}. Anything else throws
 * SQLFeatureNotSupportedException, so a new call shows up in the tests rather than misbehaving.
 */
final class SqliteJdbc {

    private SqliteJdbc() {
    }

    static Connection open(Path file, int busyTimeoutMs, String... pragmas) throws SQLException {
        NativeSqlite sqlite = NativeSqlite.get();
        MemorySegment db = sqlite.open(file, busyTimeoutMs);
        ConnectionHandler handler = new ConnectionHandler(sqlite, db);
        try {
            for (String pragma : pragmas) {
                handler.run(pragma, List.of());
            }
        } catch (SQLException e) {
            handler.close();
            throw e;
        }
        return proxy(Connection.class, handler);
    }

    static String describe() throws SQLException {
        return NativeSqlite.get().describe();
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(SqliteJdbc.class.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private abstract static class Handler implements InvocationHandler {
        @Override
        public final Object invoke(Object self, Method method, Object[] args) throws Throwable {
            Object[] a = args == null ? new Object[0] : args;
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> self == a[0];
                    case "hashCode" -> System.identityHashCode(self);
                    default -> getClass().getSimpleName();
                };
            }
            try {
                return call(method.getName(), a);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        abstract Object call(String name, Object[] args) throws Exception;

        static SQLException unsupported(String type, String name) {
            return new SQLFeatureNotSupportedException(type + "." + name + " is not supported by the kernel's SQLite binding");
        }
    }

    private static final class ConnectionHandler extends Handler {
        private final NativeSqlite sqlite;
        private final MemorySegment db;
        private boolean autoCommit = true;
        private boolean inTransaction;
        private boolean closed;

        ConnectionHandler(NativeSqlite sqlite, MemorySegment db) {
            this.sqlite = sqlite;
            this.db = db;
        }

        @Override
        Object call(String name, Object[] args) throws SQLException {
            switch (name) {
                case "createStatement" -> {
                    checkOpen();
                    return proxy(Statement.class, new StatementHandler(this, null));
                }
                case "prepareStatement" -> {
                    checkOpen();
                    return proxy(PreparedStatement.class, new StatementHandler(this, (String) args[0]));
                }
                case "setAutoCommit" -> {
                    boolean on = (Boolean) args[0];
                    if (on && inTransaction) {
                        end("COMMIT");
                    }
                    autoCommit = on;
                    return null;
                }
                case "getAutoCommit" -> {
                    return autoCommit;
                }
                case "commit" -> {
                    if (inTransaction) {
                        end("COMMIT");
                    }
                    return null;
                }
                case "rollback" -> {
                    if (inTransaction) {
                        end("ROLLBACK");
                    }
                    return null;
                }
                case "close" -> {
                    close();
                    return null;
                }
                case "isClosed" -> {
                    return closed;
                }
                default -> throw unsupported("Connection", name);
            }
        }

        NativeSqlite.Result run(String sql, List<Object> params) throws SQLException {
            checkOpen();
            if (!autoCommit && !inTransaction) {
                // IMMEDIATE takes the write lock up front, so a read-then-write never fails with SQLITE_BUSY_SNAPSHOT
                sqlite.run(db, "BEGIN IMMEDIATE", List.of());
                inTransaction = true;
            }
            return sqlite.run(db, sql, params);
        }

        private void end(String sql) throws SQLException {
            if (sql.equals("ROLLBACK")) {
                inTransaction = false;
            }
            sqlite.run(db, sql, List.of());
            inTransaction = false;
        }

        void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                if (inTransaction) {
                    end("ROLLBACK");
                }
            } catch (SQLException ignored) {
                // closing below discards the transaction anyway
            } finally {
                sqlite.close(db);
            }
        }

        private void checkOpen() throws SQLException {
            if (closed) {
                throw new SQLException("connection is closed");
            }
        }
    }

    private static final class StatementHandler extends Handler {
        private final ConnectionHandler connection;
        private final String sql;
        private final List<Object> params = new ArrayList<>();
        private final List<Object[]> batch = new ArrayList<>();
        private boolean closed;

        StatementHandler(ConnectionHandler connection, String sql) {
            this.connection = connection;
            this.sql = sql;
        }

        @Override
        Object call(String name, Object[] args) throws SQLException {
            switch (name) {
                case "setString", "setObject", "setLong", "setInt", "setDouble", "setBoolean", "setBytes" -> {
                    set((Integer) args[0], args[1]);
                    return null;
                }
                case "setNull" -> {
                    set((Integer) args[0], null);
                    return null;
                }
                case "clearParameters" -> {
                    params.clear();
                    return null;
                }
                case "executeQuery" -> {
                    return proxy(ResultSet.class, new ResultSetHandler(run(args)));
                }
                case "executeUpdate", "executeLargeUpdate" -> {
                    long changes = run(args).changes();
                    return name.equals("executeUpdate") ? (Object) (int) changes : (Object) changes;
                }
                case "execute" -> {
                    return !run(args).columns().isEmpty();
                }
                case "addBatch" -> {
                    batch.add(args.length > 0 ? new Object[]{args[0]} : new Object[]{null, List.copyOf(params)});
                    return null;
                }
                case "clearBatch" -> {
                    batch.clear();
                    return null;
                }
                case "executeBatch" -> {
                    int[] counts = new int[batch.size()];
                    for (int i = 0; i < counts.length; i++) {
                        Object[] entry = batch.get(i);
                        @SuppressWarnings("unchecked")
                        List<Object> values = entry.length > 1 ? (List<Object>) entry[1] : List.of();
                        counts[i] = (int) connection.run(entry[0] != null ? (String) entry[0] : sql, values).changes();
                    }
                    batch.clear();
                    return counts;
                }
                case "close" -> {
                    closed = true;
                    return null;
                }
                case "isClosed" -> {
                    return closed;
                }
                default -> throw unsupported(sql == null ? "Statement" : "PreparedStatement", name);
            }
        }

        private void set(int index, Object value) {
            while (params.size() < index) {
                params.add(null);
            }
            params.set(index - 1, value);
        }

        private NativeSqlite.Result run(Object[] args) throws SQLException {
            if (closed) {
                throw new SQLException("statement is closed");
            }
            if (args.length > 0) {
                return connection.run((String) args[0], List.of());
            }
            if (sql == null) {
                throw new SQLException("no SQL given");
            }
            return connection.run(sql, params);
        }
    }

    private static final class ResultSetHandler extends Handler {
        private final NativeSqlite.Result result;
        private int cursor = -1;
        private boolean wasNull;
        private boolean closed;

        ResultSetHandler(NativeSqlite.Result result) {
            this.result = result;
        }

        @Override
        Object call(String name, Object[] args) throws SQLException {
            switch (name) {
                case "next" -> {
                    if (closed || cursor >= result.rows().size()) {
                        return false;
                    }
                    cursor++;
                    return cursor < result.rows().size();
                }
                case "getString" -> {
                    Object v = value(args[0]);
                    return v == null ? null : v instanceof byte[] b ? new String(b) : v.toString();
                }
                case "getLong" -> {
                    return number(args[0]);
                }
                case "getInt" -> {
                    return (int) number(args[0]);
                }
                case "getDouble" -> {
                    Object v = value(args[0]);
                    return v == null ? 0d : v instanceof Number n ? n.doubleValue() : Double.parseDouble(v.toString());
                }
                case "getBoolean" -> {
                    return number(args[0]) != 0;
                }
                case "getBytes" -> {
                    Object v = value(args[0]);
                    return v == null ? null : v instanceof byte[] b ? b : v.toString().getBytes();
                }
                case "getObject" -> {
                    Object v = value(args[0]);
                    // same as sqlite-jdbc: INTEGER values that fit come back as Integer
                    if (v instanceof Long l && l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) {
                        return l.intValue();
                    }
                    return v;
                }
                case "wasNull" -> {
                    return wasNull;
                }
                case "getMetaData" -> {
                    return proxy(ResultSetMetaData.class, new MetaDataHandler(result.columns()));
                }
                case "findColumn" -> {
                    return index(args[0]) + 1;
                }
                case "close" -> {
                    closed = true;
                    return null;
                }
                case "isClosed" -> {
                    return closed;
                }
                default -> throw unsupported("ResultSet", name);
            }
        }

        private long number(Object column) throws SQLException {
            Object v = value(column);
            if (v == null) {
                return 0;
            }
            return v instanceof Number n ? n.longValue() : Long.parseLong(v.toString().trim());
        }

        private Object value(Object column) throws SQLException {
            // sqlite-jdbc lets a caller read the first row without next(), and existing code relies on it
            int row = cursor < 0 ? 0 : cursor;
            if (row >= result.rows().size()) {
                throw new SQLException("no current row");
            }
            Object v = result.rows().get(row)[index(column)];
            wasNull = v == null;
            return v;
        }

        private int index(Object column) throws SQLException {
            if (column instanceof Integer i) {
                if (i < 1 || i > result.columns().size()) {
                    throw new SQLException("column index out of range: " + i);
                }
                return i - 1;
            }
            String label = (String) column;
            for (int i = 0; i < result.columns().size(); i++) {
                if (result.columns().get(i).equalsIgnoreCase(label)) {
                    return i;
                }
            }
            throw new SQLException("no such column: " + label);
        }
    }

    private static final class MetaDataHandler extends Handler {
        private final List<String> columns;

        MetaDataHandler(List<String> columns) {
            this.columns = columns;
        }

        @Override
        Object call(String name, Object[] args) throws SQLException {
            return switch (name) {
                case "getColumnCount" -> columns.size();
                case "getColumnLabel", "getColumnName" -> columns.get((Integer) args[0] - 1);
                default -> throw unsupported("ResultSetMetaData", name);
            };
        }
    }
}
