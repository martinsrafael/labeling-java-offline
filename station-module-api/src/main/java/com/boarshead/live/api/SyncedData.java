package com.boarshead.live.api;

import java.util.List;

public interface SyncedData {

    // Module SQL reads synced table "allergens" as synced_allergens, with columns key and json.
    String TABLE_PREFIX = "synced_";

    static String sqlName(String table) {
        return TABLE_PREFIX + table;
    }

    List<String> tables();

    // JSON array of the table's rows, or "[]" when the server does not sync that table.
    String rowsJson(String table);

    String dataVersion();
}
