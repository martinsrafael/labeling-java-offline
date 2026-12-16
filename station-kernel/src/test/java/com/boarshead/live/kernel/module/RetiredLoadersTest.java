package com.boarshead.live.kernel.module;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RetiredLoadersTest {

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
    void retiredGeneration_loaderIsCollected() throws Exception {
        st.offer(Station.release(tmp, "v1", 1, "G1", ""));
        st.updater.tick();
        st.get("/");
        clock.advance(Duration.ofMinutes(5));
        st.updater.tick();
        st.offer(Station.release(tmp, "v2", 2, "G2", ""));
        st.updater.tick();
        clock.advance(Duration.ofMinutes(5));
        st.updater.tick();
        assertEquals("v2", st.live());

        RetiredLoaders loaders = st.updater.retiredLoaders();
        assertEquals(1, loaders.total());
        RetiredLoaders.collectGarbage();
        assertEquals(0, loaders.alive());
    }

    @Test
    void threadLocalSetDuringStart_doesNotPinTheLoader() throws Exception {
        String pin = "ThreadLocal<Object> tl = new ThreadLocal<>(); tl.set(new Object[] { this, tl });";
        st.offer(Station.release(tmp, "v1", 1, "P1", pin));
        st.updater.tick();
        clock.advance(Duration.ofMinutes(5));
        st.updater.tick();
        st.offer(Station.release(tmp, "v2", 2, "P2", ""));
        st.updater.tick();
        clock.advance(Duration.ofMinutes(5));
        st.updater.tick();
        assertEquals("v2", st.live());

        RetiredLoaders.collectGarbage();
        assertEquals(0, st.updater.retiredLoaders().alive());
    }

    @Test
    void rolledBackGeneration_loaderIsCollected() throws Exception {
        st.offer(Station.release(tmp, "v1", 1, "H1", ""));
        st.updater.tick();
        clock.advance(Duration.ofMinutes(5));
        st.updater.tick();
        st.offer(Station.release(tmp, "v2", 2, "H2",
                "ctx.routes().get(\"/boom\", r -> { if (Boolean.getBoolean(\"t.h2.boom\")) throw new IllegalStateException(\"boom\"); return Response.html(\"ok\"); });"));
        st.updater.tick();
        assertEquals("v2", st.live());
        System.setProperty("t.h2.boom", "true");
        try {
            for (int i = 0; i < 5; i++) {
                st.get("/boom");
            }
        } finally {
            System.clearProperty("t.h2.boom");
        }
        st.updater.tick();
        assertEquals("v1", st.live());

        RetiredLoaders loaders = st.updater.retiredLoaders();
        assertEquals(1, loaders.total());
        RetiredLoaders.collectGarbage();
        assertEquals(0, loaders.alive());
    }
}
