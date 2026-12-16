package com.boarshead.live.kernel.module;

import com.boarshead.live.kernel.sync.ModuleManifest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

public final class DevModuleSource {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ModuleUpdater updater;
    private final Path moduleDir;
    private final Path uiDir;
    private long loadedStamp = -1;
    private long seenStamp = -1;
    private long lastSeq;
    private volatile String lastResult = "not loaded yet";

    public DevModuleSource(ModuleUpdater updater, Path moduleDir, Path uiDir) {
        this.updater = updater;
        this.moduleDir = moduleDir;
        this.uiDir = uiDir;
    }

    public Path moduleDir() {
        return moduleDir;
    }

    public Path uiDir() {
        return uiDir;
    }

    public String lastResult() {
        return lastResult;
    }

    public synchronized String reload() {
        long stamp = newestStamp();
        loadedStamp = stamp;
        seenStamp = stamp;
        Path json = moduleDir.resolve("module.json");
        if (!Files.isRegularFile(json)) {
            return lastResult = "no module.json in " + moduleDir + "; build the module first";
        }
        // releaseSeq must grow on every reload so a dev build always counts as an upgrade
        long seq = Math.max(System.currentTimeMillis(), lastSeq + 1);
        lastSeq = seq;
        try {
            ModuleManifest built = ModuleManifest.fromFile(json);
            ModuleManifest dev = new ModuleManifest("dev-" + seq, seq, built.mainClass(), built.apiVersion(),
                    built.features());
            updater.offerFolder(moduleDir, dev);
            lastResult = "staged " + dev.version() + " from " + moduleDir;
        } catch (RejectedRelease e) {
            lastResult = "rejected: " + e.reason();
        } catch (IOException | RuntimeException e) {
            lastResult = "failed: " + e;
        }
        System.out.println("dev reload: " + lastResult);
        return lastResult;
    }

    // reloads once the newest timestamp has held still for one tick, so a build in progress is not picked up half-written
    public void watch(ScheduledExecutorService scheduler) {
        scheduler.scheduleWithFixedDelay(ModuleUpdater.logged("dev module watch", this::check), 1, 1, TimeUnit.SECONDS);
    }

    private synchronized void check() {
        long stamp = newestStamp();
        if (stamp != loadedStamp && stamp == seenStamp) {
            reload();
        }
        seenStamp = stamp;
    }

    private long newestStamp() {
        return Math.max(newest(moduleDir), uiDir == null ? 0 : newest(uiDir));
    }

    private static long newest(Path dir) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.mapToLong(p -> {
                try {
                    return Files.getLastModifiedTime(p).toMillis();
                } catch (IOException e) {
                    return 0;
                }
            }).max().orElse(0);
        } catch (IOException | UncheckedIOException e) {
            return 0;
        }
    }

    static void copy(Path from, Path to, ModuleManifest m) throws IOException {
        if (!Generation.deleteTree(to)) {
            throw new RejectedRelease("could not clear " + to);
        }
        List<Path> files;
        try (Stream<Path> walk = Files.walk(from)) {
            files = walk.toList();
        }
        for (Path src : files) {
            Path target = to.resolve(from.relativize(src).toString());
            if (Files.isDirectory(src)) {
                Files.createDirectories(target);
            } else {
                Files.createDirectories(target.getParent());
                Files.copy(src, target);
            }
        }
        ObjectNode json = (ObjectNode) JSON.readTree(to.resolve("module.json").toFile());
        json.put("version", m.version());
        json.put("releaseSeq", m.releaseSeq());
        JSON.writerWithDefaultPrettyPrinter().writeValue(to.resolve("module.json").toFile(), json);
    }
}
