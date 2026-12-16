package com.boarshead.live.kernel.module;

import com.boarshead.live.api.SelfCheckResult;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

public final class Probation {

    public static final Duration LENGTH = Duration.ofMinutes(5);
    public static final Duration ERROR_WINDOW = Duration.ofSeconds(60);
    public static final Duration SELF_CHECK_EVERY = Duration.ofSeconds(30);
    public static final Duration SELF_CHECK_TIMEOUT = Duration.ofSeconds(10);
    public static final int ERROR_LIMIT = 5;

    public interface Listener {
        void tripped(String reason);

        void passed();
    }

    private final Clock clock;
    private final Callable<SelfCheckResult> selfCheck;
    private final Listener listener;
    private final Executor checks;
    private final Instant started;
    private final Deque<Instant> errors = new ArrayDeque<>();
    private Instant lastCheck;
    private CompletableFuture<String> pendingCheck;
    private Instant checkStarted;
    private boolean over;

    public Probation(Clock clock, Callable<SelfCheckResult> selfCheck, Listener listener) {
        this(clock, selfCheck, listener, Runnable::run);
    }

    public Probation(Clock clock, Callable<SelfCheckResult> selfCheck, Listener listener, Executor checks) {
        this.clock = clock;
        this.selfCheck = selfCheck;
        this.listener = listener;
        this.checks = checks;
        this.started = clock.instant();
        this.lastCheck = started;
    }

    public void recordError(String detail) {
        String reason;
        synchronized (this) {
            if (over) {
                return;
            }
            Instant now = clock.instant();
            Instant windowStart = now.minus(ERROR_WINDOW);
            while (!errors.isEmpty() && !errors.peekFirst().isAfter(windowStart)) {
                errors.removeFirst();
            }
            errors.addLast(now);
            if (errors.size() < ERROR_LIMIT) {
                return;
            }
            reason = errors.size() + " errors in 60 s, last: " + detail;
            over = true;
        }
        listener.tripped(reason);
    }

    public void tick() {
        Instant now = clock.instant();
        String failure = null;
        boolean passed = false;
        synchronized (this) {
            if (over) {
                return;
            }
            if (pendingCheck == null && !now.isBefore(lastCheck.plus(SELF_CHECK_EVERY))
                    && now.isBefore(started.plus(LENGTH))) {
                lastCheck = now;
                checkStarted = now;
                pendingCheck = CompletableFuture.supplyAsync(this::runSelfCheck, checks);
            }
            if (pendingCheck != null) {
                if (pendingCheck.isDone()) {
                    failure = pendingCheck.join();
                    pendingCheck = null;
                } else if (!now.isBefore(checkStarted.plus(SELF_CHECK_TIMEOUT))) {
                    failure = "self-check timed out after " + SELF_CHECK_TIMEOUT.toSeconds() + " s";
                    pendingCheck = null;
                }
            }
            if (failure == null && pendingCheck == null && !now.isBefore(started.plus(LENGTH))) {
                passed = true;
            }
            if (failure != null || passed) {
                over = true;
            }
        }
        if (failure != null) {
            listener.tripped(failure);
        } else if (passed) {
            listener.passed();
        }
    }

    public synchronized boolean running() {
        return !over;
    }

    private String runSelfCheck() {
        try {
            SelfCheckResult r = selfCheck.call();
            if (r != null && r.ok()) {
                return null;
            }
            return "self-check failed: " + (r == null ? "no result" : r.message());
        } catch (Throwable e) {
            return "self-check threw: " + e;
        }
    }
}
