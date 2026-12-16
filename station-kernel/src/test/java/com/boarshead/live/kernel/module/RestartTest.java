package com.boarshead.live.kernel.module;

import com.boarshead.live.api.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RestartTest {

    private static final String SICK_V1 = "new SelfCheckResult(!Boolean.getBoolean(\"t.restart.v1.sick\"), \"v1 sick\")";
    private static final String SICK_V2 = "new SelfCheckResult(!Boolean.getBoolean(\"t.restart.v2.sick\"), \"v2 sick\")";

    @TempDir
    Path tmp;

    MutableClock clock;
    Station before;
    Station after;

    @BeforeEach
    void setUp() throws Exception {
        clock = new MutableClock(Instant.parse("2026-01-01T08:00:00Z"));
        before = new Station(tmp, clock);
        before.offer(Station.release(tmp, "v1", 1, "B1", "", SICK_V1));
        before.updater.tick();
        clock.advance(Duration.ofMinutes(5));
        before.updater.tick();
        before.offer(Station.release(tmp, "v2", 4, "B2", "", SICK_V2));
        before.updater.tick();
        assertEquals("v2", before.live());
        assertTrue(before.updater.probationRunning());
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("t.restart.v1.sick");
        System.clearProperty("t.restart.v2.sick");
        if (after != null) {
            after.close();
        }
    }

    @Test
    void restartDuringProbation_startsCurrent() throws Exception {
        restart();

        assertEquals("v2", after.live());
        assertEquals("<p>home v2</p>", Station.body(after.get("/")));
        assertEquals("4", after.state.get("current_release_seq"));
        assertEquals(1, after.history("v2", "installed"));
        assertTrue(after.updater.probationRunning());

        clock.advance(Duration.ofMinutes(5));
        after.updater.tick();
        assertEquals(1, after.history("v1", "retired"));
        assertFalse(Files.exists(tmp.resolve("modules/v1")));
        assertNull(after.state.previous());
    }

    @Test
    void currentFailsSelfCheck_startsPrevious() throws Exception {
        System.setProperty("t.restart.v2.sick", "true");

        restart();

        assertEquals("v1", after.live());
        assertEquals("<p>home v1</p>", Station.body(after.get("/")));
        assertEquals("v1", after.state.current());
        assertNull(after.state.previous());
        assertEquals("1", after.state.get("current_release_seq"));
        assertFalse(after.state.badVersions().contains("v2"), "a failure at restart must not ban the version");
        assertFalse(after.updater.probationRunning());
    }

    @Test
    void bothFail_showsWaiting() throws Exception {
        System.setProperty("t.restart.v1.sick", "true");
        System.setProperty("t.restart.v2.sick", "true");

        restart();

        assertNull(after.live());
        Response page = after.get("/");
        assertEquals(200, page.status());
        String html = Station.body(page);
        assertTrue(html.contains("v2 sick") && html.contains("v1 sick"), html);
        assertNull(after.state.current());
        assertNull(after.state.get("current_release_seq"));
    }

    @Test
    void restartAfterProbation_startsCurrentWithoutProbation() throws Exception {
        clock.advance(Duration.ofMinutes(5));
        before.updater.tick();

        restart();

        assertEquals("v2", after.live());
        assertFalse(after.updater.probationRunning());
    }

    private void restart() {
        before.close();
        after = new Station(tmp, clock);
        after.updater.restore();
    }
}
