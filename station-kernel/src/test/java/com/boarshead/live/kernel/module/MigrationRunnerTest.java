package com.boarshead.live.kernel.module;

import com.boarshead.live.kernel.db.KernelDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MigrationRunnerTest {

    @TempDir
    Path tmp;

    KernelDb db;

    @BeforeEach
    void setUp() {
        db = KernelDb.open(tmp.resolve("k.db"));
    }

    @Test
    void createTableMPrefix_allowed() throws Exception {
        Path file = write("V1__history.sql", """
                -- history of prints
                CREATE TABLE m_history (id INTEGER PRIMARY KEY, code TEXT);
                CREATE INDEX m_history_code ON m_history(code);
                INSERT INTO m_history(code) VALUES ('a;b');
                """);

        run("v2", List.of(file));

        assertTrue(tableExists("m_history"));
        assertEquals(1, count("SELECT count(*) FROM m_history"));
        assertEquals(1, count("SELECT count(*) FROM module_migrations WHERE version = 'v2' AND file = 'V1__history.sql'"));
    }

    @Test
    void createTableWithoutPrefix_rejected() throws Exception {
        Path file = write("V1__bad.sql", "CREATE TABLE history (id INTEGER)");

        RejectedRelease e = assertThrows(RejectedRelease.class, () -> run("v2", List.of(file)));

        assertTrue(e.getMessage().contains("CREATE TABLE history (id INTEGER)"), e.getMessage());
        assertFalse(tableExists("history"));
    }

    @Test
    void dropKernelTable_rejected() throws Exception {
        Path file = write("V1__drop.sql", "CREATE TABLE m_ok (id INTEGER);\nDROP TABLE kernel_state;");

        RejectedRelease e = assertThrows(RejectedRelease.class, () -> run("v2", List.of(file)));

        assertTrue(e.getMessage().contains("DROP TABLE kernel_state"), e.getMessage());
        assertTrue(tableExists("kernel_state"));
        assertFalse(tableExists("m_ok"));
    }

    @Test
    void foreignKeyToKernelTable_rejected() throws Exception {
        Path file = write("V1__fk.sql", "CREATE TABLE m_h (id INTEGER PRIMARY KEY, key TEXT REFERENCES kernel_state(key))");

        RejectedRelease e = assertThrows(RejectedRelease.class, () -> run("v2", List.of(file)));

        assertTrue(e.getMessage().contains("REFERENCES kernel_state"), e.getMessage());
        assertFalse(tableExists("m_h"));
    }

    @Test
    void copyingKernelTables_rejected() throws Exception {
        for (String sql : List.of("CREATE TABLE m_x AS SELECT * FROM kernel_state",
                "INSERT INTO m_x SELECT key, value FROM kernel_state",
                "CREATE TABLE m_y AS SELECT 1 AS n",
                "CREATE VIEW m_v AS SELECT 1",
                "PRAGMA foreign_keys = OFF")) {
            Path file = write("V1__copy.sql", sql);

            RejectedRelease e = assertThrows(RejectedRelease.class, () -> run("v2", List.of(file)), sql);

            assertTrue(e.getMessage().contains(sql), e.getMessage());
        }
    }

    @Test
    void sameNameSameChecksum_skipped() throws Exception {
        Path file = write("V1__a.sql", "CREATE TABLE m_a (id INTEGER)");
        run("v1", List.of(file));

        run("v2", List.of(file));

        assertEquals(1, count("SELECT count(*) FROM module_migrations WHERE file = 'V1__a.sql'"));
    }

    @Test
    void sameNameDifferentChecksum_rejected() throws Exception {
        Path file = write("V1__a.sql", "CREATE TABLE m_a (id INTEGER)");
        run("v1", List.of(file));
        Files.writeString(file, "CREATE TABLE m_a (id INTEGER, name TEXT)");

        RejectedRelease e = assertThrows(RejectedRelease.class, () -> run("v2", List.of(file)));

        assertTrue(e.getMessage().contains("V1__a.sql"), e.getMessage());
    }

    private void run(String version, List<Path> files) throws Exception {
        try (Connection c = db.connect()) {
            c.setAutoCommit(false);
            try {
                MigrationRunner.run(c, version, files);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    private Path write(String name, String sql) throws Exception {
        return Files.writeString(tmp.resolve(name), sql);
    }

    private boolean tableExists(String name) throws Exception {
        return count("SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = '" + name + "'") == 1;
    }

    private long count(String sql) throws Exception {
        try (Connection c = db.connect(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
