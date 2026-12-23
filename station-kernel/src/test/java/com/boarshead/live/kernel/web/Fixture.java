package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.Request;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.hardware.HardwareControl;
import com.boarshead.live.kernel.hardware.PortChoice;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.state.SerialSettings;
import com.boarshead.live.kernel.sync.SyncStatus;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class Fixture {

    final KernelDb db;
    final KernelState state;
    final CsrfToken csrf = new CsrfToken();
    final List<SerialSettings> applied = new ArrayList<>();
    final Router router;

    Fixture(Path dir) {
        db = KernelDb.open(dir.resolve("k.db"));
        state = new KernelState(db);
        HardwareControl hardware = new HardwareControl() {
            public List<PortChoice> ports() {
                return List.of(new PortChoice("COM3", "COM3"), new PortChoice("COM4", "COM4"));
            }

            public void apply(SerialSettings scale, SerialSettings printer) {
                applied.add(scale);
                applied.add(printer);
            }
        };
        router = new Router(state, db, csrf, hardware, SyncStatus.NONE, (url, id) -> null);
    }

    void printer(List<String> printed, String failure) {
        printer(printed, failure, 300);
    }

    void printer(List<String> printed, String failure, int dpi) {
        router.testPrinter(new Hardware() {
            public int printerDpi() {
                return dpi;
            }

            public ScaleReading scale() {
                return null;
            }

            public PrinterState printer() {
                return new PrinterState("ready", "");
            }

            public void print(String zpl) throws IOException {
                if (failure != null) {
                    throw new IOException(failure);
                }
                printed.add(zpl);
            }
        });
    }

    static Request get(String path) {
        return new Request("GET", path, Map.of(), Map.of(), Map.of());
    }

    static Request post(String path, Map<String, String> form) {
        return new Request("POST", path, Map.of(), form, Map.of());
    }
}
