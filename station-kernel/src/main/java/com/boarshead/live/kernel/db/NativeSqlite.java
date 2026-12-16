package com.boarshead.live.kernel.db;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/** SQLite through the operating system's own library: winsqlite3.dll on Windows, so nothing is unpacked or shipped. */
final class NativeSqlite {

    record Result(List<String> columns, List<Object[]> rows, long changes) {
    }

    private static final int OK = 0;
    private static final int ROW = 100;
    private static final int DONE = 101;
    private static final int TYPE_INTEGER = 1;
    private static final int TYPE_FLOAT = 2;
    private static final int TYPE_TEXT = 3;
    private static final int TYPE_BLOB = 4;
    private static final int OPEN_FLAGS = 0x2 | 0x4 | 0x10000; // READWRITE | CREATE | FULLMUTEX
    private static final MemorySegment TRANSIENT = MemorySegment.ofAddress(-1L);

    private static volatile NativeSqlite instance;

    private final String library;
    private final MethodHandle open;
    private final MethodHandle close;
    private final MethodHandle errmsg;
    private final MethodHandle errstr;
    private final MethodHandle extendedErrcode;
    private final MethodHandle busyTimeout;
    private final MethodHandle prepare;
    private final MethodHandle bindText;
    private final MethodHandle bindBlob;
    private final MethodHandle bindInt64;
    private final MethodHandle bindDouble;
    private final MethodHandle bindNull;
    private final MethodHandle step;
    private final MethodHandle finalizeStmt;
    private final MethodHandle columnCount;
    private final MethodHandle columnName;
    private final MethodHandle columnType;
    private final MethodHandle columnInt64;
    private final MethodHandle columnDouble;
    private final MethodHandle columnText;
    private final MethodHandle columnBlob;
    private final MethodHandle columnBytes;
    private final MethodHandle totalChanges;
    private final MethodHandle libversion;

    private NativeSqlite(String library) {
        this.library = library;
        SymbolLookup lib = SymbolLookup.libraryLookup(library, Arena.global());
        open = fn(lib, "sqlite3_open_v2", JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS);
        close = fn(lib, "sqlite3_close_v2", JAVA_INT, ADDRESS);
        errmsg = fn(lib, "sqlite3_errmsg", ADDRESS, ADDRESS);
        errstr = fn(lib, "sqlite3_errstr", ADDRESS, JAVA_INT);
        extendedErrcode = fn(lib, "sqlite3_extended_errcode", JAVA_INT, ADDRESS);
        busyTimeout = fn(lib, "sqlite3_busy_timeout", JAVA_INT, ADDRESS, JAVA_INT);
        prepare = fn(lib, "sqlite3_prepare_v2", JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS);
        bindText = fn(lib, "sqlite3_bind_text", JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS);
        bindBlob = fn(lib, "sqlite3_bind_blob", JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS);
        bindInt64 = fn(lib, "sqlite3_bind_int64", JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG);
        bindDouble = fn(lib, "sqlite3_bind_double", JAVA_INT, ADDRESS, JAVA_INT, JAVA_DOUBLE);
        bindNull = fn(lib, "sqlite3_bind_null", JAVA_INT, ADDRESS, JAVA_INT);
        step = fn(lib, "sqlite3_step", JAVA_INT, ADDRESS);
        finalizeStmt = fn(lib, "sqlite3_finalize", JAVA_INT, ADDRESS);
        columnCount = fn(lib, "sqlite3_column_count", JAVA_INT, ADDRESS);
        columnName = fn(lib, "sqlite3_column_name", ADDRESS, ADDRESS, JAVA_INT);
        columnType = fn(lib, "sqlite3_column_type", JAVA_INT, ADDRESS, JAVA_INT);
        columnInt64 = fn(lib, "sqlite3_column_int64", JAVA_LONG, ADDRESS, JAVA_INT);
        columnDouble = fn(lib, "sqlite3_column_double", JAVA_DOUBLE, ADDRESS, JAVA_INT);
        columnText = fn(lib, "sqlite3_column_text", ADDRESS, ADDRESS, JAVA_INT);
        columnBlob = fn(lib, "sqlite3_column_blob", ADDRESS, ADDRESS, JAVA_INT);
        columnBytes = fn(lib, "sqlite3_column_bytes", JAVA_INT, ADDRESS, JAVA_INT);
        totalChanges = fn(lib, "sqlite3_total_changes", JAVA_INT, ADDRESS);
        libversion = fn(lib, "sqlite3_libversion", ADDRESS);
    }

