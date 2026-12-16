package com.boarshead.live.kernel.module;

import com.boarshead.live.api.SelfCheckResult;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProbationTest {

    final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T08:00:00Z"));
    final List<String> trips = new ArrayList<>();
    final AtomicInteger passes = new AtomicInteger();
    final AtomicReference<SelfCheckResult> check = new AtomicReference<>(new SelfCheckResult(true, "ok"));
    final AtomicInteger checks = new AtomicInteger();
    final Probation probation = new Probation(clock, () -> {
        checks.incrementAndGet();
        return check.get();
    }, new Probation.Listener() {
        public void tripped(String reason) {
            trips.add(reason);
        }

        public void passed() {
            passes.incrementAndGet();
        }
    });

    @Test
    void fiveErrorsIn60s_trips() {
        for (int i = 0; i < 5; i++) {
            probation.recordError("GET /print threw " + i);
            clock.advance(Duration.ofSeconds(10));
        }

        assertEquals(1, trips.size());
        assertTrue(trips.getFirst().contains("5 errors"), trips.getFirst());
        assertFalse(probation.running());
        probation.recordError("more");
        assertEquals(1, trips.size());
    }

    @Test
    void fourErrors_noTrip() {
        for (int i = 0; i < 4; i++) {
            probation.recordError("e" + i);
            clock.advance(Duration.ofSeconds(10));
        }
        clock.advance(Duration.ofSeconds(25));
        probation.recordError("fifth, but the first fell out of the window");

        assertTrue(trips.isEmpty());
        assertTrue(probation.running());
    }

    @Test
    void failedSelfCheck_trips() {
        clock.advance(Duration.ofSeconds(29));
        probation.tick();
        assertEquals(0, checks.get());

        clock.advance(Duration.ofSeconds(1));
        probation.tick();
        assertEquals(1, checks.get());
        assertTrue(trips.isEmpty());

        check.set(new SelfCheckResult(false, "label table missing"));
        clock.advance(Duration.ofSeconds(30));
        probation.tick();

        assertEquals(1, trips.size());
        assertTrue(trips.getFirst().contains("label table missing"), trips.getFirst());
    }

    @Test
    void throwingSelfCheck_trips() {
        Probation p = new Probation(clock, () -> {
            throw new IllegalStateException("db gone");
        }, new Probation.Listener() {
            public void tripped(String reason) {
                trips.add(reason);
            }

            public void passed() {
            }
        });
        clock.advance(Duration.ofSeconds(30));

        p.tick();

        assertEquals(1, trips.size());
        assertTrue(trips.getFirst().contains("db gone"), trips.getFirst());
    }

    @Test
    void hungSelfCheck_timesOutAndTrips() {
        CountDownLatch never = new CountDownLatch(1);
        Probation p = hungProbation(never);
        try {
            clock.advance(Duration.ofSeconds(30));
            p.tick();
            clock.advance(Duration.ofSeconds(9));
            p.tick();
            assertTrue(trips.isEmpty());

            clock.advance(Duration.ofSeconds(1));
            p.tick();

            assertEquals(1, trips.size());
            assertTrue(trips.getFirst().contains("timed out"), trips.getFirst());
        } finally {
            never.countDown();
        }
    }

    @Test
    void errorsTripWhileSelfCheckHangs() {
        CountDownLatch never = new CountDownLatch(1);
        Probation p = hungProbation(never);
        try {
            clock.advance(Duration.ofSeconds(30));
            p.tick();
            for (int i = 0; i < 5; i++) {
                p.recordError("e" + i);
            }

            assertEquals(1, trips.size());
            assertTrue(trips.getFirst().contains("5 errors"), trips.getFirst());
        } finally {
            never.countDown();
        }
    }

    @Test
    void after5Minutes_noTrip_andRetires() {
        for (int i = 0; i < 10; i++) {
            clock.advance(Duration.ofSeconds(30));
            probation.tick();
        }

        assertTrue(trips.isEmpty());
        assertEquals(1, passes.get());
        assertFalse(probation.running());
        assertEquals(9, checks.get());
        probation.tick();
        assertTrue(trips.isEmpty());
        assertEquals(1, passes.get());
    }

    private Probation hungProbation(CountDownLatch release) {
        return new Probation(clock, () -> {
            release.await();
            return new SelfCheckResult(true, "ok");
        }, new Probation.Listener() {
            public void tripped(String reason) {
                trips.add(reason);
            }

            public void passed() {
                passes.incrementAndGet();
            }
        }, task -> Thread.ofVirtual().start(task));
    }
}
