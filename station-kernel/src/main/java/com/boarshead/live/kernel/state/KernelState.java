package com.boarshead.live.kernel.state;

import com.boarshead.live.kernel.sync.SyncInterval;
import com.boarshead.live.kernel.db.KernelDb;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

public final class KernelState {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final KernelDb db;

    public KernelState(KernelDb db) {
        this.db = db;
    }

    public String get(String key) {
        return db.read(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT value FROM kernel_state WHERE key = ?")) {
                ps.setString(1, key);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getString(1) : null;
                }
            }
        });
    }

    public void put(String key, String value) {
        db.transaction(c -> {
            upsert(c, key, value);
            return null;
        });
    }

    public String serverUrl() {
        String url = get("serverUrl");
        return url == null || url.isBlank() ? null : url;
    }

    public void setServerUrl(String url) {
        if (url == null || url.isBlank()) {
            remove("serverUrl");
        } else {
            put("serverUrl", url);
        }
    }

    public void remove(String key) {
        db.transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM kernel_state WHERE key = ?")) {
                ps.setString(1, key);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void recordHistory(String version, String event, String detail) {
        db.transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO module_history(at, version, event, detail) VALUES(?, ?, ?, ?)")) {
                ps.setString(1, java.time.Instant.now().toString());
                ps.setString(2, version);
                ps.setString(3, event);
                ps.setString(4, detail);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public String stationId() {
        return get("stationId");
    }

    public void setStationId(String id) {
        put("stationId", id);
    }

    public String up() {
        String up = get("up");
        return up == null || up.isBlank() ? null : up;
    }

    public void setUp(String up) {
        if (up == null || up.isBlank()) {
            remove("up");
        } else {
            put("up", up);
        }
    }

    public boolean autoSync() {
        return !"off".equals(get("autoSync"));
    }

    public void setAutoSync(boolean on) {
        put("autoSync", on ? "on" : "off");
    }

    public long syncEverySeconds() {
        String raw = get("syncEverySeconds");
        try {
            return raw == null ? SyncInterval.DEFAULT_SECONDS : Math.max(SyncInterval.MIN_SECONDS, Long.parseLong(raw));
        } catch (NumberFormatException e) {
            return SyncInterval.DEFAULT_SECONDS;
        }
    }

    public void setSyncEverySeconds(long seconds) {
        put("syncEverySeconds", Long.toString(seconds));
    }

    public SerialSettings scaleSettings() {
        return settings("scale");
    }

    public SerialSettings printerSettings() {
        return settings("printer");
    }

    public void saveScaleSettings(SerialSettings s) {
        put("scale", write(s));
    }

    public void savePrinterSettings(SerialSettings s) {
        put("printer", write(s));
    }

    public String current() {
        return get("current");
    }

    public String previous() {
        return get("previous");
    }

    public List<String> badVersions() {
        String raw = get("badVersions");
        if (raw == null) {
            return List.of();
        }
        try {
            return JSON.readValue(raw, new TypeReference<List<String>>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public void addBadVersion(String version) {
        db.transaction(c -> {
            List<String> bad = new ArrayList<>(badVersions());
            if (!bad.contains(version)) {
                bad.add(version);
                upsert(c, "badVersions", write(bad));
            }
            return null;
        });
    }

    public long nextSerial() {
        return db.transaction(c -> {
            String raw = get("serial");
            long next = (raw == null ? 0 : Long.parseLong(raw)) + 1;
            upsert(c, "serial", Long.toString(next));
            return next;
        });
    }

    private SerialSettings settings(String key) {
        String raw = get(key);
        if (raw == null) {
            return SerialSettings.DEFAULT;
        }
        try {
            return JSON.readValue(raw, SerialSettings.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String write(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void upsert(java.sql.Connection c, String key, String value) throws java.sql.SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT OR REPLACE INTO kernel_state(key, value) VALUES(?, ?)")) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.executeUpdate();
        }
    }
}
