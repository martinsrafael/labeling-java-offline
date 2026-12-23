package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.kernel.hardware.PrintOffset;
import com.boarshead.live.kernel.KernelApp;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.host.Autostart;
import com.boarshead.live.kernel.host.KernelLog;
import com.boarshead.live.kernel.host.StationHome;
import com.boarshead.live.kernel.module.RetiredLoaders;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.sync.SyncInfo;
import com.boarshead.live.kernel.sync.SyncInterval;
import com.boarshead.live.kernel.sync.SyncStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.Supplier;

public final class SupportPage {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Views views;
    private final DatabasePage database;
    private final KernelState state;
    private final KernelDb db;
    private final SyncStatus sync;
    private final Supplier<ModuleGeneration> generation;
    private volatile RetiredLoaders retired = new RetiredLoaders();
    private volatile Hardware printer;
    private volatile CsrfToken csrf;

    public SupportPage(Views views, KernelState state, KernelDb db, SyncStatus sync, Supplier<ModuleGeneration> generation) {
        this.views = views;
        this.database = new DatabasePage(views, db);
        this.state = state;
        this.db = db;
        this.sync = sync;
        this.generation = generation;
    }

    public Response page() {
        return page(Map.of());
    }

    private Response page(Map<String, Object> extra) {
        Map<String, Object> model = snapshot();
        model.put("logTail", KernelLog.tail(200));
        Hardware p = printer;
        if (p != null) {
            PrinterState s = p.printer();
            model.put("csrf", csrf.value());
            model.put("printerStatus", s == null ? "unknown" : (s.status() + " " + s.detail()).strip());
            model.put("printerDpi", p.printerDpi());
            model.put("fourInchDots", 4 * p.printerDpi());
            model.put("dotsPerMm", Math.round(p.printerDpi() / 25.4));
        }
        model.putAll(extra);
        return Response.html(views.render("support", model));
    }

    void printer(Hardware hardware, CsrfToken token) {
        printer = hardware;
        csrf = token;
    }

    public Response testPrint(Request req) {
        Hardware p = printer;
        if (p == null) {
            return Response.status(404, "Not found");
        }
        String typed = req.form().getOrDefault("zpl", "");
        String zpl = req.form().containsKey("ruler") ? PrintOffset.ruler(p.printerDpi()) : typed;
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("zpl", typed);
        if (zpl.isBlank()) {
            extra.put("printResult", "Paste some ZPL first");
            extra.put("printOk", false);
            return page(extra);
        }
        try {
            p.print(zpl);
            extra.put("printResult", "Sent " + zpl.length() + " characters to the printer");
            extra.put("printOk", true);
        } catch (IOException | RuntimeException e) {
            extra.put("printResult", "Not sent: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
            extra.put("printOk", false);
        }
        return page(extra);
    }

    public Response database(Request req) {
        return database.show(req);
    }

    void retiredLoaders(RetiredLoaders loaders) {
        retired = loaders;
    }

    public Response json(boolean gc) {
        if (gc) {
            RetiredLoaders.collectGarbage();
        }
        try {
            return Response.json(JSON.writeValueAsString(snapshot()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Object> snapshot() {
        ModuleGeneration module = generation.get();
        SyncInfo info = sync.info();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kernelVersion", KernelApp.VERSION);
        m.put("moduleVersion", module == null ? null : module.version());
        m.put("uiHash", module == null ? null : module.uiHash());
        m.put("schemaVersion", schemaVersion());
        m.put("dataVersion", info.dataVersion());
        m.put("syncedAt", info.syncedAt() == null ? null : info.syncedAt().toString());
        m.put("online", info.online());
        m.put("offlineSince", info.offlineSince() == null ? null : info.offlineSince().toString());
        m.put("serverUrl", state.serverUrl());
        m.put("stationId", state.stationId());
        m.put("up", state.up());
        m.put("syncProblem", info.lastError());
        m.put("autoSync", state.autoSync() ? "every " + SyncInterval.text(state.syncEverySeconds()) : "off");
        m.put("waitingToUpload", outboxCount("sent_at IS NULL AND error IS NULL"));
        m.put("uploadsRefused", outboxCount("error IS NOT NULL"));
        m.put("metaspaceBytes", metaspaceUsed());
        m.put("loadedClasses", ManagementFactory.getClassLoadingMXBean().getLoadedClassCount());
        m.put("retiredLoaders", retired.total());
        m.put("retiredLoadersAlive", retired.alive());
        m.put("history", history());
        m.put("stationHome", StationHome.path().toString());
        m.put("java", System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + ")");
        m.put("os", System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch"));
        String sqlite = KernelDb.sqliteVersion();
        m.put("sqlite", sqlite);
        m.put("sqliteOld", sqliteOlderThan335(sqlite));
        m.put("sqliteJson", sqliteHasJson());
        if (Autostart.offered()) {
            Autostart.State auto = Autostart.state();
            m.put("autostart", auto.enabled() ? "enabled: " + auto.command() : auto.command() != null ? auto.command() : "disabled");
        }
        return m;
    }

    private boolean sqliteHasJson() {
        try {
            return db.read(c -> {
                try (var s = c.createStatement(); var rs = s.executeQuery("SELECT json_extract('{\"a\":1}', '$.a')")) {
                    return rs.next();
                }
            });
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean sqliteOlderThan335(String description) {
        Matcher match = Pattern.compile("SQLite (\\d+)\\.(\\d+)").matcher(description);
        if (!match.find()) {
            return false;
        }
        int major = Integer.parseInt(match.group(1));
        int minor = Integer.parseInt(match.group(2));
        return major < 3 || (major == 3 && minor < 35);
    }

    private String schemaVersion() {
        return db.read(c -> {
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT MAX(version) FROM module_migrations")) {
                return rs.next() ? rs.getString(1) : null;
            }
        });
    }

    private List<Map<String, String>> history() {
        return db.read(c -> {
            List<Map<String, String>> rows = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT at, version, event, detail FROM module_history ORDER BY rowid DESC LIMIT 50")) {
                while (rs.next()) {
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("at", rs.getString(1));
                    row.put("version", rs.getString(2));
                    row.put("event", rs.getString(3));
                    row.put("detail", rs.getString(4));
                    rows.add(row);
                }
            }
            return rows;
        });
    }

    private static long metaspaceUsed() {
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getName().equals("Metaspace")) {
                return pool.getUsage().getUsed();
            }
        }
        return -1;
    }

    private int outboxCount(String where) {
        return db.read(c -> {
            try (java.sql.PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM kernel_outbox WHERE " + where);
                 java.sql.ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        });
    }
}