    static NativeSqlite get() throws SQLException {
        NativeSqlite loaded = instance;
        if (loaded != null) {
            return loaded;
        }
        synchronized (NativeSqlite.class) {
            if (instance == null) {
                String library = libraryPath();
                try {
                    instance = new NativeSqlite(library);
                } catch (IllegalArgumentException e) {
                    throw new SQLException("SQLite library not found: " + library, e);
                }
            }
            return instance;
        }
    }

    static String libraryPath() {
        String override = System.getProperty("station.sqlite.library");
        if (override != null && !override.isBlank()) {
            return override;
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            // full path, so a winsqlite3.dll dropped in the working folder is never picked up
            String root = System.getenv().getOrDefault("SystemRoot", "C:\\Windows");
            return Path.of(root, "System32", "winsqlite3.dll").toString();
        }
        if (os.startsWith("mac")) {
            return "/usr/lib/libsqlite3.dylib";
        }
        return "libsqlite3.so.0";
    }

    String describe() {
        try {
            return "SQLite " + cString((MemorySegment) libversion.invokeExact()) + " from " + library;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    MemorySegment open(Path file, int busyTimeoutMs) throws SQLException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            int rc = (int) open.invokeExact(arena.allocateFrom(file.toString()), out, OPEN_FLAGS, MemorySegment.NULL);
            MemorySegment db = out.get(ADDRESS, 0);
            if (rc != OK) {
                String message = db.equals(MemorySegment.NULL) ? cString((MemorySegment) errstr.invokeExact(rc)) : errorMessage(db);
                if (!db.equals(MemorySegment.NULL)) {
                    int ignored = (int) close.invokeExact(db);
                }
                throw new SQLException("cannot open " + file + ": " + message, null, rc);
            }
            int ignored = (int) busyTimeout.invokeExact(db, busyTimeoutMs);
            return db;
        } catch (SQLException e) {
            throw e;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    void close(MemorySegment db) {
        try {
            int ignored = (int) close.invokeExact(db);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Runs one statement and reads every row it returns. */
    Result run(MemorySegment db, String sql, List<Object> params) throws SQLException {
        try (Arena arena = Arena.ofConfined()) {
            byte[] utf8 = sql.getBytes(StandardCharsets.UTF_8);
            MemorySegment text = arena.allocate(utf8.length + 1L);
            MemorySegment.copy(utf8, 0, text, ValueLayout.JAVA_BYTE, 0, utf8.length);
            MemorySegment stmtOut = arena.allocate(ADDRESS);
            MemorySegment tailOut = arena.allocate(ADDRESS);
            int rc = (int) prepare.invokeExact(db, text, utf8.length, stmtOut, tailOut);
            if (rc != OK) {
                throw error(db, sql);
            }
            MemorySegment stmt = stmtOut.get(ADDRESS, 0);
            long consumed = tailOut.get(ADDRESS, 0).address() - text.address();
            if (!new String(utf8, (int) consumed, utf8.length - (int) consumed, StandardCharsets.UTF_8).isBlank()) {
                if (!stmt.equals(MemorySegment.NULL)) {
                    int ignored = (int) finalizeStmt.invokeExact(stmt);
                }
                throw new SQLException("only one statement at a time: " + sql);
            }
            if (stmt.equals(MemorySegment.NULL)) {
                return new Result(List.of(), List.of(), 0);
            }
            try {
                bind(arena, db, stmt, params, sql);
                int before = (int) totalChanges.invokeExact(db);
                int count = (int) columnCount.invokeExact(stmt);
                List<String> columns = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    columns.add(cString((MemorySegment) columnName.invokeExact(stmt, i)));
                }
                List<Object[]> rows = new ArrayList<>();
                while (true) {
                    int stepped = (int) step.invokeExact(stmt);
                    if (stepped == DONE) {
                        break;
                    }
                    if (stepped != ROW) {
                        throw error(db, sql);
                    }
                    Object[] row = new Object[count];
                    for (int i = 0; i < count; i++) {
                        row[i] = column(stmt, i);
                    }
                    rows.add(row);
                }
                int after = (int) totalChanges.invokeExact(db);
                return new Result(columns, rows, after - before);
            } finally {
                int ignored = (int) finalizeStmt.invokeExact(stmt);
            }
        } catch (SQLException e) {
            throw e;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    private void bind(Arena arena, MemorySegment db, MemorySegment stmt, List<Object> params, String sql) throws Throwable {
        for (int i = 0; i < params.size(); i++) {
            int index = i + 1;
            Object value = params.get(i);
            int rc;
            switch (value) {
                case null -> rc = (int) bindNull.invokeExact(stmt, index);
                case Integer v -> rc = (int) bindInt64.invokeExact(stmt, index, (long) v);
                case Long v -> rc = (int) bindInt64.invokeExact(stmt, index, (long) v);
                case Short v -> rc = (int) bindInt64.invokeExact(stmt, index, (long) v);
                case Byte v -> rc = (int) bindInt64.invokeExact(stmt, index, (long) v);
                case Boolean v -> rc = (int) bindInt64.invokeExact(stmt, index, v ? 1L : 0L);
                case Double v -> rc = (int) bindDouble.invokeExact(stmt, index, (double) v);
                case Float v -> rc = (int) bindDouble.invokeExact(stmt, index, (double) v);
                case byte[] v -> {
                    MemorySegment blob = arena.allocate(Math.max(1, v.length));
                    MemorySegment.copy(v, 0, blob, ValueLayout.JAVA_BYTE, 0, v.length);
                    rc = (int) bindBlob.invokeExact(stmt, index, blob, v.length, TRANSIENT);
                }
                default -> {
                    byte[] utf8 = value.toString().getBytes(StandardCharsets.UTF_8);
                    MemorySegment str = arena.allocate(Math.max(1, utf8.length));
                    MemorySegment.copy(utf8, 0, str, ValueLayout.JAVA_BYTE, 0, utf8.length);
                    rc = (int) bindText.invokeExact(stmt, index, str, utf8.length, TRANSIENT);
                }
            }
            if (rc != OK) {
                throw error(db, sql);
            }
        }
    }

    private Object column(MemorySegment stmt, int i) throws Throwable {
        int type = (int) columnType.invokeExact(stmt, i);
        return switch (type) {
            case TYPE_INTEGER -> (long) columnInt64.invokeExact(stmt, i);
            case TYPE_FLOAT -> (double) columnDouble.invokeExact(stmt, i);
            case TYPE_TEXT -> {
                MemorySegment p = (MemorySegment) columnText.invokeExact(stmt, i);
                int n = (int) columnBytes.invokeExact(stmt, i);
                yield new String(p.reinterpret(n).toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8);
            }
            case TYPE_BLOB -> {
                MemorySegment p = (MemorySegment) columnBlob.invokeExact(stmt, i);
                int n = (int) columnBytes.invokeExact(stmt, i);
                yield n == 0 ? new byte[0] : p.reinterpret(n).toArray(ValueLayout.JAVA_BYTE);
            }
            default -> null;
        };
    }

    private SQLException error(MemorySegment db, String sql) throws Throwable {
        int code = (int) extendedErrcode.invokeExact(db);
        return new SQLException(errorMessage(db) + " (SQLite code " + code + ") in: " + sql, null, code);
    }

    private String errorMessage(MemorySegment db) throws Throwable {
        return cString((MemorySegment) errmsg.invokeExact(db));
    }

    private static String cString(MemorySegment p) {
        return p.equals(MemorySegment.NULL) ? "" : p.reinterpret(Long.MAX_VALUE).getString(0, StandardCharsets.UTF_8);
    }

    private static MethodHandle fn(SymbolLookup lib, String name, ValueLayout result, ValueLayout... args) {
        MemorySegment symbol = lib.find(name).orElseThrow(() -> new IllegalArgumentException("missing " + name));
        return Linker.nativeLinker().downcallHandle(symbol, FunctionDescriptor.of(result, args));
    }

    private static RuntimeException rethrow(Throwable t) {
        if (t instanceof RuntimeException r) {
            return r;
        }
        if (t instanceof Error e) {
            throw e;
        }
        return new IllegalStateException(t);
    }
}
