package com.boarshead.live.kernel.module;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.db.StationLock;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.sync.ModuleManifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

// Uses the zips from scripts/build-releases.sh; skipped until they are built.
class BuiltReleasesStagingTest {

    private static final Path RELEASES = Path.of("..", "server", "releases");
    private static final List<String> IN_ORDER = List.of("v1", "v2-bad-check", "v2-bad-runtime", "v2", "v3", "v4");

    @TempDir
    Path tmp;

    @Test
    void sixBuiltReleases_onlyBadCheckIsRejected() throws Exception {
        IN_ORDER.forEach(v -> assumeTrue(Files.isRegularFile(zip(v)), v + ".zip is not built"));
        KernelDb db = KernelDb.open(tmp.resolve("k.db"));
        KernelState state = new KernelState(db);
        ModuleUpdater updater = new ModuleUpdater(tmp.resolve("modules"), db, new StationLock(), state, new Unplugged());

        for (String version : IN_ORDER) {
            ModuleManifest m = ModuleManifest.fromZip(zip(version));
            assertEquals(version, m.version());
            assertEquals(IN_ORDER.indexOf(version) + 1, m.releaseSeq());
            if (version.equals("v2-bad-check")) {
                RejectedRelease e = assertThrows(RejectedRelease.class, () -> updater.stage(zip(version), m));
                assertTrue(e.reason().contains("/history"), e.reason());
                assertFalse(tableExists(db, "m_print_history"));
                continue;
            }
            Generation g = updater.stage(zip(version), m).generation();
            try {
                assertTrue(g.getPaths().containsAll(List.of("/", "/products", "/labels", "/fragments/weight")), version);
                assertEquals(version.startsWith("v2"), g.getPaths().contains("/history"), version);
                assertEquals(List.of("/labels/fonts", "/labels/printer-files", "/print"), g.postPaths());
            } finally {
                g.close();
            }
            assertEquals(!version.equals("v1") && !version.equals("v4"), tableExists(db, "m_print_history"), version);
        }
        assertTrue(state.badVersions().contains("v2-bad-check"));
        assertEquals(1, count(db, "SELECT count(*) FROM module_migrations WHERE file = 'V1__print_history.sql'"));
    }

    private static Path zip(String version) {
        return RELEASES.resolve(version + ".zip");
    }

    private static boolean tableExists(KernelDb db, String name) {
        return count(db, "SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = '" + name + "'") == 1;
    }

    private static int count(KernelDb db, String sql) {
        return db.read(c -> {
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
                return rs.getInt(1);
            }
        });
    }

    private static final class Unplugged implements Hardware {
        public ScaleReading scale() {
            return new ScaleReading("", "", false, "not configured", Instant.now());
        }

        public PrinterState printer() {
            return new PrinterState("offline", "not configured");
        }

        public void print(String zpl) throws IOException {
            throw new IOException("printer not configured");
        }
    }
}
