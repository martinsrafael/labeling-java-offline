package com.boarshead.live.kernel.sync;

import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.db.StationLock;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

final class DataApplier {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern TABLE_NAME = Pattern.compile("[a-z][a-z0-9_]{0,47}");

    private final KernelDb db;
    private final StationLock lock;

    DataApplier(KernelDb db, StationLock lock) {
        this.db = db;
        this.lock = lock;
    }

    static String versionOf(byte[] body) throws IOException {
        JsonNode v = JSON.readTree(body).get("version");
        if (v == null || v.isNull()) {
            throw new IOException("snapshot has no version");
        }
        return v.asText();
    }

    void clear() {
        lock.run(() -> db.transaction(c -> {
            try (Statement st = c.createStatement()) {
                for (String table : KernelDb.syncedTables(c)) {
                    st.execute("DELETE FROM " + KernelDb.syncedTable(table));
                }
                st.execute("DELETE FROM kernel_state WHERE key = 'data_version'");
            }
            return null;
        }));
    }

    void apply(byte[] body) throws IOException {
        JsonNode root = JSON.readTree(body);
        String version = versionOf(body);
        Map<String, JsonNode> tables = tables(root);
        lock.run(() -> db.transaction(c -> {
            for (String existing : KernelDb.syncedTables(c)) {
                if (!tables.containsKey(existing)) {
                    try (Statement st = c.createStatement()) {
                        st.execute("DROP TABLE " + KernelDb.syncedTable(existing));
                    }
                }
            }
            for (Map.Entry<String, JsonNode> t : tables.entrySet()) {
                replace(c, t.getKey(), t.getValue());
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT OR REPLACE INTO kernel_state(key, value) VALUES('data_version', ?)")) {
                ps.setString(1, version);
                ps.executeUpdate();
            }
            return null;
        }));
    }

    private static Map<String, JsonNode> tables(JsonNode root) throws IOException {
        JsonNode list = root.get("tables");
        if (list == null || !list.isArray()) {
            throw new IOException("snapshot lacks tables");
        }
        Map<String, JsonNode> out = new LinkedHashMap<>();
        for (JsonNode t : list) {
            String name = t.path("name").asText("");
            if (!TABLE_NAME.matcher(name).matches()) {
                throw new IOException("invalid synced table name: " + (name.length() > 64 ? name.substring(0, 64) : name));
            }
            JsonNode rows = t.get("rows");
            if (rows == null || !rows.isArray()) {
                throw new IOException("synced table " + name + " has no rows array");
            }
            for (JsonNode row : rows) {
                if (!row.path("key").isTextual() || !row.has("json")) {
                    throw new IOException("synced table " + name + " has a row without key or json");
                }
            }
            if (out.put(name, rows) != null) {
                throw new IOException("synced table " + name + " is listed twice");
            }
        }
        return out;
    }

    private static void replace(Connection c, String name, JsonNode rows) throws SQLException {
        String table = KernelDb.syncedTable(name);
        KernelDb.createSynced(c, name);
        try (PreparedStatement del = c.prepareStatement("DELETE FROM " + table)) {
            del.executeUpdate();
        }
        try (PreparedStatement ins = c.prepareStatement("INSERT INTO " + table + " (key, json) VALUES(?, ?)")) {
            for (JsonNode row : rows) {
                ins.setString(1, row.get("key").asText());
                ins.setString(2, row.get("json").toString());
                ins.addBatch();
            }
            ins.executeBatch();
        }
    }
}
