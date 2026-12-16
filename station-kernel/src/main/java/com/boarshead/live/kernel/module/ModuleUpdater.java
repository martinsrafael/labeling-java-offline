package com.boarshead.live.kernel.module;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.api.SelfCheckResult;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.db.StationLock;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.sync.ModuleManifest;
import com.boarshead.live.kernel.sync.ModuleOffer;
import com.boarshead.live.kernel.web.Router;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class ModuleUpdater implements ModuleOffer {

    public static final String API_VERSION = "1";

    public static final Duration QUIET = Duration.ofSeconds(5);
    public static final Duration MAX_WAIT = Duration.ofMinutes(2);
    public static final Duration TICK = Duration.ofSeconds(1);
    private static final Duration RETIRE_WAIT = Duration.ofSeconds(30);

    private static final Pattern MIGRATION_FILE = Pattern.compile("^V(\\d+)__.+\\.sql$");

    private final Path modulesDir;
    private final KernelDb db;
    private final StationLock lock;
    private final KernelState state;
    private final Hardware hardware;
    private final AtomicReference<StagedGeneration> staged = new AtomicReference<>();
    private final Router router;
    private final ActivityTracker activity;
    private final BooleanSupplier printInProgress;
    private final Clock clock;
    private final RetiredLoaders retiredLoaders = new RetiredLoaders();
    private final Executor async;
    private final Executor selfChecks;
    private volatile StateWriter stateWriter;
    private final List<Retiring> retiring = new ArrayList<>();
    private StagedGeneration live;
    private StagedGeneration previous;
    private Probation probation;
    private Instant waitingSince;
    private volatile boolean dev;
    private volatile Path devUiDir;

    private record Retiring(Generation generation, String event, String detail, Instant deadline) {
    }

    interface StateWriter {
        void write(Runnable work);
    }

    public ModuleUpdater(Path modulesDir, KernelDb db, StationLock lock, KernelState state, Hardware hardware) {
        this(modulesDir, db, lock, state, hardware, null, new ActivityTracker(Clock.systemUTC()), () -> false,
                Clock.systemUTC(), Runnable::run, Runnable::run);
    }

    public ModuleUpdater(Path modulesDir, KernelDb db, StationLock lock, KernelState state, Hardware hardware,
                         Router router, ActivityTracker activity, BooleanSupplier printInProgress, Clock clock,
                         Executor async, Executor selfChecks) {
        this.modulesDir = modulesDir;
        this.db = db;
        this.lock = lock;
        this.state = state;
        this.hardware = hardware;
        this.router = router;
        this.activity = activity;
        this.printInProgress = printInProgress;
        this.clock = clock;
        this.async = async;
        this.selfChecks = selfChecks;
        // waits for a staging transaction instead of failing on SQLite's busy timeout
        this.stateWriter = work -> lock.run(() -> db.transaction(c -> {
            work.run();
            return null;
        }));
    }

    public RetiredLoaders retiredLoaders() {
        return retiredLoaders;
    }

    // dev mode: no probation, no wait for an idle operator, and templates resolve from uiDir first when given
    public void devMode(Path uiDir) {
        dev = true;
        devUiDir = uiDir;
    }

    public void start(ScheduledExecutorService scheduler) {
        scheduler.scheduleWithFixedDelay(logged("module host tick", this::tick),
                TICK.toMillis(), TICK.toMillis(), TimeUnit.MILLISECONDS);
    }

    public static Runnable logged(String what, Runnable task) {
        return () -> {
            try {
                task.run();
            } catch (VirtualMachineError e) {
                throw e;
            } catch (Throwable e) {
                System.err.println(what + " failed: " + e);
                e.printStackTrace();
            }
        };
    }

    StateWriter stateWriter() {
        return stateWriter;
    }

    void stateWriter(StateWriter w) {
        stateWriter = w;
    }

    private void writeStateRetrying(String what, Runnable work) {
        for (int attempt = 1; ; attempt++) {
            try {
                stateWriter.write(work);
                return;
            } catch (RuntimeException e) {
                System.err.println(what + ": state write failed (attempt " + attempt + "), retrying: " + e);
                try {
                    Thread.sleep(Math.min(1000L, 50L * attempt));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    @Override
    public void offer(Path zip, ModuleManifest manifest) {
        try {
            queue(stage(zip, manifest));
        } catch (RejectedRelease recorded) {
            // stage() already recorded it and marked the version bad, so the sync client must not retry
        }
    }

    // dev mode: an unsigned build folder goes through the same load, migrations and self-check as a download
    public void offerFolder(Path folder, ModuleManifest m) {
        queue(load(m.version(), dir -> {
            checkApi(m);
            DevModuleSource.copy(folder, dir, m);
            return m;
        }, true));
    }

    private void queue(StagedGeneration next) {
        StagedGeneration replaced;
        synchronized (this) {
            replaced = staged.getAndSet(next);
            if (replaced == null) {
                waitingSince = clock.instant();
            }
        }
        if (replaced != null) {
            replaced.generation().close();
            replaced.generation().deleteFolder();
            state.recordHistory(replaced.generation().version(), "superseded", "replaced by " + next.generation().version());
        }
    }

    public Optional<StagedGeneration> takeStaged() {
        return Optional.ofNullable(staged.getAndSet(null));
    }

    public void tick() {
        Probation p;
        synchronized (this) {
            p = probation;
        }
        if (p != null) {
            p.tick();
        }
        trySwitch();
        closeRetired();
    }

    public synchronized boolean probationRunning() {
        return probation != null;
    }

    public void restore() {
        if (router == null) {
            return;
        }
        String cur = state.current();
        if (cur == null) {
            router.showWaiting(null);
            return;
        }
        String prev = state.previous();
        if (cur.equals(prev)) {
            prev = null;
        }
        List<String> failures = new ArrayList<>();
        StagedGeneration current = restoreOne(cur, failures);
        StagedGeneration fallback = prev == null ? null : restoreOne(prev, failures);
        synchronized (this) {
            if (current != null) {
                String previousVersion = prev;
                writeStateRetrying("restore", () -> {
                    state.put("current_release_seq", Long.toString(current.manifest().releaseSeq()));
                    if (previousVersion != null && fallback == null) {
                        state.remove("previous");
                    }
                });
                live = current;
                previous = fallback;
                route(current);
                if (previousVersion != null) {
                    probationOrSkip(current);
                }
            } else if (fallback != null) {
                writeStateRetrying("restore", () -> {
                    state.put("current", fallback.generation().version());
                    state.remove("previous");
                    state.put("current_release_seq", Long.toString(fallback.manifest().releaseSeq()));
                    state.recordHistory(fallback.generation().version(), "switched", "after restart, " + failures.getFirst());
                });
                live = fallback;
                route(fallback);
            } else {
                writeStateRetrying("restore", () -> {
                    state.remove("current");
                    state.remove("previous");
                    state.remove("current_release_seq");
                });
                router.showWaiting("No module could start. " + String.join("; ", failures));
            }
        }
    }

    public void close() {
        List<Generation> all = new ArrayList<>();
        synchronized (this) {
            StagedGeneration pending = staged.getAndSet(null);
            for (StagedGeneration s : new StagedGeneration[] {live, previous, pending}) {
                if (s != null) {
                    all.add(s.generation());
                }
            }
            retiring.forEach(r -> all.add(r.generation()));
            retiring.clear();
            live = null;
            previous = null;
            probation = null;
        }
        all.forEach(Generation::close);
    }

    private StagedGeneration restoreOne(String version, List<String> failures) {
        try {
            return load(version, dir -> {
                if (!Files.isDirectory(dir)) {
                    throw new RejectedRelease("module folder is missing");
                }
                ModuleManifest m = ModuleManifest.fromFile(dir.resolve("module.json"));
                if (!version.equals(m.version())) {
                    throw new RejectedRelease("module.json names version " + m.version());
                }
                return m;
            }, false);
        } catch (RejectedRelease e) {
            failures.add(version + ": " + e.reason());
            return null;
        }
    }

    private synchronized void trySwitch() {
        if (router == null || probation != null || staged.get() == null || printInProgress.getAsBoolean()) {
            return;
        }
        boolean waitedEnough = waitingSince != null && !clock.instant().isBefore(waitingSince.plus(MAX_WAIT));
        if (!dev && !activity.idleFor(QUIET) && !waitedEnough) {
            return;
        }
        StagedGeneration next = staged.getAndSet(null);
        if (next != null) {
            switchTo(next);
        }
    }

    private void switchTo(StagedGeneration next) {
        StagedGeneration old = live;
        String version = next.generation().version();
        try {
            stateWriter.write(() -> {
                state.put("current", version);
                if (old == null) {
                    state.remove("previous");
                } else {
                    state.put("previous", old.generation().version());
                }
                state.put("current_release_seq", Long.toString(next.manifest().releaseSeq()));
                state.recordHistory(version, "switched", old == null ? "first install" : "from " + old.generation().version());
            });
        } catch (RuntimeException e) {
            System.err.println("switch to " + version + " deferred, state write failed: " + e);
            staged.set(next);
            return;
        }
        route(next);
        live = next;
        previous = old;
        waitingSince = null;
        probationOrSkip(next);
    }

    private void route(StagedGeneration g) {
        g.context().goLive();
        router.swap(g.generation());
    }

    private void probationOrSkip(StagedGeneration g) {
        if (!dev) {
            startProbation(g);
            return;
        }
        writeStateRetrying("dev switch to " + g.generation().version(), () -> state.remove("previous"));
        StagedGeneration old = previous;
        previous = null;
        if (old != null) {
            retire(old.generation(), "retired", "dev reload to " + g.generation().version());
        }
    }

    private void startProbation(StagedGeneration g) {
        Generation gen = g.generation();
        Probation p = new Probation(clock, gen::selfCheck, new Probation.Listener() {
            public void tripped(String reason) {
                // a trip can fire inside the module's own request, which must not close its generation underneath it
                async.execute(logged("rollback of " + gen.version(), () -> rollback(g, reason)));
            }

            public void passed() {
                pass(g);
            }
        }, selfChecks);
        probation = p;
        gen.listener(new Generation.Listener() {
            public void error(String detail) {
                p.recordError(detail);
            }
        });
    }

    private synchronized void rollback(StagedGeneration bad, String reason) {
        if (live != bad || probation == null) {
            return;
        }
        String version = bad.generation().version();
        StagedGeneration back = previous;
        writeStateRetrying("rollback of " + version, () -> {
            if (back != null) {
                state.put("current", back.generation().version());
                state.put("current_release_seq", Long.toString(back.manifest().releaseSeq()));
            } else {
                state.remove("current");
                state.remove("current_release_seq");
            }
            state.remove("previous");
            state.addBadVersion(version);
            state.recordHistory(version, "rolled_back", reason);
        });
        bad.generation().listener(Generation.Listener.NONE);
        probation = null;
        previous = null;
        live = back;
        if (back != null) {
            route(back);
        } else {
            router.showWaiting("Version " + version + " was rolled back: " + reason);
        }
        retire(bad.generation(), null, null);
        quietFromNow();
    }

    private synchronized void pass(StagedGeneration g) {
        if (live != g || probation == null) {
            return;
        }
        writeStateRetrying("end of probation for " + g.generation().version(), () -> state.remove("previous"));
        probation = null;
        g.generation().listener(Generation.Listener.NONE);
        StagedGeneration old = previous;
        previous = null;
        if (old != null) {
            retire(old.generation(), "retired", "after probation of " + g.generation().version());
        }
        quietFromNow();
    }

    private void quietFromNow() {
        if (staged.get() != null) {
            waitingSince = clock.instant();
        }
    }

    private void retire(Generation g, String event, String detail) {
        retiring.add(new Retiring(g, event, detail, clock.instant().plus(RETIRE_WAIT)));
    }

    private void closeRetired() {
        List<Retiring> ready = new ArrayList<>();
        synchronized (this) {
            Instant now = clock.instant();
            for (Retiring r : retiring) {
                if (r.generation().inFlight() == 0 || !now.isBefore(r.deadline())) {
                    ready.add(r);
                }
            }
            retiring.removeAll(ready);
        }
        for (Retiring r : ready) {
            r.generation().close();
            retiredLoaders.add(r.generation().loader());
            boolean deleted = r.generation().deleteFolder();
            if (r.event() != null) {
                state.recordHistory(r.generation().version(), r.event(), deleted ? r.detail() : r.detail() + " (folder not deleted)");
            }
        }
    }

    public StagedGeneration stage(Path zip, ModuleManifest m) {
        return load(m.version(), dir -> {
            checkApi(m);
            unpack(zip, dir);
            return m;
        }, true);
    }

    private interface Prepare {
        ModuleManifest at(Path dir) throws IOException;
    }

    private static void checkApi(ModuleManifest m) {
        if (!API_VERSION.equals(m.apiVersion())) {
            throw new RejectedRelease("unsupported apiVersion " + m.apiVersion());
        }
    }

    private StagedGeneration load(String version, Prepare prepare, boolean recordInstalled) {
        return onFreshThread("module-load " + version, () -> loadHere(version, prepare, recordInstalled));
    }

    // module libraries leave ThreadLocals (Jackson's buffer recyclers) that pin their class loader to a long-lived thread
    private static <T> T onFreshThread(String name, Supplier<T> work) {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread t = Thread.ofPlatform().name(name).start(() -> {
            try {
                result.set(work.get());
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        boolean interrupted = false;
        while (true) {
            try {
                t.join();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        Throwable e = failure.get();
        if (e instanceof RuntimeException r) {
            throw r;
        }
        if (e instanceof Error err) {
            throw err;
        }
        if (e != null) {
            throw new IllegalStateException(e);
        }
        return result.get();
    }

    private StagedGeneration loadHere(String version, Prepare prepare, boolean recordInstalled) {
        if (!ModuleManifest.isSafeVersion(version)) {
            throw new RejectedRelease("invalid module version");
        }
        if (state.badVersions().contains(version)) {
            throw new RejectedRelease("version " + version + " was rejected or rolled back before");
        }
        Path dir = modulesDir.resolve(version).normalize();
        if (!modulesDir.normalize().equals(dir.getParent())) {
            throw new RejectedRelease("module folder for " + version + " is outside " + modulesDir);
        }
        Generation g = null;
        try {
            ModuleManifest m = prepare.at(dir);
            checkApi(m);
            g = Generation.open(version, dir, devUiDir);
            List<String> violations = BytecodeScanner.scan(dir);
            if (!violations.isEmpty()) {
                throw new RejectedRelease("forbidden calls: " + String.join("; ", violations));
            }
            KernelModuleContext ctx = new KernelModuleContext(g, db, lock, state, hardware);
            List<Path> migrations = migrations(dir);
            Generation gen = g;
            lock.run(() -> db.transaction(c -> {
                MigrationRunner.run(c, version, migrations);
                check(gen, m.mainClass(), ctx);
                return null;
            }));
            if (recordInstalled) {
                state.recordHistory(version, "installed", null);
            }
            return new StagedGeneration(g, ctx, m);
        } catch (Throwable e) {
            RejectedRelease rejected = recordInstalled ? reject(version, g, dir, e) : restoreFailed(version, g, e);
            VirtualMachineError fatal = fatal(e);
            if (fatal != null) {
                throw fatal;
            }
            throw rejected;
        }
    }

    private static VirtualMachineError fatal(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof VirtualMachineError vm && !(t instanceof StackOverflowError)) {
                return vm;
            }
        }
        return null;
    }

    private static void check(Generation g, String mainClass, KernelModuleContext ctx) {
        try {
            g.start(mainClass, ctx);
        } catch (Throwable e) {
            throw new RejectedRelease("start() failed: " + describe(e), e);
        }
        SelfCheckResult result;
        try {
            result = g.selfCheck();
        } catch (Throwable e) {
            throw new RejectedRelease("selfCheck() threw: " + describe(e), e);
        }
        if (result == null || !result.ok()) {
            throw new RejectedRelease("selfCheck() failed: " + (result == null ? "no result" : result.message()));
        }
        for (String path : g.getPaths()) {
            Response r;
            try {
                r = g.call(new Request("GET", path, Map.of(), Map.of(), Map.of()));
            } catch (Throwable e) {
                throw new RejectedRelease("GET " + path + " threw: " + describe(e), e);
            }
            if (r == null || r.status() != 200 || r.body() == null || r.body().length == 0) {
                throw new RejectedRelease("GET " + path + " returned " + (r == null ? "null" : r.status())
                        + (r != null && r.status() == 200 ? " with an empty body" : ""));
            }
        }
    }

    private RejectedRelease reject(String version, Generation g, Path dir, Throwable cause) {
        String reason = cause instanceof RejectedRelease r ? r.reason() : describe(cause);
        if (g != null) {
            g.close();
        }
        boolean deleted = g != null ? g.deleteFolder() : Generation.deleteTree(dir);
        state.addBadVersion(version);
        state.recordHistory(version, "rejected", deleted ? reason : reason + " (folder not deleted)");
        return cause instanceof RejectedRelease r ? r : new RejectedRelease(reason, cause);
    }

    // A failure at restart can be passing (a jar locked by antivirus at boot), so the version stays allowed and on disk;
    // the next sync downloads it again, and a release that is really broken is rejected then.
    private RejectedRelease restoreFailed(String version, Generation g, Throwable cause) {
        String reason = cause instanceof RejectedRelease r ? r.reason() : describe(cause);
        if (g != null) {
            g.close();
        }
        state.recordHistory(version, "rejected", "after restart: " + reason);
        return cause instanceof RejectedRelease r ? r : new RejectedRelease(reason, cause);
    }

    private static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return root.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    private static void unpack(Path zip, Path dir) throws IOException {
        if (!Generation.deleteTree(dir)) {
            throw new RejectedRelease("could not clear " + dir);
        }
        Files.createDirectories(dir);
        Path root = dir.toAbsolutePath().normalize();
        try (ZipFile file = new ZipFile(zip.toFile())) {
            Enumeration<? extends ZipEntry> entries = file.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                Path target = root.resolve(entry.getName()).normalize();
                if (!target.startsWith(root) || target.equals(root)) {
                    throw new RejectedRelease("unsafe zip entry " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                    continue;
                }
                Files.createDirectories(target.getParent());
                try (InputStream in = file.getInputStream(entry)) {
                    Files.copy(in, target);
                }
            }
        }
    }

    private static List<Path> migrations(Path dir) throws IOException {
        Path folder = dir.resolve("migrations");
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            List<Path> sql = files.filter(p -> p.getFileName().toString().endsWith(".sql")).toList();
            for (Path p : sql) {
                if (!MIGRATION_FILE.matcher(p.getFileName().toString()).matches()) {
                    throw new RejectedRelease("migration file " + p.getFileName() + " is not named V<n>__<name>.sql");
                }
            }
            return sql.stream().sorted(Comparator.comparingLong(ModuleUpdater::migrationNumber)).toList();
        }
    }

    private static long migrationNumber(Path p) {
        Matcher m = MIGRATION_FILE.matcher(p.getFileName().toString());
        return m.matches() ? Long.parseLong(m.group(1)) : Long.MAX_VALUE;
    }
}
