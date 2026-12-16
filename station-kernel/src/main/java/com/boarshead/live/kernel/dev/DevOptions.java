package com.boarshead.live.kernel.dev;

import com.boarshead.live.kernel.state.KernelState;

import java.nio.file.Files;
import java.nio.file.Path;

public record DevOptions(Path stateDir, String serverUrl, String stationId, Path moduleDir, Path uiDir) {

    public static final String DEFAULT_SERVER_URL = "http://127.0.0.1:4000";
    public static final String DEFAULT_STATION_ID = "1";
    static final String DEFAULT_UP = "VILLARICA";

    public static DevOptions parse(String[] args, Path home) {
        boolean dev = false;
        String stateDir = null;
        String serverUrl = null;
        String stationId = null;
        String moduleDir = null;
        String uiDir = null;
        for (String a : args) {
            if (a.equals("--dev")) {
                dev = true;
            } else if (a.startsWith("--state-dir=")) {
                stateDir = value(a);
            } else if (a.startsWith("--server-url=")) {
                serverUrl = value(a);
            } else if (a.startsWith("--station-id=")) {
                stationId = value(a);
            } else if (a.startsWith("--module-dir=")) {
                moduleDir = value(a);
            } else if (a.startsWith("--ui-dir=")) {
                uiDir = value(a);
            }
        }
        if (!dev) {
            return null;
        }
        Path repo = repoRoot(Path.of("").toAbsolutePath());
        Path sourceUi = repo.resolve("station-module/src/main/resources");
        return new DevOptions(
                stateDir == null ? home.resolve(".station-dev") : absolute(stateDir),
                serverUrl, stationId,
                moduleDir == null ? repo.resolve("station-module/target/module-dir") : absolute(moduleDir),
                uiDir != null ? absolute(uiDir) : Files.isDirectory(sourceUi) ? sourceUi : null);
    }

    // a flag always wins; otherwise the default only fills an empty Setup, so edits made on the Setup page survive
    public void prefill(KernelState state) {
        if (serverUrl != null || state.serverUrl() == null) {
            state.setServerUrl(serverUrl != null ? serverUrl : DEFAULT_SERVER_URL);
        }
        if (state.up() == null) {
            state.setUp(DEFAULT_UP);
        }
        String id = state.stationId();
        if (stationId != null || id == null || id.isBlank()) {
            state.setStationId(stationId != null ? stationId : DEFAULT_STATION_ID);
        }
    }

    // IntelliJ may start the kernel in the repo root or in station-kernel/, so look upward for the module project
    private static Path repoRoot(Path cwd) {
        for (Path p = cwd; p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("station-module/pom.xml"))) {
                return p;
            }
        }
        return cwd;
    }

    private static String value(String arg) {
        return arg.substring(arg.indexOf('=') + 1);
    }

    private static Path absolute(String path) {
        return Path.of(path).toAbsolutePath().normalize();
    }
}
