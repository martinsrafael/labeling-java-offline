package com.boarshead.live.kernel.module;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

public final class ActivityTracker {

    private final Clock clock;
    private final AtomicLong lastMs = new AtomicLong(Long.MIN_VALUE);

    public ActivityTracker(Clock clock) {
        this.clock = clock;
    }

    public void touch() {
        lastMs.accumulateAndGet(clock.millis(), Math::max);
    }

    public long lastMs() {
        return lastMs.get();
    }

    public boolean idleFor(Duration d) {
        long last = lastMs.get();
        return last == Long.MIN_VALUE || clock.millis() - last >= d.toMillis();
    }
}
