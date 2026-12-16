package com.boarshead.live.kernel.db;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

public final class StationLock {

    private final ReentrantLock lock = new ReentrantLock(true);

    public void run(Runnable work) {
        lock.lock();
        try {
            work.run();
        } finally {
            lock.unlock();
        }
    }

    public <T> T call(Supplier<T> work) {
        lock.lock();
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }
}
