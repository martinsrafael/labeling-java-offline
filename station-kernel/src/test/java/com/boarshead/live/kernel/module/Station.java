package com.boarshead.live.kernel.module;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.db.StationLock;
import com.boarshead.live.kernel.hardware.HardwareControl;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.sync.ModuleManifest;
import com.boarshead.live.kernel.sync.SyncStatus;
import com.boarshead.live.kernel.web.CsrfToken;
import com.boarshead.live.kernel.web.Router;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

final class Station implements AutoCloseable {

    final Path home;
    final MutableClock clock;
    final KernelDb db;
    final KernelState state;
    final ActivityTracker activity;
    final AtomicBoolean printing = new AtomicBoolean();
    final CsrfToken csrf = new CsrfToken();
    final Router router;
    final ModuleUpdater updater;
    final FakeHardware hardware = new FakeHardware();

    Station(Path home, MutableClock clock) {
        this.home = home;
        this.clock = clock;
        db = KernelDb.open(home.resolve("k.db"));
        state = new KernelState(db);
        state.setServerUrl("http://server:4000");
        activity = new ActivityTracker(clock);
        router = new Router(state, db, csrf, HardwareControl.NONE, SyncStatus.NONE, (url, id) -> null, activity);
        updater = new ModuleUpdater(home.resolve("modules"), db, new StationLock(), state, hardware,
                router, activity, printing::get, clock, Runnable::run, Runnable::run);
    }

    static Path release(Path work, String version, long seq, String cls, String routes, String selfCheck)
            throws Exception {
        String start = "ctx.routes().get(\"/\", r -> Response.html(\"<p>home \" + ctx.moduleVersion() + \"</p>\"));" + routes;
        return TestModules.zip(work, version, seq, "t." + cls,
                Map.of("t." + cls, TestModules.module(cls, start, selfCheck)), Map.of());
    }

    static Path release(Path work, String version, long seq, String cls, String routes) throws Exception {
        return release(work, version, seq, cls, routes, "new SelfCheckResult(true, \"ok\")");
    }

    void offer(Path zip) throws Exception {
        updater.offer(zip, ModuleManifest.fromZip(zip));
    }

    String live() {
        return router.generation() == null ? null : router.generation().version();
    }

    Response get(String path) throws Exception {
        return router.route(new Request("GET", path, Map.of(), Map.of(), Map.of()));
    }

    Response post(String path) throws Exception {
        return router.route(new Request("POST", path, Map.of(), Map.of(), Map.of("x-csrf-token", csrf.value())));
    }

    static String body(Response r) {
        return new String(r.body(), StandardCharsets.UTF_8);
    }

    long count(String sql) throws Exception {
        try (Connection c = db.connect(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    long history(String version, String event) throws Exception {
        return count("SELECT count(*) FROM module_history WHERE version = '" + version + "' AND event = '" + event + "'");
    }

    @Override
    public void close() {
        updater.close();
    }

    static final class FakeHardware implements Hardware {
        final List<String> printed = new CopyOnWriteArrayList<>();

        public ScaleReading scale() {
            return new ScaleReading("1.00", "lb", true, "ok", Instant.now());
        }

        public PrinterState printer() {
            return new PrinterState("ready", "");
        }

        public void print(String zpl) {
            printed.add(zpl);
        }
    }
}
