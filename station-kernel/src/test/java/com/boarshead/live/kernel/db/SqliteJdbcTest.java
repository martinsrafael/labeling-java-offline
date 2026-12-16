package com.boarshead.live.kernel.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqliteJdbcTest {

    @TempDir
    Path dir;

    private Connection open() throws SQLException {
        return SqliteJdbc.open(dir.resolve("t.db"), 1000, "PRAGMA journal_mode=WAL");
    }

    @Test
    void valuesRoundTrip() throws Exception {
        try (Connection c = open(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE t (s TEXT, i INTEGER, d REAL, n TEXT)");
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO t VALUES (?, ?, ?, ?)")) {
                ps.setString(1, "Ração 2,5 kg ✓");
                ps.setLong(2, 5_000_000_000L);
                ps.setObject(3, 1.25);
                ps.setString(4, null);
                assertEquals(1, ps.executeUpdate());
            }
            try (ResultSet rs = st.executeQuery("SELECT s, i, d, n FROM t")) {
                assertTrue(rs.next());
                assertEquals("Ração 2,5 kg ✓", rs.getString("s"));
                assertEquals(5_000_000_000L, rs.getLong(2));
                assertEquals(1.25, rs.getDouble(3));
                assertNull(rs.getString(4));
                assertTrue(rs.wasNull());
                assertEquals("s", rs.getMetaData().getColumnLabel(1));
                assertFalse(rs.next());
            }
        }
    }

    @Test
    void smallIntegers_comeBackAsInteger() throws Exception {
        try (Connection c = open(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT 7")) {
            assertTrue(rs.next());
            assertEquals(Integer.valueOf(7), rs.getObject(1));
        }
    }

    @Test
    void rollback_discardsWrites() throws Exception {
        try (Connection c = open(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE t (x INTEGER)");
            c.setAutoCommit(false);
            st.executeUpdate("INSERT INTO t VALUES (1)");
            c.rollback();
            c.setAutoCommit(true);
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM t")) {
                assertEquals(0, rs.getLong(1));
            }
        }
    }

    @Test
    void secondStatement_isRefused() throws Exception {
        try (Connection c = open(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE t (x INTEGER)");
            assertThrows(SQLException.class, () -> st.execute("DELETE FROM t; DROP TABLE t"));
            st.execute("SELECT * FROM t;  ");
        }
    }

    @Test
    void sqlError_carriesSqliteMessage() throws Exception {
        try (Connection c = open(); Statement st = c.createStatement()) {
            SQLException e = assertThrows(SQLException.class, () -> st.executeQuery("SELECT * FROM missing"));
            assertTrue(e.getMessage().contains("no such table"), e.getMessage());
        }
    }

    @Test
    void unusedJdbcCall_failsLoudly() throws Exception {
        try (Connection c = open()) {
            assertThrows(SQLFeatureNotSupportedException.class, c::getMetaData);
        }
    }
}
