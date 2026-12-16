package com.boarshead.live.kernel.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class KernelDbTest {

    @TempDir
    Path dir;

    private static String dataVersion(KernelDb db) {
        return db.read(c -> {
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT value FROM kernel_state WHERE key = 'data_version'")) {
                return rs.next() ? rs.getString(1) : null;
            }
        });
    }

    private static void setVersion(KernelDb db) {
        db.transaction(c -> {
            try (Statement st = c.createStatement()) {
                st.execute("INSERT OR REPLACE INTO kernel_state(key, value) VALUES('data_version', 'd1-UP')");
            }
            return null;
        });
    }

    @Test
    void versionWithoutSyncedTablesIsForgottenSoTheNextSyncDownloadsAgain() {
        Path file = dir.resolve("station.db");
        setVersion(KernelDb.open(file));

        assertNull(dataVersion(KernelDb.open(file)));
    }

    @Test
    void versionWithSyncedTablesIsKept() {
        Path file = dir.resolve("station.db");
        KernelDb db = KernelDb.open(file);
        db.transaction(c -> {
            KernelDb.createSynced(c, "items");
            return null;
        });
        setVersion(db);

        assertEquals("d1-UP", dataVersion(KernelDb.open(file)));
    }
}
