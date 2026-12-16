package com.boarshead.live.kernel.module;

import com.boarshead.live.api.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwitchTest {

    @TempDir
    Path tmp;

    MutableClock clock;
    Station st;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-01-01T08:00:00Z"));
        st = new Station(tmp, clock);
    }

    @AfterEach
    void tearDown() {
        st.close();
    }

    @Test
    void noSwitchWhilePrinting() throws Exception {
        st.printing.set(true);
        st.offer(Station.release(tmp, "v1", 1, "P1", ""));

        st.updater.tick();
        clock.advance(Duration.ofMinutes(3));
        st.updater.tick();
        assertNull(st.live());

        st.printing.set(false);
        st.updater.tick();
        assertEquals("v1", st.live());
    }

    @Test
    void noSwitchWithRecentActivity_thenSwitchAfterIdle() throws Exception {
        st.activity.touch();
        st.offer(Station.release(tmp, "v1", 1, "A1", ""));

        clock.advance(Duration.ofSeconds(4));
        st.updater.tick();
        assertNull(st.live());

        clock.advance(Duration.ofSeconds(1));
        st.updater.tick();
        assertEquals("v1", st.live());
    }

    @Test
    void switchAfter2MinutesEvenIfActive_butNotMidPrint() throws Exception {
        st.offer(Station.release(tmp, "v1", 1, "C1", ""));
        st.activity.touch();
        st.updater.tick();
        assertNull(st.live());

        for (int s = 0; s < 119; s++) {
            clock.advance(Duration.ofSeconds(1));
            st.activity.touch();
            st.updater.tick();
        }
        assertNull(st.live());

        clock.advance(Duration.ofSeconds(1));
        st.activity.touch();
        st.printing.set(true);
        st.updater.tick();
        assertNull(st.live());

        st.printing.set(false);
        st.updater.tick();
        assertEquals("v1", st.live());
    }

    @Test
    void switch_updatesStateAndHistory_andPreviousStaysLoadedDuringProbation() throws Exception {
        goLive(Station.release(tmp, "v1", 1, "S1", ""));
        st.offer(Station.release(tmp, "v2", 4, "S2", ""));
        st.updater.tick();

        assertEquals("v2", st.live());
        assertEquals("v2", st.state.current());
        assertEquals("v1", st.state.previous());
        assertEquals("4", st.state.get("current_release_seq"));
        assertEquals(1, st.history("v2", "switched"));
        assertEquals(1, st.history("v2", "installed"));
        assertTrue(st.updater.probationRunning());
        assertTrue(Files.isDirectory(tmp.resolve("modules/v1")));
    }

    @Test
    void inFlightRequestFinishesOnOldGeneration() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        System.getProperties().put("t.entered", entered);
        System.getProperties().put("t.release", release);
        try {
            goLive(Station.release(tmp, "v1", 1, "F1", """
                    ctx.routes().post("/slow", r -> {
                        ((java.util.concurrent.CountDownLatch) System.getProperties().get("t.entered")).countDown();
                        ((java.util.concurrent.CountDownLatch) System.getProperties().get("t.release")).await();
                        return Response.html("slow " + ctx.moduleVersion());
                    });
                    """));
            CompletableFuture<Response> slow = CompletableFuture.supplyAsync(() -> {
                try {
                    return st.post("/slow");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            assertTrue(entered.await(5, TimeUnit.SECONDS));

            st.offer(Station.release(tmp, "v2", 4, "F2", ""));
            st.updater.tick();
            assertEquals("<p>home v2</p>", Station.body(st.get("/")));

            release.countDown();
            Response old = slow.get(5, TimeUnit.SECONDS);
            assertEquals(200, old.status());
            assertEquals("slow v1", Station.body(old));
        } finally {
            System.getProperties().remove("t.entered");
            System.getProperties().remove("t.release");
        }
    }

    @Test
    void missingRouteAfterSwitch_redirectsToStart() throws Exception {
        goLive(Station.release(tmp, "v1", 1, "M1", "ctx.routes().get(\"/history\", r -> Response.html(\"history\"));"));
        assertEquals(200, st.get("/history").status());

        st.offer(Station.release(tmp, "v2", 4, "M2", ""));
        st.updater.tick();

        Response r = st.get("/history");
        assertEquals(303, r.status());
        assertEquals("/", r.headers().get("Location"));
    }

    @Test
    void runtimeErrors_rollBackToPrevious_andVersionIsNeverLoadedAgain() throws Exception {
        Path v1 = Station.release(tmp, "v1", 1, "R1", "");
        goLive(v1);
        Path bad = Station.release(tmp, "v2-bad-runtime", 3, "R2",
                "ctx.routes().post(\"/print\", r -> { throw new IllegalStateException(\"printer exploded\"); });");
        st.offer(bad);
        st.updater.tick();
        assertEquals("v2-bad-runtime", st.live());

        for (int i = 0; i < 5; i++) {
            assertEquals(500, st.post("/print").status());
        }

        assertEquals("v1", st.live());
        assertEquals("v1", st.state.current());
        assertNull(st.state.previous());
        assertEquals("1", st.state.get("current_release_seq"));
        assertTrue(st.state.badVersions().contains("v2-bad-runtime"));
        assertEquals(1, st.count("SELECT count(*) FROM module_history WHERE version = 'v2-bad-runtime'"
                + " AND event = 'rolled_back' AND detail LIKE '%5 errors%'"));
        assertFalse(st.updater.probationRunning());

        st.updater.tick();
        assertFalse(Files.exists(tmp.resolve("modules/v2-bad-runtime")));
        assertEquals("<p>home v1</p>", Station.body(st.get("/")));
        st.offer(bad);
        st.updater.tick();
        assertEquals("v1", st.live());
    }

    @Test
    void reportedPrintFailures_doNotRollBack() throws Exception {
        goLive(Station.release(tmp, "v1", 1, "Q1", ""));
        st.offer(Station.release(tmp, "v2", 4, "Q2",
                "ctx.routes().post(\"/print\", r -> { ctx.reportPrintFailure(\"jam\"); return Response.html(\"failed\"); });"));
        st.updater.tick();

        for (int i = 0; i < 6; i++) {
            st.post("/print");
        }

        assertEquals("v2", st.live());
        assertEquals(0, st.count("SELECT count(*) FROM module_history WHERE version = 'v2'"
                + " AND event = 'rolled_back'"));
    }

    @Test
    void probationPassed_retiresPrevious() throws Exception {
        goLive(Station.release(tmp, "v1", 1, "T1", ""));
        st.offer(Station.release(tmp, "v2", 4, "T2", ""));
        st.updater.tick();

        clock.advance(Duration.ofMinutes(5));
        st.updater.tick();

        assertFalse(st.updater.probationRunning());
        assertNull(st.state.previous());
        assertEquals(1, st.history("v1", "retired"));
        assertFalse(Files.exists(tmp.resolve("modules/v1")));
        assertEquals("v2", st.live());
    }

    @Test
    void firstInstallTrip_unloads_andWaitingPageShowsReason() throws Exception {
        st.offer(Station.release(tmp, "v1", 1, "W1", "",
                "new SelfCheckResult(!Boolean.getBoolean(\"t.w1.sick\"), \"scale table missing\")"));
        st.updater.tick();
        assertEquals("v1", st.live());

        System.setProperty("t.w1.sick", "true");
        try {
            clock.advance(Duration.ofSeconds(30));
            st.updater.tick();
        } finally {
            System.clearProperty("t.w1.sick");
        }

        assertNull(st.live());
        assertNull(st.state.current());
        Response page = st.get("/");
        assertEquals(200, page.status());
        assertTrue(Station.body(page).contains("scale table missing"), Station.body(page));
        st.updater.tick();
        assertFalse(Files.exists(tmp.resolve("modules/v1")));
    }

    @Test
    void newReleaseWaitsForProbationToEnd() throws Exception {
        st.offer(Station.release(tmp, "v1", 1, "N1", ""));
        st.updater.tick();
        st.offer(Station.release(tmp, "v2", 4, "N2", ""));

        clock.advance(Duration.ofMinutes(3));
        st.updater.tick();
        assertEquals("v1", st.live());

        clock.advance(Duration.ofMinutes(2));
        st.updater.tick();
        st.updater.tick();
        assertEquals("v2", st.live());
    }

    @Test
    void missingPostRouteAfterSwitch_redirectsToStart() throws Exception {
        goLive(Station.release(tmp, "v1", 1, "MP1", "ctx.routes().post(\"/history/clear\", r -> Response.html(\"ok\"));"));
        st.offer(Station.release(tmp, "v2", 4, "MP2", ""));
        st.updater.tick();

        Response plain = st.post("/history/clear");
        assertEquals(303, plain.status());
        assertEquals("/", plain.headers().get("Location"));

        Response htmx = st.router.route(new com.boarshead.live.api.Request("POST", "/history/clear", Map.of(), Map.of(),
                Map.of("x-csrf-token", st.csrf.value(), "hx-request", "true")));
        assertEquals(200, htmx.status());
        assertEquals("/", htmx.headers().get("HX-Redirect"));
    }

    @Test
    void switchStateWriteFails_keepsOldRouted_andRetriesNextTick() throws Exception {
        goLive(Station.release(tmp, "v1", 1, "SW1", ""));
        ModuleUpdater.StateWriter real = st.updater.stateWriter();
        AtomicInteger failures = new AtomicInteger(1);
        st.updater.stateWriter(work -> {
            if (failures.getAndDecrement() > 0) {
                throw new IllegalStateException("database is locked");
            }
            real.write(work);
        });
        st.offer(Station.release(tmp, "v2", 4, "SW2", ""));

        st.updater.tick();
        assertEquals("v1", st.live());
        assertEquals("v1", st.state.current());
        assertFalse(st.updater.probationRunning());
        assertEquals(0, st.history("v2", "switched"));

        st.updater.tick();
        assertEquals("v2", st.live());
        assertEquals("v2", st.state.current());
        assertEquals("v1", st.state.previous());
        assertTrue(st.updater.probationRunning());
    }

    @Test
    void rollbackStateWriteFails_retriesBeforeSwappingBack() throws Exception {
        goLive(Station.release(tmp, "v1", 1, "RW1", ""));
        st.offer(Station.release(tmp, "v2-bad-runtime", 3, "RW2",
                "ctx.routes().post(\"/print\", r -> { throw new IllegalStateException(\"boom\"); });"));
        st.updater.tick();
        ModuleUpdater.StateWriter real = st.updater.stateWriter();
        AtomicInteger failures = new AtomicInteger(2);
        List<String> routedDuringWrites = new ArrayList<>();
        st.updater.stateWriter(work -> {
            routedDuringWrites.add(st.live());
            if (failures.getAndDecrement() > 0) {
                throw new IllegalStateException("database is locked");
            }
            real.write(work);
        });

        for (int i = 0; i < 5; i++) {
            st.post("/print");
        }

        assertEquals(List.of("v2-bad-runtime", "v2-bad-runtime", "v2-bad-runtime"), routedDuringWrites);
        assertEquals("v1", st.live());
        assertEquals("v1", st.state.current());
        assertTrue(st.state.badVersions().contains("v2-bad-runtime"));
        assertEquals(1, st.history("v2-bad-runtime", "rolled_back"));
    }

    @Test
    void failingAsyncTask_isLoggedNotSwallowed() {
        PrintStream before = System.err;
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
        try {
            ModuleUpdater.logged("rollback of v9", () -> {
                throw new IllegalStateException("disk full");
            }).run();
        } finally {
            System.setErr(before);
        }

        String logged = err.toString(StandardCharsets.UTF_8);
        assertTrue(logged.contains("rollback of v9 failed") && logged.contains("disk full"), logged);
    }

    @Test
    void startingPage_untilRestoreFinishes() throws Exception {
        st.router.showStarting();
        assertTrue(Station.body(st.get("/")).contains("Starting"));

        st.updater.restore();

        String html = Station.body(st.get("/"));
        assertFalse(html.contains("Starting"), html);
        assertTrue(html.contains("Waiting for first sync"), html);
    }

    @Test
    void printIsRefusedDuringChecks_andWorksOnceRouted() throws Exception {
        String routes = """
                String[] atStart = new String[1];
                try { ctx.hardware().print("start"); atStart[0] = "printed"; } catch (java.io.IOException e) { atStart[0] = e.getMessage(); }
                ctx.routes().get("/print", r -> {
                    try { ctx.hardware().print("get"); return Response.html("printed"); }
                    catch (java.io.IOException e) { return Response.html(e.getMessage()); }
                });
                ctx.routes().get("/start", r -> Response.html(atStart[0] + " / " + ctx.hardware().scale().weight()
                        + " / " + ctx.hardware().printer().status()));
                """;
        st.offer(Station.release(tmp, "v1", 1, "Printer", routes));
        assertTrue(st.hardware.printed.isEmpty(), "staging start() and smoke GETs must not print");

        st.updater.tick();
        assertEquals("v1", st.live());

        assertEquals("print is disabled during checks / 1.00 / ready", Station.body(st.get("/start")));
        assertEquals("printed", Station.body(st.get("/print")));
        assertEquals(List.of("get"), st.hardware.printed);
    }

    private void goLive(Path zip) throws Exception {
        st.offer(zip);
        st.updater.tick();
        clock.advance(Duration.ofMinutes(5));
        st.updater.tick();
    }
}
