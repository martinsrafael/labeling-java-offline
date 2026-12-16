package com.boarshead.live.kernel;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.dev.DevOptions;
import com.boarshead.live.kernel.hardware.SimulatedHardware;
import com.boarshead.live.kernel.module.DevModuleSource;
import com.boarshead.live.kernel.sync.ModuleOffer;
import com.boarshead.live.kernel.web.DevHardwarePage;
import com.boarshead.live.kernel.hardware.HardwareControl;
import com.boarshead.live.kernel.hardware.HardwareService;
import com.boarshead.live.kernel.host.BrowserOpener;
import com.boarshead.live.kernel.host.KernelLog;
import com.boarshead.live.kernel.host.StationHome;
import com.boarshead.live.kernel.module.ActivityTracker;
import com.boarshead.live.kernel.module.ModuleUpdater;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.db.StationLock;
import com.boarshead.live.kernel.sync.SyncClient;
import com.boarshead.live.kernel.sync.SyncInfo;
import com.boarshead.live.kernel.sync.SyncStatus;
import com.boarshead.live.kernel.sync.Verifier;
import com.boarshead.live.kernel.web.CsrfToken;
import com.boarshead.live.kernel.web.KernelServer;
import com.boarshead.live.kernel.web.ManifestProbe;
import com.boarshead.live.kernel.web.Router;

import java.nio.file.Path;
import java.time.Clock;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

public final class KernelApp implements AutoCloseable {

    public static final String VERSION = "0.1.0";

    final KernelDb db;
    final KernelState state;
    final Router router;
    final ModuleUpdater updater;
    final SyncClient sync;
    final KernelServer server;
    final DevModuleSource devModule;

    KernelApp(Path dbFile, Hardware hardware, HardwareControl control, BooleanSupplier printInProgress, Clock clock,
              Executor async, Executor selfChecks, int port) {
        this(dbFile, hardware, control, printInProgress, clock, async, selfChecks, port, null);
    }

    KernelApp(Path dbFile, Hardware hardware, HardwareControl control, BooleanSupplier printInProgress, Clock clock,
              Executor async, Executor selfChecks, int port, DevOptions dev) {
        db = KernelDb.open(dbFile);
        state = new KernelState(db);
        control.apply(state.scaleSettings(), state.printerSettings());
        StationLock lock = new StationLock();
        Path home = dbFile.toAbsolutePath().getParent();
        ActivityTracker activity = new ActivityTracker(clock);
        AtomicReference<SyncClient> syncRef = new AtomicReference<>();
        SyncStatus syncStatus = new SyncStatus() {
            @Override
            public SyncInfo info() {
                return syncRef.get() == null ? SyncStatus.NONE.info() : syncRef.get().info();
            }

            @Override
            public SyncInfo syncNow() {
                return syncRef.get() == null ? info() : syncRef.get().syncNow();
            }
        };
        CsrfToken csrf = new CsrfToken();
        router = new Router(state, db, csrf, control, syncStatus, ManifestProbe.http(), activity);
        router.testPrinter(hardware);
        updater = new ModuleUpdater(home.resolve("modules"), db, lock, state, hardware,
                router, activity, printInProgress, clock, async, selfChecks);
        if (dev != null) {
            dev.prefill(state);
            updater.devMode(dev.uiDir());
            devModule = new DevModuleSource(updater, dev.moduleDir(), dev.uiDir());
            router.devPage(new DevHardwarePage((SimulatedHardware) hardware, devModule, csrf, router::generation));
        } else {
            devModule = null;
        }
        router.retiredLoaders(updater.retiredLoaders());
        router.showStarting();
        server = KernelServer.start(router, port);
        sync = new SyncClient(state, db, lock, Verifier.embedded(), dev == null ? updater : ModuleOffer.NONE,
                home.resolve("downloads"));
        syncRef.set(sync);
    }

    public static void main(String[] args) {
        DevOptions dev = DevOptions.parse(args, StationHome.path());
        Path stateDir = dev != null ? dev.stateDir() : StationHome.path().resolve("state");
        KernelLog.install(stateDir);
        Path dbFile = args.length > 0 && !args[0].startsWith("--")
                ? StationHome.path().resolve(args[0]) : stateDir.resolve("kernel.db");
        ScheduledExecutorService moduleHost = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("module-host").daemon().factory());
        KernelApp app;
        if (dev != null) {
            SimulatedHardware hardware = new SimulatedHardware();
            app = new KernelApp(dbFile, hardware, hardware, hardware::printInProgress, Clock.systemUTC(),
                    moduleHost, task -> Thread.ofVirtual().name("self-check").start(task), KernelServer.PORT, dev);
        } else {
            HardwareService hardware = new HardwareService();
            app = new KernelApp(dbFile, hardware, hardware, hardware::printInProgress, Clock.systemUTC(),
                    moduleHost, task -> Thread.ofVirtual().name("self-check").start(task), KernelServer.PORT);
        }
        app.runOn(moduleHost);
        System.out.println("station kernel listening on http://127.0.0.1:" + app.server.port());
        if (dev != null) {
            System.out.println("DEV MODE: state in " + stateDir + ", module from " + dev.moduleDir()
                    + ", ui from " + dev.uiDir() + ", simulated hardware at http://127.0.0.1:" + app.server.port()
                    + DevHardwarePage.PATH);
        }
        System.out.println("database: " + KernelDb.sqliteVersion());
        BrowserOpener.openUnlessDisabled("http://127.0.0.1:" + app.server.port(), args);
    }

    private void runOn(ScheduledExecutorService moduleHost) {
        moduleHost.execute(ModuleUpdater.logged("restore", () -> {
            try {
                updater.restore();
                if (devModule != null) {
                    devModule.reload();
                }
            } catch (RuntimeException e) {
                router.showWaiting("The station could not start its module: " + e.getMessage());
                throw e;
            } finally {
                sync.start();
            }
        }));
        updater.start(moduleHost);
        if (devModule != null) {
            devModule.watch(moduleHost);
        }
    }

    @Override
    public void close() {
        sync.stop();
        server.close();
        updater.close();
    }
}
