package com.boarshead.live.kernel.hardware;

import com.boarshead.live.kernel.hardware.WeightLineParser.ParsedWeight;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Holds the scale's COM port for the process lifetime and reconnects on its own when the port fails or is unplugged. */
final class ScaleReader implements AutoCloseable {

    sealed interface ScaleEvent permits Reading, Status {
    }

    record Reading(String raw, String rawHex, ParsedWeight parsed, String timestamp) implements ScaleEvent {
    }

    record Status(String status, String lastError) implements ScaleEvent {
    }

    private static final Duration RETRY_DELAY = Duration.ofSeconds(3);
    private static final Duration PRESENCE_CHECK_INTERVAL = Duration.ofSeconds(3);
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ").withUpperCase();

    private final String portSpec;
    private final int baudRate;
    private final SerialFraming framing;
    private final LineDelimiter delimiter;
    private final int readTimeoutMs;
    private final Consumer<ScaleEvent> listener;

    private volatile boolean running;
    private volatile Status status = new Status("closed", null);
    private volatile Reading lastReading;
    private volatile WindowsSerialPort port;
    private Thread thread;

    ScaleReader(String portSpec, int baudRate, SerialFraming framing, LineDelimiter delimiter, int readTimeoutMs,
                Consumer<ScaleEvent> listener) {
        this.portSpec = portSpec;
        this.baudRate = baudRate;
        this.framing = framing;
        this.delimiter = delimiter;
        this.readTimeoutMs = readTimeoutMs;
        this.listener = listener;
    }

    void start() {
        running = true;
        // Native reads block the calling thread until data or the read timeout.
        thread = Thread.ofPlatform().name("scale-reader").daemon(true).start(this::run);
    }

    Status status() {
        return status;
    }

    Reading lastReading() {
        return lastReading;
    }

    @Override
    public void close() {
        running = false;
        closePort();
        if (thread != null) {
            thread.interrupt();
        }
    }

    static Map<String, Object> toMessage(ScaleEvent event) {
        Map<String, Object> message = new LinkedHashMap<>();
        switch (event) {
            case Reading r -> {
                message.put("type", "reading");
                message.put("raw", r.raw());
                message.put("rawHex", r.rawHex());
                message.put("parsed", r.parsed());
                message.put("timestamp", r.timestamp());
            }
            case Status s -> {
                message.put("type", "status");
                message.put("status", s.status());
                message.put("lastError", s.lastError());
            }
        }
        return message;
    }

    private void run() {
        while (running) {
            try {
                readUntilFailure();
            } catch (IOException | RuntimeException e) {
                if (running) {
                    publishStatus("error", e.getMessage());
                    Log.error("scale: %s (retrying in %ds)", e.getMessage(), RETRY_DELAY.toSeconds());
                }
            }
            closePort();
            if (running) {
                try {
                    Thread.sleep(RETRY_DELAY);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private void readUntilFailure() throws IOException {
        publishStatus("connecting", status.lastError());
        WindowsSerialPort p = WindowsSerialPort.open(SerialPorts.resolve(portSpec), baudRate, framing,
                FlowControl.NONE, readTimeoutMs, 15_000);
        synchronized (this) {
            if (!running) {
                p.close();
                return;
            }
            port = p;
        }
        publishStatus("open", null);
        Log.info("scale: opened %s (Windows FFM)", p.name());

        LineAssembler assembler = new LineAssembler(delimiter);
        byte[] buffer = new byte[1024];
        boolean enumerated = isEnumerated(p.name());
        long nextPresenceCheck = System.nanoTime() + PRESENCE_CHECK_INTERVAL.toNanos();
        while (running) {
            int read = p.read(buffer);
            for (byte[] line : assembler.accept(buffer, read)) {
                publishReading(line);
            }
            // Some drivers keep returning "no data" after an unplug instead of an error.
            if (read == 0 && enumerated && System.nanoTime() > nextPresenceCheck) {
                if (!isEnumerated(p.name())) {
                    throw new IOException(p.name() + " disappeared from the system (device unplugged?)");
                }
                nextPresenceCheck = System.nanoTime() + PRESENCE_CHECK_INTERVAL.toNanos();
            }
        }
    }

    private static boolean isEnumerated(String systemPortName) throws IOException {
        for (SerialPorts.PortInfo candidate : SerialPorts.list()) {
            if (candidate.path().equalsIgnoreCase(systemPortName)) {
                return true;
            }
        }
        return false;
    }

    private void publishReading(byte[] line) {
        String raw = new String(line, StandardCharsets.ISO_8859_1);
        ParsedWeight parsed = WeightLineParser.parseAsciiWeightLine(raw).orElse(null);
        Reading reading = new Reading(raw, HEX.formatHex(line), parsed, Instant.now().toString());
        lastReading = reading;
        listener.accept(reading);
    }

    private void publishStatus(String newStatus, String lastError) {
        status = new Status(newStatus, lastError);
        listener.accept(status);
    }

    private synchronized void closePort() {
        WindowsSerialPort p = port;
        port = null;
        if (p != null) {
            try {
                p.close();
            } catch (IOException e) {
                Log.error("scale: %s", e.getMessage());
                publishStatus("error", e.getMessage());
                return;
            }
            publishStatus("closed", status.lastError());
        }
    }
}
