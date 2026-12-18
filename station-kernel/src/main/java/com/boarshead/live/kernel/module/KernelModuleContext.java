package com.boarshead.live.kernel.module;

import com.boarshead.live.api.Db;
import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.ModuleContext;
import com.boarshead.live.api.Outbox;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.Routes;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.api.SyncedData;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.db.StationLock;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.sync.KernelOutbox;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class KernelModuleContext implements ModuleContext {

    private static final String M_TABLE = "(?:\"m_\\w+\"|m_\\w+)(?![\\w.\"])";
    private static final Pattern WRITE = Pattern.compile(
            "\\s*(?:INSERT (?:OR \\w+ )?INTO|UPDATE(?: OR \\w+)?|DELETE FROM) " + M_TABLE, Pattern.CASE_INSENSITIVE);
    private static final Pattern READ = Pattern.compile("\\s*(?:SELECT|WITH)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern KERNEL_TABLE = Pattern.compile(
            "\\b(?:kernel_state|kernel_outbox|module_migrations|module_history|sqlite_\\w+|pragma_\\w+)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SECOND_STATEMENT = Pattern.compile(";\\s*\\S");

    private final Generation generation;
    private final KernelDb kernelDb;
    private final StationLock lock;
    private final KernelState state;
    private final Hardware hardware;
    private final Hardware gatedHardware = new GatedHardware();
    private volatile boolean live;
    private final Db db = new ModuleDb();
    private final SyncedData data = new KernelSyncedData();
    private final Outbox outbox;

    public KernelModuleContext(Generation generation, KernelDb kernelDb, StationLock lock, KernelState state,
                               Hardware hardware) {
        this.generation = generation;
        this.kernelDb = kernelDb;
        this.lock = lock;
        this.state = state;
        this.hardware = hardware;
        this.outbox = new KernelOutbox(kernelDb, lock);
    }

    @Override
    public Outbox outbox() {
        return outbox;
    }

    @Override
    public Routes routes() {
        return generation.routes();
    }

    @Override
    public Db db() {
        return db;
    }

    @Override
    public SyncedData data() {
        return data;
    }

    @Override
    public Hardware hardware() {
        return gatedHardware;
    }

    void goLive() {
        live = true;
    }

    @Override
    public long nextSerial() {
        return lock.call(state::nextSerial);
    }

    @Override
    public String moduleVersion() {
        return generation.version();
    }

    @Override
    public String stationId() {
        String id = state.stationId();
        return id == null ? "" : id;
    }

    @Override
    public void reportPrintFailure(String reason) {
        // never counted against the release: the cause is usually the printer, not the module
        System.err.println("print failed in module " + generation.version() + ": " + reason);
    }

    static void checkWrite(String sql) {
        if (!WRITE.matcher(sql).lookingAt() || KERNEL_TABLE.matcher(sql).find() || SECOND_STATEMENT.matcher(sql).find()) {
            throw new IllegalArgumentException("module db: writes are allowed only as one INSERT/UPDATE/DELETE on m_* tables: " + sql);
        }
    }

    static void checkRead(String sql) {
        if (!READ.matcher(sql).lookingAt() || KERNEL_TABLE.matcher(sql).find() || SECOND_STATEMENT.matcher(sql).find()) {
            throw new IllegalArgumentException("module db: reads are allowed only as one SELECT on m_* and synced_* tables: " + sql);
        }
    }

    private final class GatedHardware implements Hardware {

        @Override
        public ScaleReading scale() {
            return hardware.scale();
        }

        @Override
        public PrinterState printer() {
            return hardware.printer();
        }

        @Override
        public void print(String zpl) throws IOException {
            if (!live) {
                throw new IOException("print is disabled during checks");
            }
            hardware.print(zpl);
        }

        @Override
        public int printerDpi() {
            return hardware.printerDpi();
        }

        @Override
        public String printerFont() {
            return hardware.printerFont();
        }
    }

    private final class ModuleDb implements Db {

        @Override
        public List<Map<String, Object>> query(String sql, Object... args) {
            checkRead(sql);
            return kernelDb.read(c -> {
                // a WITH ... DELETE passes checkRead, so the connection itself refuses writes
                pragma(c, "PRAGMA query_only = 1");
                try (PreparedStatement ps = prepare(c, sql, args); ResultSet rs = ps.executeQuery()) {
                    ResultSetMetaData meta = rs.getMetaData();
                    List<Map<String, Object>> rows = new ArrayList<>();
                    while (rs.next()) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 1; i <= meta.getColumnCount(); i++) {
                            row.put(meta.getColumnLabel(i), rs.getObject(i));
                        }
                        rows.add(row);
                    }
                    return rows;
                } finally {
                    pragma(c, "PRAGMA query_only = 0");
                }
            });
        }

        @Override
        public int update(String sql, Object... args) {
            checkWrite(sql);
            return lock.call(() -> kernelDb.transaction(c -> {
                try (PreparedStatement ps = prepare(c, sql, args)) {
                    return ps.executeUpdate();
                }
            }));
        }

        private static void pragma(Connection c, String sql) throws SQLException {
            try (Statement st = c.createStatement()) {
                st.execute(sql);
            }
        }

        private static PreparedStatement prepare(Connection c, String sql, Object[] args) throws SQLException {
            PreparedStatement ps = c.prepareStatement(sql);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }
    }

    private final class KernelSyncedData implements SyncedData {

        @Override
        public List<String> tables() {
            return kernelDb.read(KernelDb::syncedTables);
        }

        @Override
        public String rowsJson(String table) {
            return kernelDb.read(c -> {
                if (!KernelDb.syncedTables(c).contains(table)) {
                    return "[]";
                }
                StringBuilder out = new StringBuilder("[");
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT json FROM " + KernelDb.syncedTable(table) + " ORDER BY key");
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        if (out.length() > 1) {
                            out.append(',');
                        }
                        out.append(rs.getString(1));
                    }
                }
                return out.append(']').toString();
            });
        }

        @Override
        public String dataVersion() {
            return state.get("data_version");
        }
    }
}
