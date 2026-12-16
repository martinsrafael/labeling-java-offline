package com.boarshead.live.server.data;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

final class DataVersion {

    private DataVersion() {
    }

    static long current(Connection c) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("SELECT value FROM meta WHERE key='data_version'");
             ResultSet rs = s.executeQuery()) {
            return rs.next() ? Long.parseLong(rs.getString(1)) : 1;
        }
    }

    static void bump(Connection c) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                "UPDATE meta SET value = CAST(CAST(value AS INTEGER) + 1 AS VARCHAR) WHERE key='data_version'")) {
            s.executeUpdate();
        }
    }
}
