package com.boarshead.live.server.data;

import java.util.List;

public final class SyncedTables {

    public record Table(String name, String keyColumn) {
    }

    // Every table listed here is in the signed snapshot; a station drops its copy of a table removed from this list.
    // A station gets the rows for its own UP only: its products, its labels and its one plants row.
    public static final List<Table> ALL = List.of(
            new Table("products", "epn"),
            new Table("labels", "id"),
            new Table("plants", "code"),
            new Table("allergens", "code"),
            new Table("product_allergens", "id"));

    private SyncedTables() {
    }
}
