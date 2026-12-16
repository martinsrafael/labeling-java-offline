package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.kernel.db.KernelDb;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class DatabasePage {

    private static final int ROW_LIMIT = 200;
    private static final int CELL_LIMIT = 300;

    private final Views views;
    private final KernelDb db;

    DatabasePage(Views views, KernelDb db) {
        this.views = views;
        this.db = db;
    }

    Response show(Request req) {
        List<Map<String, Object>> tables = tables();
        Map<String, Object> model = new HashMap<>();
        model.put("tables", tables);
        String chosen = req.query().get("table");
        if (chosen != null) {
            if (tables.stream().anyMatch(t -> t.get("name").equals(chosen))) {
                model.put("table", chosen);
                model.put("data", rows(chosen));
            } else {
                model.put("unknown", chosen);
            }
        }
        return Response.html(views.render("database", model));
    }

    private List<Map<String, Object>> tables() {
        return db.read(c -> {
            List<Map<String, Object>> tables = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")) {
                while (rs.next()) {
                    Map<String, Object> table = new LinkedHashMap<>();
                    table.put("name", rs.getString(1));
                    tables.add(table);
                }
            }
            for (Map<String, Object> table : tables) {
                try (Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + quote((String) table.get("name")))) {
                    table.put("rows", rs.getLong(1));
                }
            }
            return tables;
        });
    }

    private Map<String, Object> rows(String table) {
        return db.read(c -> {
            List<String> columns = new ArrayList<>();
            List<List<String>> rows = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT * FROM " + quote(table) + " LIMIT " + ROW_LIMIT)) {
                ResultSetMetaData md = rs.getMetaData();
                int n = md.getColumnCount();
                for (int i = 1; i <= n; i++) {
                    columns.add(md.getColumnLabel(i));
                }
                while (rs.next()) {
                    List<String> row = new ArrayList<>();
                    for (int i = 1; i <= n; i++) {
                        String v = rs.getString(i);
                        row.add(v == null ? "NULL" : v.length() > CELL_LIMIT ? v.substring(0, CELL_LIMIT) + "..." : v);
                    }
                    rows.add(row);
                }
            }
            return Map.of("columns", columns, "rows", rows);
        });
    }

    private static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
