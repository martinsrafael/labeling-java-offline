package com.boarshead.live.module.pages;

import com.boarshead.live.api.Db;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class PalletStore {

    public record Box(String serial, String labelId, String netLb, String printedAt) {
    }

    public record Pallet(long id, String sscc, String epn, String description, String lot, String openedAt, String closedAt,
                  List<Box> boxes) {

        public BigDecimal net() {
            return boxes.stream().map(b -> new BigDecimal(b.netLb())).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        public int boxCount() {
            return boxes.size();
        }
    }

    private final Db db;

    PalletStore(Db db) {
        this.db = db;
    }

    // A pallet with no boxes is skipped: older releases opened the pallet before the first box printed.
    Optional<Pallet> open() {
        return db.query("SELECT * FROM m_pallet p WHERE closed_at IS NULL"
                        + " AND EXISTS (SELECT 1 FROM m_box b WHERE b.pallet_id = p.id) ORDER BY id LIMIT 1").stream()
                .findFirst().map(this::pallet);
    }

    void startWithBox(String sscc, String epn, String description, String lot, String serial, String labelId,
                      String netLb, String now) {
        db.update("INSERT INTO m_pallet(sscc, epn, description, lot, opened_at) VALUES (?, ?, ?, ?, ?)",
                sscc, epn, description, lot, now);
        db.update("INSERT INTO m_box(pallet_id, serial, label_id, net_lb, printed_at)"
                + " SELECT id, ?, ?, ?, ? FROM m_pallet WHERE sscc = ?", serial, labelId, netLb, now, sscc);
    }

    void addBox(long palletId, String serial, String labelId, String netLb, String now) {
        db.update("INSERT INTO m_box(pallet_id, serial, label_id, net_lb, printed_at) VALUES (?, ?, ?, ?, ?)",
                palletId, serial, labelId, netLb, now);
    }

    void close(long palletId, String now) {
        db.update("UPDATE m_pallet SET closed_at = ? WHERE id = ?", now, palletId);
    }

    List<Pallet> lastClosed(int limit) {
        return db.query("SELECT * FROM m_pallet WHERE closed_at IS NOT NULL ORDER BY id DESC LIMIT ?", limit)
                .stream().map(this::pallet).toList();
    }

    private Pallet pallet(Map<String, Object> row) {
        long id = ((Number) row.get("id")).longValue();
        List<Box> boxes = db.query("SELECT serial, label_id, net_lb, printed_at FROM m_box WHERE pallet_id = ? ORDER BY id", id)
                .stream().map(b -> new Box(text(b, "serial"), text(b, "label_id"), text(b, "net_lb"),
                        text(b, "printed_at"))).toList();
        return new Pallet(id, text(row, "sscc"), text(row, "epn"), text(row, "description"), text(row, "lot"),
                text(row, "opened_at"), text(row, "closed_at"), boxes);
    }

    private static String text(Map<String, Object> row, String column) {
        Object value = row.get(column);
        return value == null ? null : value.toString();
    }
}
