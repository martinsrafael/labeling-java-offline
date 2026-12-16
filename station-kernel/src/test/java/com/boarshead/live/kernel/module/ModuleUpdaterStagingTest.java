package com.boarshead.live.kernel.module;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.db.StationLock;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.sync.ModuleManifest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModuleUpdaterStagingTest {

    private static final String MIGRATION = "CREATE TABLE m_history (id INTEGER PRIMARY KEY, code TEXT)";
    private static final String HISTORY_ROUTE = """
            ctx.routes().get("/", r -> Response.html("<p>print " + ctx.moduleVersion() + "</p>"));
            ctx.routes().get("/history", r -> {
                %s
                return Response.html("<p>" + ctx.db().query("SELECT count(*) AS n FROM m_history").get(0).get("n") + "</p>");
            });
            """;

    @TempDir
    Path tmp;

    KernelDb db;
    KernelState state;
    ModuleUpdater updater;
    Path modules;

    @BeforeEach
    void setUp() {
        db = KernelDb.open(tmp.resolve("k.db"));
        state = new KernelState(db);
        modules = tmp.resolve("modules");
        updater = new ModuleUpdater(modules, db, new StationLock(), state, new FakeHardware());
    }

    @Test
    void goodModule_stages() throws Exception {
        Path zip = module("v1", "Good", "");

        StagedGeneration staged = updater.stage(zip, ModuleManifest.fromZip(zip));

        Generation g = staged.generation();
        assertEquals("v1", g.version());
        assertTrue(Files.isDirectory(modules.resolve("v1")));
        assertTrue(tableExists("m_history"));
        assertEquals(1, count("SELECT count(*) FROM module_migrations WHERE version = 'v1'"));
        Response page = g.handle(new Request("GET", "/", Map.of(), Map.of(), Map.of()));
        assertEquals(200, page.status());
        assertEquals("<p>print v1</p>", new String(page.body(), StandardCharsets.UTF_8));
        assertSame(g.loader(), g.module().getClass().getClassLoader());
        assertEquals(1, count("SELECT count(*) FROM module_history WHERE version = 'v1' AND event = 'installed'"));
        g.close();
    }

    @Test
    void moduleWhoseRouteThrows_rejected_andTableNotCreated() throws Exception {
        Path zip = module("v2-bad-check", "BadCheck", "if (r != null) throw new IllegalStateException(\"history broke\");");

        RejectedRelease e = assertThrows(RejectedRelease.class, () -> updater.stage(zip, ModuleManifest.fromZip(zip)));

        assertTrue(e.getMessage().contains("/history"), e.getMessage());
        assertFalse(tableExists("m_history"));
        assertEquals(0, count("SELECT count(*) FROM module_migrations"));
        assertEquals(1, count("SELECT count(*) FROM module_history WHERE version = 'v2-bad-check' AND event = 'rejected'"
                + " AND detail LIKE '%history broke%'"));
    }

    @Test
    void rejectedVersion_addedToBadVersions() throws Exception {
        Path zip = module("v2-bad-check", "BadCheck2", "if (r != null) throw new IllegalStateException(\"boom\");");

        assertThrows(RejectedRelease.class, () -> updater.stage(zip, ModuleManifest.fromZip(zip)));

        assertTrue(state.badVersions().contains("v2-bad-check"));
        assertThrows(RejectedRelease.class, () -> updater.stage(zip, ModuleManifest.fromZip(zip)));
        assertEquals(1, count("SELECT count(*) FROM module_history WHERE event = 'rejected'"));
    }

    @Test
    void folderDeletedAfterReject() throws Exception {
        Path zip = module("v2-bad-check", "BadCheck3", "if (r != null) throw new IllegalStateException(\"boom\");");

        assertThrows(RejectedRelease.class, () -> updater.stage(zip, ModuleManifest.fromZip(zip)));

        assertFalse(Files.exists(modules.resolve("v2-bad-check")));
    }

    @Test
    void failedSelfCheck_rejected() throws Exception {
        Path zip = TestModules.zip(tmp, "v5", "t.Sick", Map.of("t.Sick", TestModules.module("Sick",
                "ctx.routes().get(\"/\", r -> Response.html(\"ok\"));",
                "new SelfCheckResult(false, \"printer table missing\")")), Map.of());

        RejectedRelease e = assertThrows(RejectedRelease.class, () -> updater.stage(zip, ModuleManifest.fromZip(zip)));

        assertTrue(e.getMessage().contains("printer table missing"), e.getMessage());
    }

    @Test
    void forbiddenCall_rejectedBeforeStart() throws Exception {
        Path zip = TestModules.zip(tmp, "v6", "t.Spawn", Map.of("t.Spawn", TestModules.module("Spawn",
                "new Thread(() -> { }).start(); ctx.routes().get(\"/\", r -> Response.html(\"ok\"));",
                "new SelfCheckResult(true, \"ok\")")), Map.of());

        RejectedRelease e = assertThrows(RejectedRelease.class, () -> updater.stage(zip, ModuleManifest.fromZip(zip)));

        assertTrue(e.getMessage().contains("java/lang/Thread.start"), e.getMessage());
        assertFalse(Files.exists(modules.resolve("v6")));
    }

    @Test
    void moduleWriteToKernelTable_rejected() throws Exception {
        Path zip = TestModules.zip(tmp, "v7", "t.Sneaky", Map.of("t.Sneaky", TestModules.module("Sneaky",
                "ctx.db().update(\"DELETE FROM synced_items\"); ctx.routes().get(\"/\", r -> Response.html(\"ok\"));",
                "new SelfCheckResult(true, \"ok\")")), Map.of());

        RejectedRelease e = assertThrows(RejectedRelease.class, () -> updater.stage(zip, ModuleManifest.fromZip(zip)));

        assertTrue(e.getMessage().contains("m_*"), e.getMessage());
    }

    @Test
    void dotVersion_rejectedWithoutTouchingStationHome() throws Exception {
        Path zip = module("v1", "Good2", "");
        Files.createDirectories(modules.resolve("keep"));
        for (String hostile : new String[] {"..", ".", "../x", "a..b"}) {
            ModuleManifest m = new ModuleManifest(hostile, 1, "t.Good2", "1", Map.of());

            assertThrows(RejectedRelease.class, () -> updater.stage(zip, m), hostile);
        }
        assertTrue(Files.exists(tmp.resolve("k.db")));
        assertTrue(Files.isDirectory(modules.resolve("keep")));
    }

    @Test
    void stackOverflowInRoute_rejectedWithFullCleanup() throws Exception {
        Path zip = TestModules.zip(tmp, "v8", "t.Deep", Map.of("t.Deep", TestModules.module("Deep",
                "ctx.routes().get(\"/\", r -> Response.html(String.valueOf(depth(0))));",
                "new SelfCheckResult(true, \"ok\")").replace("public void stop() { }",
                "public void stop() { System.setProperty(\"t.deep.stopped\", \"yes\"); }"
                        + " static int depth(int n) { return depth(n + 1) + 1; }")),
                Map.of("V1__history.sql", MIGRATION));

        RejectedRelease e = assertThrows(RejectedRelease.class, () -> updater.stage(zip, ModuleManifest.fromZip(zip)));

        assertTrue(e.getMessage().contains("StackOverflowError"), e.getMessage());
        assertRejectedAndCleaned("v8");
        assertEquals("yes", System.clearProperty("t.deep.stopped"));
    }

    @Test
    void assertionErrorInStart_rejectedWithFullCleanup() throws Exception {
        Path zip = TestModules.zip(tmp, "v9", "t.Asserts", Map.of("t.Asserts", TestModules.module("Asserts",
                "throw new AssertionError(\"start broke\");", "new SelfCheckResult(true, \"ok\")")),
                Map.of("V1__history.sql", MIGRATION));

        RejectedRelease e = assertThrows(RejectedRelease.class, () -> updater.stage(zip, ModuleManifest.fromZip(zip)));

        assertTrue(e.getMessage().contains("start broke"), e.getMessage());
        assertRejectedAndCleaned("v9");
    }

    @Test
    void offer_supersedesUntakenStage_butNeverATakenOne() throws Exception {
        Path v1 = module("v1", "First", "");
        Path v2 = TestModules.zip(tmp, "v2", "t.Second", Map.of("t.Second", TestModules.module("Second",
                "ctx.routes().get(\"/\", r -> Response.html(\"two\"));", "new SelfCheckResult(true, \"ok\")")), Map.of());
        Path v3 = TestModules.zip(tmp, "v3", "t.Third", Map.of("t.Third", TestModules.module("Third",
                "ctx.routes().get(\"/\", r -> Response.html(\"three\"));", "new SelfCheckResult(true, \"ok\")")), Map.of());

        updater.offer(v1, ModuleManifest.fromZip(v1));
        updater.offer(v2, ModuleManifest.fromZip(v2));

        assertFalse(Files.exists(modules.resolve("v1")));
        assertEquals(1, count("SELECT count(*) FROM module_history WHERE version = 'v1' AND event = 'superseded'"));
        Generation taken = updater.takeStaged().orElseThrow().generation();
        assertEquals("v2", taken.version());
        assertTrue(updater.takeStaged().isEmpty());

        updater.offer(v3, ModuleManifest.fromZip(v3));

        assertTrue(Files.isDirectory(modules.resolve("v2")));
        assertEquals(200, taken.handle(new Request("GET", "/", Map.of(), Map.of(), Map.of())).status());
        assertEquals(0, count("SELECT count(*) FROM module_history WHERE version = 'v2' AND event = 'superseded'"));
        assertEquals("v3", updater.takeStaged().orElseThrow().generation().version());
    }

    private void assertRejectedAndCleaned(String version) throws Exception {
        assertFalse(Files.exists(modules.resolve(version)));
        assertTrue(state.badVersions().contains(version));
        assertFalse(tableExists("m_history"));
        assertEquals(1, count("SELECT count(*) FROM module_history WHERE version = '" + version + "' AND event = 'rejected'"));
    }

    private Path module(String version, String cls, String historyBody) throws Exception {
        return TestModules.zip(tmp, version, "t." + cls,
                Map.of("t." + cls, TestModules.module(cls, HISTORY_ROUTE.formatted(historyBody), "new SelfCheckResult(true, \"ok\")")),
                Map.of("V1__history.sql", MIGRATION));
    }

    private boolean tableExists(String name) throws Exception {
        return count("SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = '" + name + "'") == 1;
    }

    private long count(String sql) throws Exception {
        try (Connection c = db.connect(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static final class FakeHardware implements Hardware {
        public ScaleReading scale() {
            return new ScaleReading("1.00", "lb", true, "ok", Instant.now());
        }

        public PrinterState printer() {
            return new PrinterState("ready", "");
        }

        public void print(String zpl) {
        }
    }
}
