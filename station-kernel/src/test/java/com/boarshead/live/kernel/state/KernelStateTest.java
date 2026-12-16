package com.boarshead.live.kernel.state;

import com.boarshead.live.kernel.db.KernelDb;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class KernelStateTest {

    @TempDir
    Path dir;

    @Test
    void putAndGetRoundTrip() {
        KernelState state = new KernelState(KernelDb.open(dir.resolve("k.db")));
        assertNull(state.get("a"));
        state.put("a", "1");
        state.put("a", "2");
        assertEquals("2", state.get("a"));
    }

    @Test
    void nextSerialContinuesAfterReopen() {
        Path file = dir.resolve("k.db");
        KernelState first = new KernelState(KernelDb.open(file));
        assertEquals(1, first.nextSerial());
        KernelState second = new KernelState(KernelDb.open(file));
        assertEquals(2, second.nextSerial());
    }

    @Test
    void badVersionsKeepInsertionOrder() {
        KernelState state = new KernelState(KernelDb.open(dir.resolve("k.db")));
        assertEquals(List.of(), state.badVersions());
        state.addBadVersion("v3");
        state.addBadVersion("v2");
        state.addBadVersion("v3");
        assertEquals(List.of("v3", "v2"), state.badVersions());
    }

    @Test
    void typedSettingsRoundTrip() {
        KernelState state = new KernelState(KernelDb.open(dir.resolve("k.db")));
        SerialSettings scale = new SerialSettings("COM3", 9600, "8N1", "CRLF", "none");
        state.saveScaleSettings(scale);
        state.setServerUrl("http://x:4000");
        state.setStationId("st-1");
        assertEquals(scale, state.scaleSettings());
        assertEquals("http://x:4000", state.serverUrl());
        assertEquals("st-1", state.stationId());
        assertNull(state.current());
    }

    @Test
    void printerShiftRoundTripsAndOldSettingsLoadWithoutIt() {
        KernelDb db = KernelDb.open(dir.resolve("k.db"));
        KernelState state = new KernelState(db);
        SerialSettings printer = new SerialSettings("COM4", 9600, "8N1", "", "none", 1000, 60, -8);
        state.savePrinterSettings(printer);
        assertEquals(printer, state.printerSettings());
        state.put("printer", "{\"port\":\"COM4\",\"baud\":9600,\"framing\":\"8N1\",\"delimiter\":\"\",\"flowControl\":\"none\",\"readTimeoutMs\":1000}");
        assertEquals(0, state.printerSettings().shiftRightDots());
    }

    @Test
    void recordHistoryWritesRow() {
        KernelDb db = KernelDb.open(dir.resolve("k.db"));
        new KernelState(db).recordHistory("v2", "rejected", "bad check");
        String row = db.read(c -> {
            try (var rs = c.createStatement().executeQuery("SELECT version || event || detail || length(at) FROM module_history")) {
                rs.next();
                return rs.getString(1);
            }
        });
        org.junit.jupiter.api.Assertions.assertTrue(row.startsWith("v2rejectedbad check"));
    }
}
