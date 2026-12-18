package com.boarshead.live.kernel.hardware;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.kernel.state.SerialSettings;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

public final class SimulatedHardware implements Hardware, HardwareControl {

    public static final int KEPT_LABELS = 50;

    public record PrintedLabel(Instant at, String zpl) {
    }

    private volatile String weight = "1.00";
    private volatile boolean stable = true;
    private volatile String scaleError = "";
    private volatile SerialSettings printerSettings;
    private volatile PrinterState printerState = new PrinterState("ready", "simulated");
    private final LinkedList<PrintedLabel> printed = new LinkedList<>();

    public void setScale(String weight, boolean stable, String error) {
        this.weight = weight == null ? "" : weight.strip();
        this.stable = stable;
        this.scaleError = error == null ? "" : error.strip();
    }

    public void setPrinter(String status, String detail) {
        printerState = new PrinterState(status == null || status.isBlank() ? "ready" : status.strip(),
                detail == null ? "" : detail.strip());
    }

    public String weight() {
        return weight;
    }

    public boolean stable() {
        return stable;
    }

    public String scaleError() {
        return scaleError;
    }

    public synchronized List<PrintedLabel> printed() {
        return new ArrayList<>(printed);
    }

    public boolean printInProgress() {
        return false;
    }

    @Override
    public ScaleReading scale() {
        if (!scaleError.isEmpty()) {
            return new ScaleReading("", "", false, "error: " + scaleError, Instant.now());
        }
        return new ScaleReading(weight, "lb", stable, "ok", Instant.now());
    }

    @Override
    public PrinterState printer() {
        return printerState;
    }

    @Override
    public void print(String zpl) throws IOException {
        PrinterState p = printerState;
        if (!"ready".equals(p.status())) {
            throw new IOException("simulated printer is " + p.status() + (p.detail().isEmpty() ? "" : ": " + p.detail()));
        }
        synchronized (this) {
            printed.addFirst(new PrintedLabel(Instant.now(), PrintOffset.apply(zpl, printerSettings)));
            while (printed.size() > KEPT_LABELS) {
                printed.removeLast();
            }
        }
    }

    @Override
    public List<PortChoice> ports() {
        return List.of();
    }

    @Override
    public int printerDpi() {
        SerialSettings s = printerSettings;
        return s == null ? SerialSettings.DEFAULT_DPI : s.dpi();
    }

    @Override
    public String printerFont() {
        SerialSettings s = printerSettings;
        return s == null ? SerialSettings.SWISS_721 : s.font();
    }

    @Override
    public void apply(SerialSettings scale, SerialSettings printer) {
        printerSettings = printer;
    }
}
