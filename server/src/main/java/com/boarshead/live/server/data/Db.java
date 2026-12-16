package com.boarshead.live.server.data;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.stream.Collectors;

@Component
public class Db {

    @FunctionalInterface
    public interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private final String url;
    private final Object writeLock = new Object();

    @Autowired
    public Db(@Value("${app.db}") String file) {
        this(Path.of(file));
    }

    public Db(Path file) {
        // KEY and VALUE are H2 keywords but are column names here
        this.url = "jdbc:h2:file:" + file.toAbsolutePath() + ";NON_KEYWORDS=KEY,VALUE;DB_CLOSE_DELAY=-1";
        write(c -> {
            try (Statement s = c.createStatement()) {
                for (SyncedTables.Table t : SyncedTables.ALL) {
                    s.execute("CREATE TABLE IF NOT EXISTS " + t.name() + "(" + t.keyColumn()
                            + " VARCHAR PRIMARY KEY, json VARCHAR NOT NULL)");
                }
                // which products each UP packs stays on the server; stations get the result, not this table
                s.execute("CREATE TABLE IF NOT EXISTS product_ups(id VARCHAR PRIMARY KEY, json VARCHAR NOT NULL)");
                s.execute("CREATE TABLE IF NOT EXISTS label_sizes(id VARCHAR PRIMARY KEY, json VARCHAR NOT NULL)");
                s.execute("CREATE TABLE IF NOT EXISTS meta(key VARCHAR PRIMARY KEY, value VARCHAR)");
                s.execute("INSERT INTO meta(key, value) SELECT 'data_version', '1'"
                        + " WHERE NOT EXISTS (SELECT 1 FROM meta WHERE key = 'data_version')");
            }
            String names = SyncedTables.ALL.stream().map(SyncedTables.Table::name).collect(Collectors.joining(","));
            // a table added to or removed from the list changes the snapshot, so stations must download it again
            try (PreparedStatement p = c.prepareStatement(
                    "MERGE INTO meta(key, value) KEY(key) VALUES('synced_tables', ?)")) {
                p.setString(1, names);
                String before = syncedTablesBefore(c);
                if (!names.equals(before)) {
                    p.executeUpdate();
                    if (before != null) {
                        DataVersion.bump(c);
                    }
                }
            }
            return null;
        });
    }

    private static String syncedTablesBefore(Connection c) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT value FROM meta WHERE key = 'synced_tables'");
             ResultSet rs = p.executeQuery()) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    public <T> T read(Work<T> work) {
        try (Connection c = open()) {
            try {
                return work.run(c);
            } finally {
                c.commit();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public <T> T write(Work<T> work) {
        synchronized (writeLock) {
            try (Connection c = open()) {
                try {
                    T result = work.run(c);
                    c.commit();
                    return result;
                } catch (SQLException | RuntimeException e) {
                    c.rollback();
                    throw e;
                }
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private Connection open() throws SQLException {
        Connection c = DriverManager.getConnection(url);
        try (Statement s = c.createStatement()) {
            // H2's REPEATABLE READ snapshots each table separately; SNAPSHOT keeps data version and rows in step
            s.execute("SET SESSION CHARACTERISTICS AS TRANSACTION ISOLATION LEVEL SNAPSHOT");
        } catch (SQLException e) {
            c.close();
            throw e;
        }
        c.setAutoCommit(false);
        return c;
    }
}
