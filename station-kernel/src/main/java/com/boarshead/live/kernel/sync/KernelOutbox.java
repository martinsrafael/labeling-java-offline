package com.boarshead.live.kernel.sync;

import com.boarshead.live.api.Outbox;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.db.StationLock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class KernelOutbox implements Outbox {

    public record Item(String kind, String id, String json) {
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern KIND = Pattern.compile("[a-z][a-z0-9_]{0,31}");
    private static final int KEEP_SENT_DAYS = 7;

    private final KernelDb db;
    private final StationLock lock;

    public KernelOutbox(KernelDb db, StationLock lock) {
        this.db = db;
        this.lock = lock;
    }

    @Override
    public void add(String kind, String id, String json) {
        if (kind == null || !KIND.matcher(kind).matches()) {
            throw new IllegalArgumentException("outbox kind must be lower-case letters, digits and underscores");
        }
        if (id == null || id.isBlank() || id.length() > 64) {
            throw new IllegalArgumentException("outbox id must be 1 to 64 characters");
        }
        try {
            if (json == null || !JSON.readTree(json).isObject()) {
                throw new IllegalArgumentException("outbox record must be a JSON object");
            }
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("outbox record is not valid JSON", e);
        }
        lock.run(() -> db.transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT OR IGNORE INTO kernel_outbox(kind, id, json, created_at) VALUES(?, ?, ?, ?)")) {
                ps.setString(1, kind);
                ps.setString(2, id);
                ps.setString(3, json);
                ps.setString(4, Instant.now().toString());
                ps.executeUpdate();
            }
            return null;
        }));
    }

    @Override
    public int waiting() {
        return count("sent_at IS NULL AND error IS NULL");
    }

    List<Item> next(int limit) {
        return db.read(c -> {
            List<Item> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT kind, id, json FROM kernel_outbox"
                    + " WHERE sent_at IS NULL AND error IS NULL ORDER BY created_at LIMIT ?")) {
                ps.setInt(1, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new Item(rs.getString(1), rs.getString(2), rs.getString(3)));
                    }
                }
            }
            return out;
        });
    }

    void sent(Item item) {
        mark(item, "UPDATE kernel_outbox SET sent_at = ? WHERE kind = ? AND id = ?", Instant.now().toString());
    }

    // The server will never take this record, so it stops being retried and shows on the Support page.
    void refused(Item item, String reason) {
        mark(item, "UPDATE kernel_outbox SET error = ? WHERE kind = ? AND id = ?", reason);
    }

    void forgetOldSent() {
        lock.run(() -> db.transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM kernel_outbox WHERE sent_at < ?")) {
                ps.setString(1, Instant.now().minusSeconds(KEEP_SENT_DAYS * 86400L).toString());
                ps.executeUpdate();
            }
            return null;
        }));
    }

    private void mark(Item item, String sql, String value) {
        lock.run(() -> db.transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, value);
                ps.setString(2, item.kind());
                ps.setString(3, item.id());
                ps.executeUpdate();
            }
            return null;
        }));
    }

    private int count(String where) {
        return db.read(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM kernel_outbox WHERE " + where);
                 ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        });
    }
}
