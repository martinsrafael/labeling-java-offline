package com.boarshead.live.kernel.module;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class RetiredLoaders {

    private final List<WeakReference<ClassLoader>> loaders = new CopyOnWriteArrayList<>();

    public void add(ClassLoader loader) {
        loaders.add(new WeakReference<>(loader));
    }

    public int total() {
        return loaders.size();
    }

    public int alive() {
        return (int) loaders.stream().filter(r -> r.get() != null).count();
    }

    public static void collectGarbage() {
        // one System.gc() does not always unload classes; the spike looped the same way
        for (int i = 0; i < 5; i++) {
            System.gc();
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
