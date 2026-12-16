package com.boarshead.live.kernel.db;

import com.boarshead.live.api.SyncedData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public final class KernelDb {

    public static final int BUSY_TIMEOUT_MS = 5000;

    private static final String[] SCHEMA = {
            "CREATE TABLE IF NOT EXISTS kernel_state (key TEXT PRIMARY KEY, value TEXT)",
            "CREATE TABLE IF NOT EXISTS module_migrations (version TEXT NOT NULL, file TEXT NOT NULL, checksum TEXT NOT NULL, applied_at TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS module_history (at TEXT NOT NULL, version TEXT NOT NULL, "
                    + "event TEXT NOT NULL CHECK (event IN ('installed','rejected','switched','rolled_back','retired','superseded')), detail TEXT)",
            "CREATE TABLE IF NOT EXISTS kernel_outbox (kind TEXT NOT NULL, id TEXT NOT NULL, json TEXT NOT NULL, "
                    + "created_at TEXT NOT NULL, sent_at TEXT, error TEXT, PRIMARY KEY (kind, id))"
    };

    public static final String SYNCED_PREFIX = SyncedData.TABLE_PREFIX;

    private final Path file;
    private final ThreadLocal<Connection> current = new ThreadLocal<>();

    private KernelDb(Path file) throws SQLException {
        this.file = file;
        try (Connection connection = connect(); Statement st = connection.createStatement()) {
            for (String ddl : SCHEMA) {
                st.execute(ddl);
            }
        }
        transaction(c -> {
            forgetVersionWithoutData(c);
            return null;
        });
    }

    public static String syncedTable(String name) {
        return SYNCED_PREFIX + name;
    }

    public static List<String> syncedTables(Connection c) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'synced\\_%' ESCAPE '\\' ORDER BY name");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(rs.getString(1).substring(SYNCED_PREFIX.length()));
            }
        }
        return out;
    }

    public static void createSynced(Connection c, String name) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS " + syncedTable(name) + " (key TEXT PRIMARY KEY, json TEXT NOT NULL)");
        }
    }

    // A database from an older kernel keeps its version but has no synced_ tables; the next sync must download again.
    private static void forgetVersionWithoutData(Connection c) throws SQLException {
        if (syncedTables(c).isEmpty()) {
            try (Statement st = c.createStatement()) {
                st.execute("DELETE FROM kernel_state WHERE key = 'data_version'");
            }
        }
    }

    public static KernelDb open(Path file) {
        try {
            Path abs = file.toAbsolutePath();
            Files.createDirectories(abs.getParent());
            return new KernelDb(abs);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (SQLException e) {
            throw new DbException(e);
        }
    }

    public Connection connect() throws SQLException {
        return SqliteJdbc.open(file, BUSY_TIMEOUT_MS,
                "PRAGMA journal_mode=WAL", "PRAGMA synchronous=FULL", "PRAGMA foreign_keys=ON");
    }

    public static String sqliteVersion() {
        try {
            return SqliteJdbc.describe();
        } catch (SQLException e) {
            throw new DbException(e);
        }
    }

    public <T> T read(SqlWork<T> work) {
        Connection outer = current.get();
        if (outer != null) {
            return runWrapped(work, outer);
        }
        try (Connection connection = connect()) {
            current.set(connection);
            return work.run(connection);
        } catch (SQLException e) {
            throw new DbException(e);
        } finally {
            current.remove();
        }
    }

    public <T> T transaction(SqlWork<T> work) {
        Connection outer = current.get();
        if (outer != null) {
            return runWrapped(work, outer);
        }
        try (Connection connection = connect()) {
            current.set(connection);
            connection.setAutoCommit(false);
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new DbException(e);
        } finally {
            current.remove();
        }
    }

    private static <T> T runWrapped(SqlWork<T> work, Connection connection) {
        try {
            return work.run(connection);
        } catch (SQLException e) {
            throw new DbException(e);
        }
    }
}
