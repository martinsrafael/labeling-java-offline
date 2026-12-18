package com.boarshead.live.kernel.hardware;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.kernel.state.SerialSettings;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.locks.ReentrantLock;

public final class HardwareService implements HardwareControl, Hardware, AutoCloseable {

    private static final String NEEDS_WINDOWS = "COM ports need Windows";
    private static final String NOT_CONFIGURED = "not configured";
    private static final Duration FRESH = Duration.ofSeconds(10);

    private final PortOpener opener;
    private final ReentrantLock printLock = new ReentrantLock();
    private final Object applyLock = new Object();

    private PortOpener.ScaleLink scaleLink;

    private volatile int generation;
    private volatile ScaleReader.Status scaleStatus = new ScaleReader.Status("closed", null);
    private volatile String scaleError;
    private volatile boolean scaleConfigured;
    private volatile boolean windowsMissing;
    private volatile ScaleReader.Reading lastReading;
    private volatile LabelPrinter labelPrinter;
    private volatile String printerPort = "";
    private volatile SerialSettings printerSettings;
    private volatile PrinterState printerState = new PrinterState("offline", NOT_CONFIGURED);
    private volatile boolean printing;

    public HardwareService() {
        this(PortOpener.WINDOWS);
    }

    HardwareService(PortOpener opener) {
        this.opener = opener;
    }

    @Override
    public void apply(SerialSettings scale, SerialSettings printer) {
        printLock.lock();
        try {
            synchronized (applyLock) {
                closeScale();
                int mine = ++generation;
                lastReading = null;
                scaleError = null;
                windowsMissing = !opener.supported();
                scaleConfigured = false;
                labelPrinter = null;
                printerPort = "";
                if (windowsMissing) {
                    scaleStatus = new ScaleReader.Status("error", NEEDS_WINDOWS);
                    scaleError = NEEDS_WINDOWS;
                    printerSettings = printer;
                    if (NetworkPrinter.isSpec(printer.port())) {
                        applyPrinter(printer);
                    } else {
                        printerState = new PrinterState("error", NEEDS_WINDOWS);
                    }
                    return;
                }
                applyScale(scale, mine);
                applyPrinter(printer);
            }
        } finally {
            printLock.unlock();
        }
    }

    private void applyScale(SerialSettings s, int mine) {
        if (s.port() == null || s.port().isBlank()) {
            scaleStatus = new ScaleReader.Status("closed", null);
            return;
        }
        scaleConfigured = true;
        try {
            SerialFraming framing = SerialFraming.parse(s.framing());
            scaleStatus = new ScaleReader.Status("connecting", null);
            scaleLink = opener.openScale(s.port(), s.baud(), framing, delimiter(s.delimiter()), s.readTimeoutMs(), event -> {
                if (mine == generation) {
                    accept(event);
                }
            });
        } catch (RuntimeException e) {
            scaleError = message(e);
        }
    }

    private void applyPrinter(SerialSettings s) {
        printerSettings = s;
        if (s.port() == null || s.port().isBlank()) {
            printerState = new PrinterState("offline", NOT_CONFIGURED);
            return;
        }
        printerPort = s.port();
        try {
            if (NetworkPrinter.isSpec(s.port())) {
                NetworkPrinter network = new NetworkPrinter(s.port());
                labelPrinter = network;
                printerPort = network.address();
                network.check();
            } else {
                labelPrinter = opener.printer(s.port(), s.baud(), SerialFraming.parse(s.framing()),
                        flow(s.flowControl()));
                opener.check(s.port());
            }
            printerState = new PrinterState("ready", printerPort);
        } catch (IOException e) {
            printerState = new PrinterState("offline", message(e));
        } catch (RuntimeException e) {
            labelPrinter = null;
            printerState = new PrinterState("error", message(e));
        }
    }

    private void accept(ScaleReader.ScaleEvent event) {
        switch (event) {
            case ScaleReader.Reading r -> {
                lastReading = r;
                scaleError = null;
            }
            case ScaleReader.Status s -> {
                scaleStatus = s;
                if (s.status().equals("error")) {
                    scaleError = s.lastError() == null ? "scale port error" : s.lastError();
                }
            }
        }
    }

    @Override
    public List<PortChoice> ports() {
        return portInfos().stream()
                .map(p -> new PortChoice(p.path(), describe(p)))
                .toList();
    }

    public List<SerialPorts.PortInfo> portInfos() {
        try {
            return opener.list();
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    public boolean printInProgress() {
        return printing;
    }

    @Override
    public ScaleReading scale() {
        Instant now = Instant.now();
        if (windowsMissing) {
            return new ScaleReading("", "", false, "error: " + NEEDS_WINDOWS, now);
        }
        if (!scaleConfigured && scaleError == null) {
            return new ScaleReading("", "", false, NOT_CONFIGURED, now);
        }
        String error = scaleError;
        if (error != null) {
            return new ScaleReading("", "", false, "error: " + error, now);
        }
        if (scaleStatus.status().equals("connecting")) {
            return new ScaleReading("", "", false, "connecting", now);
        }
        ScaleReader.Reading reading = lastReading;
        if (reading == null || reading.parsed() == null
                || Duration.between(Instant.parse(reading.timestamp()), now).compareTo(FRESH) > 0) {
            return new ScaleReading("", "", false, "no data", now);
        }
        String weight = String.format(Locale.ROOT, "%.2f", reading.parsed().lb());
        return new ScaleReading(weight, "lb", reading.parsed().stable(), "ok", Instant.parse(reading.timestamp()));
    }

    @Override
    public PrinterState printer() {
        return printerState;
    }

    @Override
    public void print(String zpl) throws IOException {
        printLock.lock();
        try {
            LabelPrinter target = labelPrinter;
            if (target == null) {
                throw new IOException(windowsMissing && printerSettings != null
                        && !NetworkPrinter.isSpec(printerSettings.port()) ? NEEDS_WINDOWS : "printer " + NOT_CONFIGURED);
            }
            String port = printerPort;
            printing = true;
            printerState = new PrinterState("busy", port);
            try {
                target.send(PrintOffset.apply(zpl, printerSettings));
                printerState = new PrinterState("ready", port);
            } catch (IOException e) {
                printerState = new PrinterState("error", message(e));
                throw e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                printerState = new PrinterState("error", "print interrupted");
                throw new IOException("print interrupted", e);
            }
        } finally {
            printing = false;
            printLock.unlock();
        }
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
    public void close() {
        synchronized (applyLock) {
            generation++;
            closeScale();
        }
    }

    private void closeScale() {
        PortOpener.ScaleLink old = scaleLink;
        scaleLink = null;
        if (old != null) {
            old.close();
        }
    }

    private static String message(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static String describe(SerialPorts.PortInfo p) {
        return p.description() == null || p.description().isBlank() ? p.path() : p.path() + " - " + p.description();
    }

    private static LineDelimiter delimiter(String value) {
        try {
            return LineDelimiter.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return LineDelimiter.AUTO;
        }
    }

    private static FlowControl flow(String value) {
        return switch (value == null ? "" : value.strip().toLowerCase(Locale.ROOT)) {
            case "rts/cts", "rtscts" -> FlowControl.RTSCTS;
            case "xon/xoff", "xonxoff" -> FlowControl.XONXOFF;
            default -> FlowControl.NONE;
        };
    }
}
